package com.smartshop.mapper;

import com.smartshop.service.ReturnService.History;
import com.smartshop.service.ReturnService.Policy;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface ReturnMapper {

    record Row(String id, String orderId, String orderItemId, String reason, String status, Instant createdAt) {}

    @Select("SELECT window_days, description FROM return_policy WHERE id = 1")
    Policy findPolicy();

    @Update("UPDATE return_policy SET window_days = #{windowDays}, description = #{description} WHERE id = 1")
    int updatePolicy(Policy policy);

    List<Row> findAll(@Param("customerId") Long customerId);

    Row findById(@Param("id") String id, @Param("customerId") Long customerId, @Param("lock") boolean lock);

    @Select("SELECT id FROM return_request WHERE item_id = #{itemId}")
    String findIdByItemId(@Param("itemId") String itemId);

    @Insert("""
            INSERT INTO return_request(id, customer_id, order_id, item_id, reason, status, created_at)
            VALUES(#{id}, #{customerId}, #{orderId}, #{itemId}, #{reason}, 'REQUESTED', #{createdAt})
            """)
    int insert(@Param("id") String id, @Param("customerId") long customerId, @Param("orderId") String orderId,
               @Param("itemId") String itemId, @Param("reason") String reason, @Param("createdAt") Instant createdAt);

    @Update("UPDATE return_request SET status = #{status} WHERE id = #{id}")
    int updateStatus(@Param("id") String id, @Param("status") String status);

    @Insert("""
            INSERT INTO return_history(return_id, actor_id, status, note, created_at)
            VALUES(#{id}, #{actorId}, #{status}, #{note}, #{createdAt})
            """)
    int insertHistory(@Param("id") String id, @Param("actorId") long actorId, @Param("status") String status,
                      @Param("note") String note, @Param("createdAt") Instant createdAt);

    @Select("""
            SELECT status, note, created_at
            FROM return_history
            WHERE return_id = #{id}
            ORDER BY created_at, id
            """)
    List<History> findHistory(@Param("id") String id);
}
