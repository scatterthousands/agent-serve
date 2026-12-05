package com.smartshop.service.impl;

import com.smartshop.common.BusinessException;
import com.smartshop.config.SecurityConfig;
import com.smartshop.mapper.AuthMapper;
import com.smartshop.mapper.AuthMapper.CredentialRow;
import com.smartshop.service.AuthService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;

@Service
public class AuthServiceImpl implements AuthService {
    @Autowired
    private AuthMapper authMapper;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtEncoder encoder;

    @Autowired
    private Clock clock;

    //2026/12/5/15:17看到此处
    @Override
    public Token login(Login input) {
        String email = input.email().toLowerCase(Locale.ROOT);
        CredentialRow account = authMapper.findCredentialByEmail(email).orElse(null);
        // 各种登录失败使用相同提示，避免暴露账号是否存在或被停用。
        if (account == null || !account.active() || !validLength(input.password())
                || !passwordEncoder.matches(input.password(), account.passwordHash())) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "BAD_CREDENTIALS", "邮箱或密码不正确");
        }

        Instant now = clock.instant();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(SecurityConfig.ISSUER)
                .subject(Long.toString(account.id()))
                .claim("role", account.role())
                .issuedAt(now)
                .expiresAt(now.plus(1, ChronoUnit.HOURS))
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        Jwt token = encoder.encode(JwtEncoderParameters.from(header, claims));
        User user = new User(account.id(), account.email(), account.name(), account.role(), account.active());
        return new Token(token.getTokenValue(), user);
    }

    @Override
    public User current(Jwt jwt) {
        // JWT 验签后仍读取账号状态，使停用和角色变更立即生效。
        User user = authMapper.findEnabledById(Long.parseLong(jwt.getSubject()))
                .orElseThrow(() -> BusinessException.denied("ACCOUNT_DISABLED", "账号不可用"));
        if (!user.role().equals(jwt.getClaimAsString("role"))) {
            throw BusinessException.denied("ROLE_CHANGED", "权限已变更，请重新登录");
        }
        return user;
    }

    @Override
    public List<User> staff() {
        return authMapper.findStaff();
    }

    @Override
    @Transactional
    public User addSupport(StaffAccount input) {
        if (!validLength(input.password())) {
            throw BusinessException.invalid("INVALID_PASSWORD", "密码长度不能超过 72 字节");
        }
        String email = input.email().toLowerCase(Locale.ROOT);
        authMapper.insertUser(email, input.name(), "SUPPORT", passwordEncoder.encode(input.password()));
        return authMapper.findByEmail(email).orElseThrow(() -> BusinessException.missing("客服账号"));
    }

    @Override
    @Transactional
    public User changeStaff(StaffStatus input) {
        if (authMapper.updateSupportActive(input.id(), input.active()) != 1) {
            throw BusinessException.missing("客服账号");
        }
        return authMapper.findById(input.id()).orElseThrow(() -> BusinessException.missing("客服账号"));
    }

    // BCrypt 的限制按 UTF-8 字节数计算，包含中文时与字符数不同。
    private boolean validLength(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }
}
