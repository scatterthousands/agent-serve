package com.smartshop.controller;

import com.smartshop.security.RequestAccount;
import com.smartshop.security.RequireActiveAccount;
import com.smartshop.service.AgentGatewayService;
import com.smartshop.service.AgentGatewayService.Approval;
import com.smartshop.service.AgentGatewayService.Chat;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/** 客服页面的聊天、确认与历史记录接口。 */
@RestController
@RequestMapping("/api/ai")
@RequireActiveAccount
public class AgentGatewayController {
    @Autowired
    private AgentGatewayService gateway;

    @Autowired
    private RequestAccount account;

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<Flux<ServerSentEvent<String>>> chat(@AuthenticationPrincipal Jwt jwt,
                                                            @Valid @RequestBody Chat input) {
        return streamResponse(gateway.chat(jwt, account.user(), input));
    }

    @PostMapping(value = "/approve", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<Flux<ServerSentEvent<String>>> approve(@AuthenticationPrincipal Jwt jwt,
                                                               @Valid @RequestBody Approval input) {
        return streamResponse(gateway.approve(jwt, account.user(), input));
    }

    @GetMapping("/sessions/{sessionId}")
    public ResponseEntity<?> history(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable @Pattern(regexp = AgentGatewayService.IDENTIFIER_PATTERN) String sessionId) {
        return gateway.history(jwt, account.user(), sessionId);
    }

    private ResponseEntity<Flux<ServerSentEvent<String>>> streamResponse(Flux<ServerSentEvent<String>> events) {
        // 关闭代理缓冲，使浏览器能够逐条收到 Agent 的工具和审批事件。
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Accel-Buffering", "no")
                .body(events);
    }
}
