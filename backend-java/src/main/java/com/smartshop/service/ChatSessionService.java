package com.smartshop.service;

/** 维护 Java 网关使用的顾客会话所有权。 */
public interface ChatSessionService {
    void createIfAbsent(long customer, String sessionId);

    void require(long customer, String sessionId);
}
