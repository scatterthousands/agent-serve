package com.smartshop.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;

@Mapper
public interface IdempotencyMapper {

    record Stored(String requestHash, String resourceId) {}

    /** 调用方通过事务持有账号行锁，直到幂等记录和业务数据一起提交。 */
    @Select("SELECT id FROM shop_user WHERE id = #{userId} AND active = TRUE FOR UPDATE")
    Long lockActiveAccount(@Param("userId") long userId);

    @Select("""
            SELECT request_hash, resource_id
            FROM idempotent_operation
            WHERE customer_id = #{userId} AND operation = #{operation} AND operation_key = #{key}
            """)
    Stored find(@Param("userId") long userId, @Param("operation") String operation, @Param("key") String key);

    @Insert("""
            INSERT INTO idempotent_operation(customer_id, operation, operation_key, request_hash, resource_id, created_at)
            VALUES(#{userId}, #{operation}, #{key}, #{requestHash}, #{resourceId}, #{createdAt})
            """)
    int insert(@Param("userId") long userId, @Param("operation") String operation, @Param("key") String key,
               @Param("requestHash") String requestHash, @Param("resourceId") String resourceId,
               @Param("createdAt") Instant createdAt);
}
