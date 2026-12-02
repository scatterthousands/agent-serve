package com.smartshop.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.smartshop.common.ApiResponse;
import com.smartshop.common.InternalTrust;
import com.smartshop.common.JsonData;
import com.smartshop.common.RateLimits;
import com.smartshop.service.AgentGatewayService;
import com.smartshop.service.AuthService;
import com.smartshop.service.ChatSessionService;
import io.netty.channel.ChannelOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/** 校验会话归属，向 Python Agent 转发已复核的商城账号。 */
@Service
public class AgentGatewayServiceImpl implements AgentGatewayService {
    private static final Logger log = LoggerFactory.getLogger(AgentGatewayServiceImpl.class);
    private static final Duration HISTORY_TIMEOUT = Duration.ofSeconds(8);
    private static final ParameterizedTypeReference<ServerSentEvent<String>> SSE = new ParameterizedTypeReference<>() {};
    private WebClient agent;

    @Autowired
    private InternalTrust trust;

    @Autowired
    private JsonData json;

    @Autowired
    private RateLimits rateLimits;

    @Autowired
    private ChatSessionService sessions;

    @Autowired
    void configureAgentClient(WebClient.Builder builder, @Value("${smartshop.agent-url}") String agentUrl) {
        HttpClient http = HttpClient.create().option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 2000);
        agent = builder.baseUrl(agentUrl).clientConnector(new ReactorClientHttpConnector(http)).build();
    }

    @Override
    public Flux<ServerSentEvent<String>> chat(Jwt jwt, AuthService.User user, Chat input) {
        rateLimits.check("ai", Long.toString(user.id()), 30);
        sessions.createIfAbsent(user.id(), input.sessionId());
        // 没有客户端请求编号时生成一个，供 Agent 保存请求与结果的对应关系。
        Chat request = input.requestId() == null
                ? new Chat(input.sessionId(), input.message(), UUID.randomUUID().toString()) : input;
        return stream("/internal/chat", jwt, user, request, input.sessionId());
    }

    @Override
    public Flux<ServerSentEvent<String>> approve(Jwt jwt, AuthService.User user, Approval input) {
        rateLimits.check("ai", Long.toString(user.id()), 30);
        sessions.require(user.id(), input.sessionId());
        return stream("/internal/approve", jwt, user, input, input.sessionId());
    }

    @Override
    public ResponseEntity<?> history(Jwt jwt, AuthService.User user, String sessionId) {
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

    private Flux<ServerSentEvent<String>> stream(String endpoint, Jwt jwt, AuthService.User user,
                                                 Object request, String sessionId) {
        String trace = MDC.get("traceId");
        return agent.post().uri(endpoint).contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM).headers(h -> identity(h, jwt, user, trace)).bodyValue(request)
                .exchangeToFlux(response -> {
                    if (response.statusCode().is2xxSuccessful()) return response.bodyToFlux(SSE);
                    // 上游拒绝或断开时，发送前端可解析的 SSE 错误事件。
                    return response.bodyToMono(JsonNode.class).onErrorResume(error -> Mono.empty())
                            .defaultIfEmpty(MissingNode.getInstance())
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
    }

    private Flux<ServerSentEvent<String>> failure(String trace, String session, String code, String message) {
        return Flux.just(ServerSentEvent.builder(json.encode(Map.of("traceId", trace, "code", code, "message", message)))
                        .event("error").build(),
                ServerSentEvent.builder(json.encode(Map.of("traceId", trace, "sessionId", session, "status", "error")))
                        .event("done").build());
    }

    private void identity(HttpHeaders headers, Jwt jwt, AuthService.User user, String trace) {
        // 只转发 Java 已验证的用户身份，供 Agent 调用工具时关联到当前会话。
        headers.setBearerAuth(jwt.getTokenValue());
        headers.set("X-Internal-Secret", trust.secret());
        headers.set("X-User-Id", Long.toString(user.id()));
        headers.set("X-User-Role", user.role());
        headers.set("X-Trace-Id", trace);
    }
}
