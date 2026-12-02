package com.smartshop.common;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HexFormat;

/** 校验 Agent 的服务身份和退货确认签名。 */
@Component
public class InternalTrust {
    private String secret;
    private Clock clock;

    @Autowired
    public InternalTrust(@Value("${smartshop.internal-secret}") String secret, Clock clock) {
        if (secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("SMARTSHOP_INTERNAL_SECRET requires at least 32 UTF-8 bytes");
        }
        this.secret = secret;
        this.clock = clock;
    }

    public String secret() { return secret; }

    public void require(String supplied) {
        if (!equal(secret, supplied)) throw BusinessException.denied("INVALID_SERVICE_CREDENTIALS", "服务身份校验失败");
    }

    public void requireReturnApproval(long userId, String orderId, String itemId, String reason,
                                      String key, String expires, String proof) {
        long expiry;
        try {
            expiry = Long.parseLong(expires);
        } catch (NumberFormatException e) {
            throw invalidApproval();
        }
        long now = clock.instant().getEpochSecond();
        if (expiry <= now || expiry > now + 600) throw invalidApproval();
        // 签名覆盖身份、订单明细、理由和幂等键，改动任何一项都会使确认失效。
        String payload = String.join("\n", "return", Long.toString(userId), orderId, itemId, key, expires, reason);
        if (!equal(sign(payload), proof)) throw invalidApproval();
    }

    private String sign(String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private boolean equal(String expected, String supplied) {
        return supplied != null && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8));
    }

    private BusinessException invalidApproval() {
        return BusinessException.denied("INVALID_APPROVAL", "确认记录已过期或与申请信息不匹配");
    }
}
