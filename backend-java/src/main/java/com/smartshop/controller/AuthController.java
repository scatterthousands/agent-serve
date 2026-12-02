package com.smartshop.controller;

import com.smartshop.common.ApiResponse;
import com.smartshop.common.RateLimits;
import com.smartshop.security.RequestAccount;
import com.smartshop.security.RequireActiveAccount;
import com.smartshop.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 登录、当前用户和客服账号管理入口。 */
@RestController
public class AuthController {
    @Autowired
    private AuthService auth;

    @Autowired
    private RateLimits rateLimits;

    @Autowired
    private RequestAccount requestAccount;

    @PostMapping("/api/auth/login")
    ApiResponse<AuthService.Token> login(@Valid @RequestBody AuthService.Login login, HttpServletRequest request) {
        // 同时限制单一来源和单一账号，避免只换邮箱或只换来源绕过限流。
        rateLimits.check("login_ip", request.getRemoteAddr(), 30);
        rateLimits.check("login_email", login.email().toLowerCase(java.util.Locale.ROOT), 10);
        return ApiResponse.ok(auth.login(login));
    }

    @GetMapping("/api/auth/me")
    @RequireActiveAccount
    public ApiResponse<AuthService.User> me() {
        return ApiResponse.ok(requestAccount.user());
    }

    @GetMapping("/api/admin/staff")
    @RequireActiveAccount
    public ApiResponse<List<AuthService.User>> staff() {
        return ApiResponse.ok(auth.staff());
    }

    @PostMapping("/api/admin/staff")
    @RequireActiveAccount
    public ApiResponse<AuthService.User> addStaff(@Valid @RequestBody AuthService.StaffAccount account) {
        return ApiResponse.ok(auth.addSupport(account));
    }

    @PatchMapping("/api/admin/staff")
    @RequireActiveAccount
    public ApiResponse<AuthService.User> changeStaff(@Valid @RequestBody AuthService.StaffStatus status) {
        return ApiResponse.ok(auth.changeStaff(status));
    }
}
