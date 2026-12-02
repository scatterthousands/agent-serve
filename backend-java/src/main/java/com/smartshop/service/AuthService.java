package com.smartshop.service;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.List;

/** 账号认证、当前身份校验与客服账号管理。 */
public interface AuthService {
    record User(long id, String email, String name, String role, boolean active) {
        public boolean staff() {
            return !"CUSTOMER".equals(role);
        }
    }

    record Login(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 72) String password) {}

    record Token(String token, User user) {}

    record StaffAccount(
            @NotBlank @Email @Size(max = 254) String email,
            @NotBlank @Size(max = 100) String name,
            @NotBlank @Size(min = 12, max = 72) String password) {}

    record StaffStatus(@Positive long id, boolean active) {}

    Token login(Login input);

    User current(Jwt jwt);

    List<User> staff();

    User addSupport(StaffAccount input);

    User changeStaff(StaffStatus input);
}
