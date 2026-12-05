package com.smartshop.service.impl;

import com.smartshop.common.BusinessException;
import com.smartshop.mapper.OrderMapper;
import com.smartshop.mapper.OrderMapper.ShipmentRow;
import com.smartshop.service.AuthService.User;
import com.smartshop.service.OrderService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class OrderServiceImpl implements OrderService {
    private static final Map<String, Set<String>> NEXT = Map.of(
            "PAID", Set.of("SHIPPED", "CANCELLED"),
            "SHIPPED", Set.of("DELIVERED")
    );
    private static final Set<String> SHIPMENT_STATUS = Set.of("IN_TRANSIT", "DELAYED", "EXCEPTION", "DELIVERED");

    @Autowired
    private OrderMapper orderMapper;

    @Autowired
    private Clock clock;

    @Override
    public List<Order> list(User user) {
        Long customerId = user.staff() ? null : user.id();
        return orderMapper.findHeaders(customerId).stream().map(this::detail).toList();
    }

    @Override
    public Order get(User user, String id) {
        return detail(header(user, id, false));
    }

    @Override
    public Header header(User user, String id, boolean lock) {
        Header order = lock ? orderMapper.lockHeader(id) : orderMapper.findHeader(id);
        // 统一越权和不存在的响应，避免暴露其他顾客的订单是否存在。
        if (order == null || (!user.staff() && order.customerId() != user.id())) {
            throw BusinessException.missing("订单");
        }
        return order;
    }

    @Override
    public Item item(String orderId, String itemId) {
        Item item = orderMapper.findItem(orderId, itemId);
        if (item == null) {
            throw BusinessException.missing("订单商品");
        }
        return item;
    }

    @Override
    public Logistics logistics(User user, String orderId) {
        //校验订单是否存在，以及当前用户有没有权限查看它
        header(user, orderId, false); //校验订单是否存在
        ShipmentRow shipment = orderMapper.findShipment(orderId);
        if (shipment == null) {
            throw BusinessException.missing("物流单");
        }
        List<Event> events = orderMapper.findShipmentEvents(orderId).stream()
                .map(row -> new Event(row.happenedAt(), row.description()))
                .toList();
        return new Logistics(orderId, shipment.trackingNumber(), shipment.carrier(), shipment.status(), events);
    }

    /** 签收时以同一个时间点更新订单、物流单和轨迹，重复提交不会追加轨迹。 */
    @Override
    @Transactional
    public Order changeStatus(User admin, String orderId, ChangeStatus input) {
        Header order = header(admin, orderId, true);
        if (order.status().equals(input.status())) {
            return detail(order);
        }
        boolean delivering = "DELIVERED".equals(input.status());
        if (delivering && "SHIPPED".equals(order.status()) && !orderMapper.hasShipment(orderId)) {
            throw BusinessException.conflict("SHIPMENT_REQUIRED", "请先创建物流单，再确认订单签收");
        }

        Instant changedAt = clock.instant();
        transition(order, input.status(), changedAt);
        if (delivering) {
            orderMapper.markShipmentDelivered(orderId);
            orderMapper.insertShipmentEvent(orderId, changedAt, "管理员确认顾客已签收");
        }
        return get(admin, orderId);
    }

    /** 用订单行锁串行化物流写入，使状态流转、物流单及轨迹在同一事务内提交。 */
    @Override
    @Transactional
    public Logistics writeShipment(User admin, String orderId, ShipmentInput input) {
        Header order = header(admin, orderId, true);
        Instant changedAt = clock.instant();
        boolean delivered = "DELIVERED".equals(input.status());
        if (!SHIPMENT_STATUS.contains(input.status())) {
            throw BusinessException.invalid("INVALID_SHIPMENT_STATUS", "物流状态无效");
        }
        if ("CANCELLED".equals(order.status()) || ("DELIVERED".equals(order.status()) && !delivered)) {
            throw BusinessException.conflict("INVALID_TRANSITION", "当前订单不可更新到该物流状态");
        }
        if ("PAID".equals(order.status())) {
            if (delivered) {
                throw BusinessException.conflict("INVALID_TRANSITION", "订单发货后才能签收");
            }
            transition(order, "SHIPPED", changedAt);
        }
        if ("SHIPPED".equals(order.status()) && delivered) {
            transition(order, "DELIVERED", changedAt);
        }

        if (orderMapper.hasShipment(orderId)) {
            //已有配送订单信息则更新
            orderMapper.updateShipment(orderId, input.trackingNumber(), input.carrier(), input.status());
        } else {
            //没有订单信息则插入新订单信息
            orderMapper.insertShipment(orderId, input.trackingNumber(), input.carrier(), input.status());
        }
        orderMapper.insertShipmentEvent(orderId, changedAt, input.description());
        return logistics(admin, orderId);
    }

    private void transition(Header order, String next, Instant changedAt) {
        if (!NEXT.getOrDefault(order.status(), Set.of()).contains(next)) {
            throw BusinessException.conflict("INVALID_TRANSITION", "订单状态流转不允许");
        }
        if ("DELIVERED".equals(next)) {
            orderMapper.markOrderDelivered(order.id(), changedAt);
        } else {
            orderMapper.updateOrderStatus(order.id(), next);
        }
    }

    private Order detail(Header order) {
        List<Item> items = orderMapper.findItems(order.id());
        return new Order(order.id(), order.status(), order.createdAt(), order.deliveredAt(), items);
    }
}
