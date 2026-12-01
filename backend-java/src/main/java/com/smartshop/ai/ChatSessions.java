package com.smartshop.ai;

import com.smartshop.common.BusinessException;
import com.smartshop.common.Idempotency;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;

@Service
public class ChatSessions {
    private final JdbcClient db;
    private final Clock clock;
    private final Idempotency idempotency;

    public ChatSessions(JdbcClient db, Clock clock, Idempotency idempotency) {
        this.db = db;
        this.clock = clock;
        this.idempotency = idempotency;
    }

    @Transactional
    public void createIfAbsent(long customer, String sessionId) {
        idempotency.lockAccount(customer);
        if (!exists(customer, sessionId)) {
            db.sql("INSERT INTO ai_session(customer_id,session_id,created_at) VALUES(?,?,?)")
                    .params(customer, sessionId, Timestamp.from(clock.instant())).update();
        }
    }

    public void require(long customer, String sessionId) {
        if (!exists(customer, sessionId)) throw BusinessException.missing("会话");
    }

    private boolean exists(long customer, String sessionId) {
        return db.sql("SELECT session_id FROM ai_session WHERE customer_id=? AND session_id=?")
                .params(customer, sessionId).query(String.class).optional().isPresent();
    }
}
