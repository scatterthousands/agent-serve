package com.smartshop.config;

import com.smartshop.auth.AuthService;
import jakarta.validation.Validator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class InitialAdmin implements ApplicationRunner {
    private final JdbcClient db;
    private final PasswordEncoder passwords;
    private final Validator validator;
    private final String email;
    private final String password;

    public InitialAdmin(JdbcClient db, PasswordEncoder passwords, Validator validator,
                        @Value("${smartshop.admin-email}") String email,
                        @Value("${smartshop.admin-password}") String password) {
        this.db = db;
        this.passwords = passwords;
        this.validator = validator;
        this.email = email.strip().toLowerCase(Locale.ROOT);
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (email.isEmpty()) return;
        if (db.sql("SELECT id FROM shop_user WHERE email=? AND role='ADMIN'").param(email).query(Long.class).optional().isPresent()) {
            return;
        }
        var admin = new AuthService.StaffAccount(email, "商城管理员", password);
        if (!validator.validate(admin).isEmpty() || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("SMARTSHOP_ADMIN_EMAIL or SMARTSHOP_ADMIN_PASSWORD is invalid");
        }
        db.sql("INSERT INTO shop_user(email,display_name,password_hash,role) VALUES(?,?,?,'ADMIN')")
                .params(email, admin.name(), passwords.encode(password)).update();
    }
}
