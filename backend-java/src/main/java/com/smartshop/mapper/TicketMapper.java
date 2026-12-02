package com.smartshop.mapper;

import com.smartshop.service.TicketService.Intake;
import com.smartshop.service.TicketService.Message;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
public interface TicketMapper {

    record Row(String id, String orderId, String category, String priority, String subject, String summary,
               String suggestedReply, String description, String status, Long assigneeId, Instant createdAt) {}

    List<Row> findAll(@Param("customerId") Long customerId);

    Row findById(@Param("id") String id, @Param("customerId") Long customerId, @Param("lock") boolean lock);

    List<Message> findMessages(@Param("id") String id);

    @Insert("""
            INSERT INTO ticket(
                id, customer_id, order_id, category, priority, subject, summary, suggested_reply,
                description, status, created_at
            )
            VALUES(
                #{id}, #{customerId}, #{ticket.orderId,jdbcType=VARCHAR}, #{ticket.category}, #{ticket.priority},
                #{ticket.subject}, #{ticket.summary}, #{ticket.suggestedReply}, #{ticket.description}, 'OPEN', #{createdAt}
            )
            """)
    int insert(@Param("id") String id, @Param("customerId") long customerId, @Param("ticket") Intake ticket,
               @Param("createdAt") Instant createdAt);

    @Update("""
            UPDATE ticket
            SET assignee_id = #{assigneeId,jdbcType=BIGINT}, status = #{status},
                suggested_reply = #{suggestedReply}, summary = #{summary}
            WHERE id = #{id}
            """)
    int update(@Param("id") String id, @Param("assigneeId") Long assigneeId, @Param("status") String status,
               @Param("suggestedReply") String suggestedReply, @Param("summary") String summary);

    @Insert("""
            INSERT INTO ticket_message(id, ticket_id, actor_id, message, created_at)
            VALUES(#{id}, #{ticketId}, #{actorId}, #{message}, #{createdAt})
            """)
    int insertMessage(@Param("id") String id, @Param("ticketId") String ticketId, @Param("actorId") long actorId,
                      @Param("message") String message, @Param("createdAt") Instant createdAt);

    @Insert("""
            INSERT INTO ticket_history(ticket_id, actor_id, status, event, created_at)
            VALUES(#{id}, #{actorId}, #{status}, #{event}, #{createdAt})
            """)
    int insertHistory(@Param("id") String id, @Param("actorId") long actorId, @Param("status") String status,
                      @Param("event") String event, @Param("createdAt") Instant createdAt);
}
