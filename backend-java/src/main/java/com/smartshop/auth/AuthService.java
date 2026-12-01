package com.smartshop.auth;

import com.smartshop.common.BusinessException;
import com.smartshop.config.SecurityConfig;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;

@Service
public class AuthService {
    public record User(long id, String email, String name, String role, boolean active) {
        public boolean staff() { return !"CUSTOMER".equals(role); }
    }

    public record Login(@NotBlank @Email @Size(max = 254) String email, @NotBlank @Size(max = 72) String password) {}
    public record Token(String token, User user) {}
    public record StaffAccount(@NotBlank @Email @Size(max = 254) String email,
                               @NotBlank @Size(max = 100) String name,
                               @NotBlank @Size(min = 12, max = 72) String password) {}
    public record StaffStatus(@Positive long id, boolean active) {}

    private record Credential(User user, String passwordHash) {}

    private static final String USERS = "SELECT id,email,display_name AS name,role,active FROM shop_user";
    private final JdbcClient db;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder encoder;
    private final Clock clock;

    public AuthService(JdbcClient db, PasswordEncoder passwordEncoder, JwtEncoder encoder, Clock clock) {
        this.db = db;
        this.passwordEncoder = passwordEncoder;
        this.encoder = encoder;
        this.clock = clock;
    }

    public Token login(Login input) {
        Credential account = db.sql("SELECT * FROM shop_user WHERE email=?")
                .param(input.email().toLowerCase(Locale.ROOT))
                .query((row, rowNumber) -> new Credential(new User(row.getLong("id"), row.getString("email"),
                        row.getString("display_name"), row.getString("role"), row.getBoolean("active")),
                        row.getString("password_hash"))).optional().orElse(null);
        if (account == null || !account.user().active() || !validLength(input.password())
                || !passwordEncoder.matches(input.password(), account.passwordHash())) {
            throw new BusinessException(HttpStatus.UNAUTHORIZED, "BAD_CREDENTIALS", "邮箱或密码不正确");
        }
        var now = clock.instant();
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(SecurityConfig.ISSUER)
                .subject(Long.toString(account.user().id())).claim("role", account.user().role())
                .issuedAt(now).expiresAt(now.plus(1, ChronoUnit.HOURS)).build();
        Jwt token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims));
        return new Token(token.getTokenValue(), account.user());
    }

    public User current(Jwt jwt) {
        var user = db.sql(USERS + " WHERE id=? AND active=TRUE").param(Long.parseLong(jwt.getSubject()))
                .query(User.class).optional().orElseThrow(() -> BusinessException.denied("ACCOUNT_DISABLED", "账号不可用"));
        if (!user.role().equals(jwt.getClaimAsString("role"))) {
            throw BusinessException.denied("ROLE_CHANGED", "权限已变更，请重新登录");
        }
        return user;
    }

    public List<User> staff() {
        return db.sql(USERS + " WHERE role IN ('SUPPORT','ADMIN') ORDER BY id").query(User.class).list();
    }

    public User addSupport(StaffAccount input) {
        if (!validLength(input.password())) {
            throw BusinessException.invalid("INVALID_PASSWORD", "密码长度不能超过 72 字节");
        }
        String email = input.email().toLowerCase(Locale.ROOT);
        db.sql("INSERT INTO shop_user(email,display_name,role,password_hash) VALUES(?,?,'SUPPORT',?)")
                .params(email, input.name(), passwordEncoder.encode(input.password())).update();
        return db.sql(USERS + " WHERE email=?").param(email).query(User.class).single();
    }

    public User changeStaff(StaffStatus input) {
        if (db.sql("UPDATE shop_user SET active=? WHERE id=? AND role='SUPPORT'")
                .params(input.active(), input.id()).update() != 1) {
            throw BusinessException.missing("客服账号");
        }
        return db.sql(USERS + " WHERE id=?").param(input.id()).query(User.class).single();
    }

    private boolean validLength(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length <= 72;
    }
}
