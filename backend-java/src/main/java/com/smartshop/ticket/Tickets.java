package com.smartshop.ticket;

import com.smartshop.auth.AuthService.User;
import com.smartshop.common.BusinessException;
import com.smartshop.common.Idempotency;
import com.smartshop.order.Orders;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class Tickets {
    public record Intake(@Size(max=36) String orderId, @NotBlank @Size(max=60) String category,
                         @NotBlank @Size(max=20) String priority, @NotBlank @Size(max=120) String subject,
                         @NotBlank @Size(max=1500) String summary, @NotNull @Size(max=1500) String suggestedReply,
                         @NotBlank @Size(max=2000) String description) {}
    public record Manual(@Size(max=36) String orderId, @NotBlank @Size(max=60) String category,
                         @NotBlank @Size(max=120) String subject, @NotBlank @Size(max=1500) String description) {
        public Intake intake() { return new Intake(orderId, category, "NORMAL", subject, description, "", description); }
    }
    public record Edit(@Size(max=20) String status, boolean takeOver, @Size(max=1500) String suggestedReply,
                       @Size(max=1500) String summary) {}
    public record Reply(@NotBlank @Size(max=2000) String message) {}
    public record Message(String id, String authorName, String message, Instant createdAt) {}
    public record View(String id, String orderId, String category, String priority, String subject, String summary,
                       String suggestedReply, String description, String status, Long assigneeId, Instant createdAt,
                       List<Message> messages) {}
    private record Row(View view, long customerId) {}

    private static final Set<String> CATEGORIES = Set.of("QUALITY", "LOGISTICS", "AFTERSALE", "COMPLAINT", "OTHER");
    private static final Set<String> PRIORITIES = Set.of("LOW", "NORMAL", "MEDIUM", "HIGH", "URGENT");
    private static final Map<String, Set<String>> NEXT = Map.of("OPEN", Set.of("IN_PROGRESS"),
            "IN_PROGRESS", Set.of("RESOLVED"), "RESOLVED", Set.of("IN_PROGRESS", "CLOSED"));
    private final JdbcClient db;
    private final Orders orders;
    private final Idempotency idempotency;
    private final Clock clock;

    public Tickets(JdbcClient db, Orders orders, Idempotency idempotency, Clock clock) {
        this.db = db;
        this.orders = orders;
        this.idempotency = idempotency;
        this.clock = clock;
    }

    public List<View> list(User user) {
        String query = "SELECT * FROM ticket";
        String sort = " ORDER BY created_at DESC,id LIMIT 100";
        var statement = user.staff() ? db.sql(query + sort) : db.sql(query + " WHERE customer_id=?" + sort).param(user.id());
        return statement.query(this::row).list().stream().map(row -> visible(row.view(), user, List.of())).toList();
    }

    public View get(User user, String id) {
        View view = existing(user, id, false);
        var messages = db.sql("""
                SELECT m.id,u.display_name,m.message,m.created_at FROM ticket_message m
                JOIN shop_user u ON m.actor_id=u.id WHERE m.ticket_id=? ORDER BY m.created_at,m.id
                """).param(id).query((row, index) -> new Message(row.getString("id"), row.getString("display_name"),
                row.getString("message"), Orders.instant(row, "created_at"))).list();
        return visible(view, user, messages);
    }

    @Transactional
    public View create(User user, Intake input, String key) {
        if (user.staff()) throw BusinessException.denied("FORBIDDEN", "请使用顾客账号提交工单");
        if (!CATEGORIES.contains(input.category()) || !PRIORITIES.contains(input.priority())) {
            throw BusinessException.invalid("INVALID_TICKET_CATEGORY", "工单分类或优先级无效");
        }
        idempotency.lockAccount(user.id());
        var replay = idempotency.replay(user.id(), "ticket", key, input);
        if (replay.isPresent()) return get(user, replay.get());
        if (input.orderId() != null) orders.header(user, input.orderId(), false);
        String id = UUID.randomUUID().toString();
        db.sql("""
                INSERT INTO ticket(id,customer_id,order_id,category,priority,subject,summary,suggested_reply,description,status,created_at)
                VALUES(:id,:user,:orderId,:category,:priority,:subject,:summary,:reply,:description,'OPEN',:at)
                """).param("id", id).param("user", user.id()).param("orderId", input.orderId(), Types.VARCHAR)
                .param("category", input.category()).param("priority", input.priority()).param("subject", input.subject())
                .param("summary", input.summary()).param("reply", input.suggestedReply()).param("description", input.description())
                .param("at", Timestamp.from(clock.instant())).update();
        audit(id, user.id(), "OPEN", "CREATED");
        idempotency.save(user.id(), "ticket", key, input, id);
        return get(user, id);
    }

    @Transactional
    public View edit(User user, String id, Edit input) {
        if (!user.staff()) throw BusinessException.denied("FORBIDDEN", "只有客服可以更新工单");
        View before = existing(user, id, true);
        requireAssignee(user, before);
        if ("CLOSED".equals(before.status())) throw BusinessException.conflict("TICKET_CLOSED", "工单已关闭");
        Long assignee = input.takeOver() ? Long.valueOf(user.id()) : before.assigneeId();
        String status = input.status();
        if (status == null) status = input.takeOver() && "OPEN".equals(before.status()) ? "IN_PROGRESS" : before.status();
        if ((!status.equals(before.status()) && !NEXT.getOrDefault(before.status(), Set.of()).contains(status))
                || (!"OPEN".equals(status) && assignee == null)) {
            throw BusinessException.conflict("INVALID_TRANSITION", "工单须由客服接管并按正常顺序流转");
        }
        db.sql("UPDATE ticket SET assignee_id=:assignee,status=:status,suggested_reply=:reply,summary=:summary WHERE id=:id")
                .param("assignee", assignee, Types.BIGINT).param("status", status)
                .param("reply", input.suggestedReply() == null ? before.suggestedReply() : input.suggestedReply())
                .param("summary", input.summary() == null ? before.summary() : input.summary()).param("id", id).update();
        audit(id, user.id(), status, input.takeOver() ? "TAKEOVER" : "UPDATED");
        return get(user, id);
    }

    @Transactional
    public View reply(User user, String id, Reply input) {
        View before = existing(user, id, true);
        if (user.staff()) {
            requireAssignee(user, before);
            if (before.assigneeId() == null) throw BusinessException.conflict("NOT_ASSIGNED", "请先接管工单");
        }
        if ("CLOSED".equals(before.status())) throw BusinessException.conflict("TICKET_CLOSED", "工单已关闭");
        db.sql("INSERT INTO ticket_message(id,ticket_id,actor_id,message,created_at) VALUES(?,?,?,?,?)")
                .params(UUID.randomUUID().toString(), id, user.id(), input.message(), Timestamp.from(clock.instant())).update();
        audit(id, user.id(), before.status(), "REPLIED");
        return get(user, id);
    }

    private void requireAssignee(User user, View ticket) {
        if (ticket.assigneeId() != null && ticket.assigneeId() != user.id() && !"ADMIN".equals(user.role())) {
            throw BusinessException.denied("TICKET_ASSIGNED", "工单已由其他客服接管");
        }
    }

    private void audit(String id, long actor, String status, String event) {
        db.sql("INSERT INTO ticket_history(ticket_id,actor_id,status,event,created_at) VALUES(?,?,?,?,?)")
                .params(id, actor, status, event, Timestamp.from(clock.instant())).update();
    }

    private View existing(User user, String id, boolean lock) {
        return db.sql("SELECT * FROM ticket WHERE id=?" + (lock ? " FOR UPDATE" : "")).param(id).query(this::row).optional()
                .filter(row -> user.staff() || row.customerId() == user.id()).map(Row::view)
                .orElseThrow(() -> BusinessException.missing("工单"));
    }

    private Row row(ResultSet row, int index) throws SQLException {
        return new Row(new View(row.getString("id"), row.getString("order_id"), row.getString("category"),
                row.getString("priority"), row.getString("subject"), row.getString("summary"), row.getString("suggested_reply"),
                row.getString("description"), row.getString("status"), row.getObject("assignee_id", Long.class),
                Orders.instant(row, "created_at"), List.of()), row.getLong("customer_id"));
    }

    private View visible(View view, User user, List<Message> messages) {
        return new View(view.id(), view.orderId(), view.category(), view.priority(), view.subject(),
                user.staff() ? view.summary() : "", user.staff() ? view.suggestedReply() : "", view.description(), view.status(),
                view.assigneeId(), view.createdAt(), messages);
    }
}
