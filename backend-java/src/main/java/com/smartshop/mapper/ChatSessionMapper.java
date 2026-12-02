package com.smartshop.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.Instant;

/** 会话记录以顾客 ID 和会话 ID 联合标识。 */
@Mapper
public interface ChatSessionMapper {
    @Select("""
            SELECT COUNT(*) FROM ai_session
            WHERE customer_id = #{customer} AND session_id = #{sessionId}
            """)
    int countByCustomerAndSession(@Param("customer") long customer, @Param("sessionId") String sessionId);

    @Insert("""
            INSERT INTO ai_session(customer_id, session_id, created_at)
            VALUES (#{customer}, #{sessionId}, #{createdAt})
            """)
    int insert(@Param("customer") long customer, @Param("sessionId") String sessionId,
               @Param("createdAt") Instant createdAt);
}
