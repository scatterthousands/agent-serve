package com.smartshop.config;

import com.smartshop.mapper.AuthMapper;
import com.smartshop.service.AuthService.StaffAccount;
import jakarta.validation.Validator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class InitialAdmin implements ApplicationRunner {
    @Autowired
    private AuthMapper authMapper;

    @Autowired
    private PasswordEncoder passwords;

    @Autowired
    private Validator validator;

    @Value("${smartshop.admin-email}")
    private String email;

    @Value("${smartshop.admin-password}")
    private String password;

    @Override
    public void run(ApplicationArguments args) {
        String normalizedEmail = email.strip().toLowerCase(Locale.ROOT);
        // 已建立的管理员账号保留现有密码及状态，空邮件配置表示无需初始化。
        if (normalizedEmail.isEmpty() || authMapper.findAdminId(normalizedEmail).isPresent()) {
            return;
        }
        var admin = new StaffAccount(normalizedEmail, "商城管理员", password);
        if (!validator.validate(admin).isEmpty() || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("SMARTSHOP_ADMIN_EMAIL or SMARTSHOP_ADMIN_PASSWORD is invalid");
        }
        authMapper.insertUser(admin.email(), admin.name(), "ADMIN", passwords.encode(password));
    }
}
