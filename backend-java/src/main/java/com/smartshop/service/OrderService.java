package com.smartshop.service;

import com.smartshop.service.AuthService.User;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** 订单归属校验、订单状态变更和物流查询。 */
public interface OrderService {
    record Item(String id, String sku, String name, int quantity, BigDecimal price) {}

    record Order(String id, String status, Instant createdAt, Instant deliveredAt, List<Item> items) {}

    record Header(String id, long customerId, String status, Instant createdAt, Instant deliveredAt) {}

    record Event(Instant at, String description) {}

    record Logistics(String orderId, String trackingNumber, String carrier, String status, List<Event> events) {}

    record ChangeStatus(@NotBlank @Size(max = 20) String status) {}

    record ShipmentInput(@NotBlank @Size(max = 80) String trackingNumber,
                         @NotBlank @Size(max = 100) String carrier,
                         @NotBlank @Size(max = 20) String status,
                         @NotBlank @Size(max = 500) String description) {}

    List<Order> list(User user);

    Order get(User user, String id);

    /** lock 为 true 时调用方须持有事务，锁定直到整个业务操作提交。 */
    Header header(User user, String id, boolean lock);

    Item item(String orderId, String itemId);

    Logistics logistics(User user, String orderId);

    Order changeStatus(User admin, String orderId, ChangeStatus input);

    Logistics writeShipment(User admin, String orderId, ShipmentInput input);
}
