package com.smartshop.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.smartshop.auth.AuthService;
import com.smartshop.common.ApiResponse;
import com.smartshop.common.InternalTrust;
import com.smartshop.common.JsonData;
import com.smartshop.common.RateLimits;
import io.netty.channel.ChannelOption;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.netty.http.client.HttpClient;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/ai")
public class AgentGateway {
    private static final Logger log = LoggerFactory.getLogger(AgentGateway.class);
    private static final String ID = "[a-zA-Z0-9._:-]{1,80}";
    private static final Duration HISTORY_TIMEOUT = Duration.ofSeconds(8);
    private static final ParameterizedTypeReference<ServerSentEvent<String>> SSE = new ParameterizedTypeReference<>() {};
    private final WebClient agent;
    private final AuthService auth;
    private final InternalTrust trust;
    private final JsonData json;
    private final RateLimits rateLimits;
    private final ChatSessions sessions;

    public record Chat(@NotBlank @Pattern(regexp=ID) String sessionId,
                       @NotBlank @Size(max=4000) String message, @Pattern(regexp=ID) String requestId) {}
    public record Approval(@NotBlank @Pattern(regexp=ID) String sessionId,
                           @NotBlank @Pattern(regexp=ID) String approvalId, @NotNull Boolean approved) {}

    public AgentGateway(WebClient.Builder builder, @Value("${smartshop.agent-url}") String agentUrl,
                        AuthService auth, InternalTrust trust, JsonData json, RateLimits rateLimits, ChatSessions sessions) {
        HttpClient http = HttpClient.create().option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 2000);
        this.agent = builder.baseUrl(agentUrl).clientConnector(new ReactorClientHttpConnector(http)).build();
        this.auth = auth;
        this.trust = trust;
        this.json = json;
        this.rateLimits = rateLimits;
        this.sessions = sessions;
    }

    @PostMapping(value="/chat", produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<Flux<ServerSentEvent<String>>> chat(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Chat input) {
        var user = auth.current(jwt);
        rateLimits.check("ai", Long.toString(user.id()), 30);
        sessions.createIfAbsent(user.id(), input.sessionId());
        Chat request = input.requestId() == null ? new Chat(input.sessionId(), input.message(), UUID.randomUUID().toString()) : input;
        return stream("/internal/chat", jwt, user, request, input.sessionId());
    }

    @PostMapping(value="/approve", produces=MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<Flux<ServerSentEvent<String>>> approve(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Approval input) {
        var user = auth.current(jwt);
        rateLimits.check("ai", Long.toString(user.id()), 30);
        sessions.require(user.id(), input.sessionId());
        return stream("/internal/approve", jwt, user, input, input.sessionId());
    }

    @GetMapping("/sessions/{sessionId}")
    ResponseEntity<?> history(@AuthenticationPrincipal Jwt jwt, @PathVariable @Pattern(regexp=ID) String sessionId) {
        var user = auth.current(jwt);
        sessions.require(user.id(), sessionId);
        String traceId = MDC.get("traceId");
        try {
            return agent.get().uri("/internal/sessions/{sessionId}", sessionId)
                    .headers(headers -> identity(headers, jwt, user, traceId)).exchangeToMono(response ->
                            response.bodyToMono(JsonNode.class).map(body -> ResponseEntity.status(response.statusCode()).body(body)))
                    .block(HISTORY_TIMEOUT);
        } catch (RuntimeException error) {
            log.warn("event=agent_history_failed trace_id={} error_type={}", traceId, error.getClass().getSimpleName());
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(ApiResponse.error("AGENT_UNAVAILABLE", "客服服务暂时不可用"));
        }
    }

    private ResponseEntity<Flux<ServerSentEvent<String>>> stream(String endpoint, Jwt jwt, AuthService.User user,
                                                                Object request, String sessionId) {
        String trace = MDC.get("traceId");
        Flux<ServerSentEvent<String>> stream = agent.post().uri(endpoint).contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM).headers(h -> identity(h, jwt, user, trace)).bodyValue(request)
                .exchangeToFlux(response -> {
                    if (response.statusCode().is2xxSuccessful()) return response.bodyToFlux(SSE);
                    return response.bodyToMono(JsonNode.class).onErrorResume(error -> reactor.core.publisher.Mono.empty())
                            .defaultIfEmpty(com.fasterxml.jackson.databind.node.MissingNode.getInstance())
                            .flatMapMany(body -> {
                                JsonNode detail = body.path("error");
                                return failure(trace, sessionId, detail.path("code").asText("AGENT_REQUEST_FAILED"),
                                        detail.path("message").asText("客服服务无法处理当前请求"));
                            });
                })
                .timeout(Duration.ofSeconds(50))
                .onErrorResume(error -> {
                    log.warn("event=agent_stream_failed trace_id={} error_type={}", trace, error.getClass().getSimpleName());
                    return failure(trace, sessionId, "AGENT_UNAVAILABLE", "客服服务暂时不可用，请检查会话后重试");
                });
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
                .header(HttpHeaders.CACHE_CONTROL, "no-store").header("X-Accel-Buffering", "no").body(stream);
    }

    private Flux<ServerSentEvent<String>> failure(String trace, String session, String code, String message) {
        return Flux.just(ServerSentEvent.builder(json.encode(Map.of("traceId", trace, "code", code, "message", message)))
                        .event("error").build(),
                ServerSentEvent.builder(json.encode(Map.of("traceId", trace, "sessionId", session, "status", "error")))
                        .event("done").build());
    }

    private void identity(HttpHeaders headers, Jwt jwt, AuthService.User user, String trace) {
        headers.setBearerAuth(jwt.getTokenValue());
        headers.set("X-Internal-Secret", trust.secret());
        headers.set("X-User-Id", Long.toString(user.id()));
        headers.set("X-User-Role", user.role());
        headers.set("X-Trace-Id", trace);
    }
}
