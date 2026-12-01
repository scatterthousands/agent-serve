package com.smartshop.order;

import com.smartshop.auth.AuthService.User;
import com.smartshop.common.BusinessException;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class Orders {
    public record Item(String id, String sku, String name, int quantity, BigDecimal price) {}
    public record Order(String id, String status, Instant createdAt, Instant deliveredAt, List<Item> items) {}
    public record Header(String id, long customerId, String status, Instant createdAt, Instant deliveredAt) {}
    public record Event(Instant at, String description) {}
    public record Logistics(String orderId, String trackingNumber, String carrier, String status, List<Event> events) {}
    public record ChangeStatus(@NotBlank @Size(max=20) String status) {}
    public record ShipmentInput(@NotBlank @Size(max=80) String trackingNumber,
                                @NotBlank @Size(max=100) String carrier,
                                @NotBlank @Size(max=20) String status,
                                @NotBlank @Size(max=500) String description) {}

    private static final Map<String, Set<String>> NEXT = Map.of(
            "PAID", Set.of("SHIPPED", "CANCELLED"), "SHIPPED", Set.of("DELIVERED"));
    private static final Set<String> SHIPMENT_STATUS = Set.of("IN_TRANSIT", "DELAYED", "EXCEPTION", "DELIVERED");
    private final JdbcClient db;
    private final Clock clock;

    public Orders(JdbcClient db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    public List<Order> list(User user) {
        String query = "SELECT * FROM shop_order";
        String sort = " ORDER BY created_at DESC,id LIMIT 100";
        var statement = user.staff() ? db.sql(query + sort)
                : db.sql(query + " WHERE customer_id=?" + sort).param(user.id());
        return statement.query(this::mapOrder).list().stream().map(this::detail).toList();
    }

    public Order get(User user, String id) { return detail(header(user, id, false)); }

    public Header header(User user, String id, boolean lock) {
        var query = db.sql("SELECT * FROM shop_order WHERE id=?" + (lock ? " FOR UPDATE" : "")).param(id);
        return query.query(this::mapOrder).optional().filter(row -> user.staff() || row.customerId() == user.id())
                .orElseThrow(() -> BusinessException.missing("订单"));
    }

    public Item item(String orderId, String itemId) {
        return db.sql("SELECT id,sku_code AS sku,item_name AS name,quantity,price FROM order_item WHERE order_id=? AND id=?")
                .params(orderId, itemId).query(Item.class).optional()
                .orElseThrow(() -> BusinessException.missing("订单商品"));
    }

    public Logistics logistics(User user, String orderId) {
        header(user, orderId, false);
        List<Event> events = db.sql("SELECT happened_at,description FROM shipment_event WHERE order_id=? ORDER BY happened_at,id")
                .param(orderId).query((row, index) -> new Event(instant(row, "happened_at"), row.getString("description"))).list();
        return db.sql("SELECT * FROM shipment WHERE order_id=?").param(orderId)
                .query((row, index) -> new Logistics(orderId, row.getString("tracking_number"),
                        row.getString("carrier"), row.getString("status"), events)).optional()
                .orElseThrow(() -> BusinessException.missing("物流单"));
    }

    @Transactional
    public Order changeStatus(User admin, String orderId, ChangeStatus input) {
        Header order = header(admin, orderId, true);
        if (order.status().equals(input.status())) return detail(order);
        boolean delivering = "DELIVERED".equals(input.status());
        if (delivering && "SHIPPED".equals(order.status()) && !hasShipment(orderId)) {
            throw BusinessException.conflict("SHIPMENT_REQUIRED", "请先创建物流单，再确认订单签收");
        }
        Instant changedAt = clock.instant();
        transition(order, input.status(), changedAt);
        if (delivering) {
            db.sql("UPDATE shipment SET status='DELIVERED' WHERE order_id=?").param(orderId).update();
            appendShipmentEvent(orderId, changedAt, "管理员确认顾客已签收");
        }
        return get(admin, orderId);
    }

    @Transactional
    public Logistics writeShipment(User admin, String orderId, ShipmentInput input) {
        Header order = header(admin, orderId, true);
        Instant changedAt = clock.instant();
        if (!SHIPMENT_STATUS.contains(input.status())) {
            throw BusinessException.invalid("INVALID_SHIPMENT_STATUS", "物流状态无效");
        }
        if ("CANCELLED".equals(order.status()) || ("DELIVERED".equals(order.status()) && !"DELIVERED".equals(input.status()))) {
            throw BusinessException.conflict("INVALID_TRANSITION", "当前订单不可更新到该物流状态");
        }
        if ("PAID".equals(order.status())) {
            if ("DELIVERED".equals(input.status())) {
                throw BusinessException.conflict("INVALID_TRANSITION", "订单发货后才能签收");
            }
            transition(order, "SHIPPED", changedAt);
        }
        if ("SHIPPED".equals(order.status()) && "DELIVERED".equals(input.status())) transition(order, "DELIVERED", changedAt);
        if (hasShipment(orderId)) {
            db.sql("UPDATE shipment SET tracking_number=?,carrier=?,status=? WHERE order_id=?")
                    .params(input.trackingNumber(), input.carrier(), input.status(), orderId).update();
        } else {
            db.sql("INSERT INTO shipment(tracking_number,carrier,status,order_id) VALUES(?,?,?,?)")
                    .params(input.trackingNumber(), input.carrier(), input.status(), orderId).update();
        }
        appendShipmentEvent(orderId, changedAt, input.description());
        return logistics(admin, orderId);
    }

    private boolean hasShipment(String orderId) {
        return db.sql("SELECT order_id FROM shipment WHERE order_id=?").param(orderId)
                .query(String.class).optional().isPresent();
    }

    private void appendShipmentEvent(String orderId, Instant at, String description) {
        db.sql("INSERT INTO shipment_event(order_id,happened_at,description) VALUES(?,?,?)")
                .params(orderId, Timestamp.from(at), description).update();
    }

    private void transition(Header order, String next, Instant changedAt) {
        if (!NEXT.getOrDefault(order.status(), Set.of()).contains(next)) {
            throw BusinessException.conflict("INVALID_TRANSITION", "订单状态流转不允许");
        }
        if ("DELIVERED".equals(next)) {
            db.sql("UPDATE shop_order SET status=?,delivered_at=? WHERE id=?")
                    .params(next, Timestamp.from(changedAt), order.id()).update();
        } else {
            db.sql("UPDATE shop_order SET status=? WHERE id=?").params(next, order.id()).update();
        }
    }

    private Header mapOrder(ResultSet row, int index) throws SQLException {
        return new Header(row.getString("id"), row.getLong("customer_id"), row.getString("status"),
                instant(row, "created_at"), instant(row, "delivered_at"));
    }

    private Order detail(Header h) {
        var items = db.sql("SELECT id,sku_code AS sku,item_name AS name,quantity,price FROM order_item WHERE order_id=? ORDER BY id")
                .param(h.id()).query(Item.class).list();
        return new Order(h.id(), h.status(), h.createdAt(), h.deliveredAt(), items);
    }

    public static Instant instant(ResultSet row, String name) throws SQLException {
        Timestamp value = row.getTimestamp(name);
        return value == null ? null : value.toInstant();
    }
}
