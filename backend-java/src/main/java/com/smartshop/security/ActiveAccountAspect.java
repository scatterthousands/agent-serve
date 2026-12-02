package com.smartshop.security;

import com.smartshop.common.BusinessException;
import com.smartshop.common.InternalTrust;
import com.smartshop.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/** 使用 Spring Security 已认证的 JWT 复核账号，并把数据库用户交给本次请求。 */
@Aspect
@Component
public class ActiveAccountAspect {
    @Autowired
    private AuthService auth;

    @Autowired
    private RequestAccount account;

    @Autowired
    private InternalTrust trust;

    @Autowired
    private HttpServletRequest request;

    @Before("@within(requirement)")
    public void checkController(RequireActiveAccount requirement) {
        verify(requirement);
    }

    // 同一 Controller 已经统一复核时，仅执行类上的规则。
    @Before("@annotation(requirement) && !@within(com.smartshop.security.RequireActiveAccount)")
    public void checkEndpoint(RequireActiveAccount requirement) {
        verify(requirement);
    }

    private void verify(RequireActiveAccount requirement) {
        if (requirement.internal()) {
            trust.require(request.getHeader("X-Internal-Secret"));
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "请登录后重试");
        }
        account.setUser(auth.current(jwt));
    }
}
