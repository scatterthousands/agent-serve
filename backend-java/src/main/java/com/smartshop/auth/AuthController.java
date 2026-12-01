package com.smartshop.auth;

import com.smartshop.common.ApiResponse;
import com.smartshop.common.RateLimits;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
public class AuthController {
    private final AuthService auth;
    private final RateLimits rateLimits;

    public AuthController(AuthService auth, RateLimits rateLimits) {
        this.auth = auth;
        this.rateLimits = rateLimits;
    }

    @PostMapping("/api/auth/login")
    ApiResponse<AuthService.Token> login(@Valid @RequestBody AuthService.Login login, HttpServletRequest request) {
        rateLimits.check("login_ip", request.getRemoteAddr(), 30);
        rateLimits.check("login_email", login.email().toLowerCase(java.util.Locale.ROOT), 10);
        return ApiResponse.ok(auth.login(login));
    }

    @GetMapping("/api/auth/me")
    ApiResponse<AuthService.User> me(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(auth.current(jwt));
    }

    @GetMapping("/api/admin/staff")
    ApiResponse<List<AuthService.User>> staff(@AuthenticationPrincipal Jwt jwt) {
        auth.current(jwt);
        return ApiResponse.ok(auth.staff());
    }

    @PostMapping("/api/admin/staff")
    ApiResponse<AuthService.User> addStaff(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody AuthService.StaffAccount account) {
        auth.current(jwt);
        return ApiResponse.ok(auth.addSupport(account));
    }

    @PatchMapping("/api/admin/staff")
    ApiResponse<AuthService.User> changeStaff(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody AuthService.StaffStatus status) {
        auth.current(jwt);
        return ApiResponse.ok(auth.changeStaff(status));
    }
}
