package com.smartshop.service;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.security.oauth2.jwt.Jwt;
import reactor.core.publisher.Flux;

/** 商城客服会话和确认请求的转发接口。 */
public interface AgentGatewayService {
    String IDENTIFIER_PATTERN = "[a-zA-Z0-9._:-]{1,80}";

    record Chat(@NotBlank @Pattern(regexp = IDENTIFIER_PATTERN) String sessionId,
                @NotBlank @Size(max = 4000) String message,
                @Pattern(regexp = IDENTIFIER_PATTERN) String requestId) {}

    record Approval(@NotBlank @Pattern(regexp = IDENTIFIER_PATTERN) String sessionId,
                    @NotBlank @Pattern(regexp = IDENTIFIER_PATTERN) String approvalId,
                    @NotNull Boolean approved) {}

    Flux<ServerSentEvent<String>> chat(Jwt jwt, AuthService.User user, Chat input);

    Flux<ServerSentEvent<String>> approve(Jwt jwt, AuthService.User user, Approval input);

    ResponseEntity<?> history(Jwt jwt, AuthService.User user, String sessionId);
}
