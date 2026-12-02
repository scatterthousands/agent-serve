package com.smartshop.service.impl;

import com.smartshop.common.BusinessException;
import com.smartshop.mapper.ChatSessionMapper;
import com.smartshop.service.ChatSessionService;
import com.smartshop.service.IdempotencyService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;

@Service
public class ChatSessionServiceImpl implements ChatSessionService {
    @Autowired
    private ChatSessionMapper sessionMapper;

    @Autowired
    private IdempotencyService idempotency;

    @Autowired
    private Clock clock;

    @Override
    @Transactional
    public void createIfAbsent(long customer, String sessionId) {
        // 同一个顾客的并发请求先锁定账号，再检查和插入会话。
        idempotency.lockAccount(customer);
        if (!exists(customer, sessionId)) {
            sessionMapper.insert(customer, sessionId, clock.instant());
        }
    }

    @Override
    public void require(long customer, String sessionId) {
        if (!exists(customer, sessionId)) {
            throw BusinessException.missing("会话");
        }
    }

    private boolean exists(long customer, String sessionId) {
        return sessionMapper.countByCustomerAndSession(customer, sessionId) > 0;
    }
}
