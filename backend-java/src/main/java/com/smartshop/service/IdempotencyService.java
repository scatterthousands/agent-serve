package com.smartshop.service;

import java.util.Optional;

/** 由写操作在同一业务事务中调用，统一处理账号锁和幂等键重放。 */
public interface IdempotencyService {

    void lockAccount(long userId);

    Optional<String> replay(long userId, String operation, String key, Object request);

    void save(long userId, String operation, String key, Object request, String resourceId);
}
