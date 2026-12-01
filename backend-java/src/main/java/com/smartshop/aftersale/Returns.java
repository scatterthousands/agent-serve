package com.smartshop.aftersale;

import com.smartshop.auth.AuthService.User;
import com.smartshop.common.BusinessException;
import com.smartshop.common.Idempotency;
import com.smartshop.order.Orders;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class Returns {
    public record Draft(@NotBlank @Size(max=36) String orderId, @NotBlank @Size(max=36) String orderItemId,
                        @NotBlank @Size(max=1000) String reason) {}
    public record Manual(@NotBlank @Size(max=36) String orderId, @NotBlank @Size(max=36) String orderItemId,
                         @NotBlank @Size(max=1000) String reason, boolean confirmed) {
        public Draft draft() { return new Draft(orderId, orderItemId, reason); }
    }
    public record Policy(@Min(1) @Max(365) int windowDays, @NotBlank @Size(max=1500) String description) {}
    public record Eligibility(boolean eligible, String reason, int windowDays) {}
    public record History(String status, String note, Instant createdAt) {}
    public record View(String id, String orderId, String orderItemId, String reason, String status,
                       Instant createdAt, List<History> history) {}
    public record Change(@NotBlank @Size(max=20) String status, @NotBlank @Size(max=1000) String note) {}

    private record Row(String id, long customerId, String orderId, String itemId, String reason, String status, Instant createdAt) {}
    private static final String OP = "return";
    private static final Map<String, Set<String>> NEXT = Map.of(
            "REQUESTED", Set.of("APPROVED", "REJECTED"), "APPROVED", Set.of("RECEIVED"), "RECEIVED", Set.of("REFUNDED"));
    private final JdbcClient db;
    private final Orders orders;
    private final Idempotency idempotency;
    private final Clock clock;

    public Returns(JdbcClient db, Orders orders, Idempotency idempotency, Clock clock) {
        this.db = db;
        this.orders = orders;
        this.idempotency = idempotency;
        this.clock = clock;
    }

    public Policy policy() {
        return db.sql("SELECT window_days AS windowDays,description FROM return_policy WHERE id=1")
                .query(Policy.class).single();
    }

    public Policy changePolicy(Policy policy) {
        db.sql("UPDATE return_policy SET window_days=?,description=? WHERE id=1")
                .params(policy.windowDays(), policy.description()).update();
        return policy;
    }

    public List<View> list(User user) {
        String query = "SELECT * FROM return_request";
        String sort = " ORDER BY created_at DESC,id LIMIT 100";
        var statement = user.staff() ? db.sql(query + sort) : db.sql(query + " WHERE customer_id=?" + sort).param(user.id());
        return statement.query(this::row).list().stream().map(this::view).toList();
    }

    public View get(User user, String id) { return view(existing(user, id, false)); }

    public Eligibility eligibility(User user, Draft draft) {
        requireCustomer(user);
        return qualify(orders.header(user, draft.orderId(), false), draft.orderItemId());
    }

    @Transactional
    public View create(User user, Draft draft, String key) {
        requireCustomer(user);
        idempotency.lockAccount(user.id());
        var replay = idempotency.replay(user.id(), OP, key, draft);
        if (replay.isPresent()) return get(user, replay.get());
        var order = orders.header(user, draft.orderId(), true);
        Eligibility eligibility = qualify(order, draft.orderItemId());
        if (!eligibility.eligible()) throw BusinessException.conflict("RETURN_INELIGIBLE", eligibility.reason());
        String id = UUID.randomUUID().toString();
        db.sql("""
                INSERT INTO return_request(id,customer_id,order_id,item_id,reason,status,created_at)
                VALUES(?,?,?,?,?,'REQUESTED',?)
                """).params(id, user.id(), draft.orderId(), draft.orderItemId(), draft.reason(), Timestamp.from(clock.instant())).update();
        audit(id, user.id(), "REQUESTED", "已提交，等待客服审核");
        idempotency.save(user.id(), OP, key, draft, id);
        return get(user, id);
    }

    @Transactional
    public View transition(User user, String id, Change change) {
        if (!user.staff()) throw BusinessException.denied("FORBIDDEN", "只有客服可以审核售后");
        Row before = existing(user, id, true);
        if (!NEXT.getOrDefault(before.status(), Set.of()).contains(change.status())) {
            throw BusinessException.conflict("INVALID_TRANSITION", "售后状态流转不允许");
        }
        db.sql("UPDATE return_request SET status=? WHERE id=?").params(change.status(), id).update();
        audit(id, user.id(), change.status(), change.note());
        return get(user, id);
    }

    private Eligibility qualify(Orders.Header order, String itemId) {
        orders.item(order.id(), itemId);
        int days = policy().windowDays();
        if (!"DELIVERED".equals(order.status()) || order.deliveredAt() == null) {
            return new Eligibility(false, "订单尚未签收，当前不符合退货条件", days);
        }
        if (clock.instant().isAfter(order.deliveredAt().plus(days, ChronoUnit.DAYS))) {
            return new Eligibility(false, "商品已超过退货申请期限", days);
        }
        if (db.sql("SELECT id FROM return_request WHERE item_id=?").param(itemId).query(String.class).optional().isPresent()) {
            return new Eligibility(false, "此商品已经提交过售后申请", days);
        }
        return new Eligibility(true, "符合退货申请条件，提交后需要客服审核", days);
    }

    private void audit(String id, long userId, String status, String note) {
        db.sql("INSERT INTO return_history(return_id,actor_id,status,note,created_at) VALUES(?,?,?,?,?)")
                .params(id, userId, status, note, Timestamp.from(clock.instant())).update();
    }

    private Row existing(User user, String id, boolean lock) {
        return db.sql("SELECT * FROM return_request WHERE id=?" + (lock ? " FOR UPDATE" : "")).param(id).query(this::row)
                .optional().filter(row -> user.staff() || row.customerId() == user.id())
                .orElseThrow(() -> BusinessException.missing("售后申请"));
    }

    private Row row(java.sql.ResultSet row, int index) throws java.sql.SQLException {
        return new Row(row.getString("id"), row.getLong("customer_id"), row.getString("order_id"), row.getString("item_id"),
                row.getString("reason"), row.getString("status"), Orders.instant(row, "created_at"));
    }

    private View view(Row row) {
        var history = db.sql("SELECT status,note,created_at FROM return_history WHERE return_id=? ORDER BY created_at,id")
                .param(row.id()).query((result, index) -> new History(result.getString("status"), result.getString("note"),
                        Orders.instant(result, "created_at"))).list();
        return new View(row.id(), row.orderId(), row.itemId(), row.reason(), row.status(), row.createdAt(), history);
    }

    private void requireCustomer(User user) {
        if (user.staff()) throw BusinessException.denied("FORBIDDEN", "请使用订单所属的顾客账号提交申请");
    }
}
