package com.smartshop.common;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;

@Component
public class Idempotency {
    private record Stored(String requestHash, String resourceId) {}
    private static final Pattern VALID_KEY = Pattern.compile("[a-zA-Z0-9._:-]{1,100}");
    private final JdbcClient db;
    private final JsonData json;
    private final Clock clock;

    public Idempotency(JdbcClient db, JsonData json, Clock clock) {
        this.db = db;
        this.json = json;
        this.clock = clock;
    }

    // The caller holds this row through the full business transaction, including replay lookup and write.
    public void lockAccount(long userId) {
        db.sql("SELECT id FROM shop_user WHERE id=? AND active=TRUE FOR UPDATE").param(userId).query(Long.class)
                .optional().orElseThrow(() -> BusinessException.denied("ACCOUNT_DISABLED", "账号不可用"));
    }

    public Optional<String> replay(long userId, String operation, String key, Object request) {
        if (key == null || !VALID_KEY.matcher(key).matches()) {
            throw BusinessException.invalid("INVALID_IDEMPOTENCY_KEY", "需要有效的 Idempotency-Key");
        }
        return db.sql("""
                SELECT request_hash AS requestHash,resource_id AS resourceId FROM idempotent_operation
                WHERE customer_id=? AND operation=? AND operation_key=?
                """).params(userId, operation, key).query(Stored.class).optional().map(stored -> {
            if (!stored.requestHash().equals(hash(request))) {
                throw BusinessException.conflict("IDEMPOTENCY_CONFLICT", "同一个幂等键不能用于不同的申请");
            }
            return stored.resourceId();
        });
    }

    public void save(long userId, String operation, String key, Object request, String resourceId) {
        db.sql("""
                INSERT INTO idempotent_operation(customer_id,operation,operation_key,request_hash,resource_id,created_at)
                VALUES(?,?,?,?,?,?)
                """).params(userId, operation, key, hash(request), resourceId, Timestamp.from(clock.instant())).update();
    }

    private String hash(Object request) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(json.encode(request).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
