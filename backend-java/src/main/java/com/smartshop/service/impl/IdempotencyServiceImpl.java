package com.smartshop.service.impl;

import com.smartshop.common.BusinessException;
import com.smartshop.common.JsonData;
import com.smartshop.mapper.IdempotencyMapper;
import com.smartshop.mapper.IdempotencyMapper.Stored;
import com.smartshop.service.IdempotencyService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;

@Service
public class IdempotencyServiceImpl implements IdempotencyService {

    private static final Pattern VALID_KEY = Pattern.compile("[a-zA-Z0-9._:-]{1,100}");

    @Autowired
    private IdempotencyMapper idempotencyMapper;

    @Autowired
    private JsonData json;

    @Autowired
    private Clock clock;

    @Override
    public void lockAccount(long userId) {
        if (idempotencyMapper.lockActiveAccount(userId) == null) {
            throw BusinessException.denied("ACCOUNT_DISABLED", "账号不可用");
        }
    }

    @Override
    public Optional<String> replay(long userId, String operation, String key, Object request) {
        if (key == null || !VALID_KEY.matcher(key).matches()) {
            throw BusinessException.invalid("INVALID_IDEMPOTENCY_KEY", "需要有效的 Idempotency-Key");
        }

        Stored stored = idempotencyMapper.find(userId, operation, key);
        if (stored == null) {
            return Optional.empty();
        }

        // 只有同一个账号、操作、幂等键和请求内容都一致时，才复用已创建的资源。
        if (!stored.requestHash().equals(hash(request))) {
            throw BusinessException.conflict("IDEMPOTENCY_CONFLICT", "同一个幂等键不能用于不同的申请");
        }
        return Optional.of(stored.resourceId());
    }

    @Override
    public void save(long userId, String operation, String key, Object request, String resourceId) {
        idempotencyMapper.insert(userId, operation, key, hash(request), resourceId, clock.instant());
    }

    private String hash(Object request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = json.encode(request).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
