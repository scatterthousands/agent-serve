package com.smartshop.common;

import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InternalTrustTest {
    @Test
    void proofBindsUserItemKeyReasonAndExpiry() throws Exception {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        String secret = UUID.randomUUID().toString();
        var trust = new InternalTrust(secret, clock);
        String expiry = Long.toString(now.plusSeconds(600).getEpochSecond());
        String proof = sign(secret, expiry);
        assertDoesNotThrow(() -> trust.requireReturnApproval(1, "ORD-1", "ITEM-1", "broken", "once", expiry, proof));
        assertThrows(BusinessException.class, () -> trust.requireReturnApproval(2, "ORD-1", "ITEM-1", "broken", "once", expiry, proof));
        assertThrows(BusinessException.class, () -> trust.requireReturnApproval(1, "ORD-1", "ITEM-2", "broken", "once", expiry, proof));
        assertThrows(BusinessException.class, () -> trust.requireReturnApproval(1, "ORD-1", "ITEM-1", "different", "once", expiry, proof));
        assertThrows(BusinessException.class, () -> trust.requireReturnApproval(1, "ORD-1", "ITEM-1", "broken", "twice", expiry, proof));
        String far = Long.toString(now.plusSeconds(601).getEpochSecond());
        String farProof = sign(secret, far);
        assertThrows(BusinessException.class, () -> trust.requireReturnApproval(1, "ORD-1", "ITEM-1", "broken", "once", far, farProof));
    }

    private String sign(String secret, String expiry) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String payload = String.join("\n", "return", "1", "ORD-1", "ITEM-1", "once", expiry, "broken");
        return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }
}
