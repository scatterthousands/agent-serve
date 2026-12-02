package com.smartshop.mapper;

import com.smartshop.service.OrderService.Header;
import com.smartshop.service.OrderService.Item;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

/** 订单、商品明细、物流单及物流事件的持久化操作。 */
@Mapper
public interface OrderMapper {
    record ShipmentRow(String trackingNumber, String carrier, String status) {}

    record ShipmentEventRow(Instant happenedAt, String description) {}

    /** customerId 为空时查询管理端可见订单。 */
    List<Header> findHeaders(@Param("customerId") Long customerId);

    @Select("SELECT id, customer_id, status, created_at, delivered_at FROM shop_order WHERE id = #{id}")
    Header findHeader(@Param("id") String id);

    @Select("""
            SELECT id, customer_id, status, created_at, delivered_at
            FROM shop_order WHERE id = #{id} FOR UPDATE
            """)
    Header lockHeader(@Param("id") String id);

    @Select("""
            SELECT id, sku_code AS sku, item_name AS name, quantity, price
            FROM order_item WHERE order_id = #{orderId} ORDER BY id
            """)
    List<Item> findItems(@Param("orderId") String orderId);

    @Select("""
            SELECT id, sku_code AS sku, item_name AS name, quantity, price
            FROM order_item WHERE order_id = #{orderId} AND id = #{itemId}
            """)
    Item findItem(@Param("orderId") String orderId, @Param("itemId") String itemId);

    @Select("SELECT tracking_number, carrier, status FROM shipment WHERE order_id = #{orderId}")
    ShipmentRow findShipment(@Param("orderId") String orderId);

    @Select("SELECT COUNT(*) > 0 FROM shipment WHERE order_id = #{orderId}")
    boolean hasShipment(@Param("orderId") String orderId);

    @Select("""
            SELECT happened_at, description FROM shipment_event
            WHERE order_id = #{orderId} ORDER BY happened_at, id
            """)
    List<ShipmentEventRow> findShipmentEvents(@Param("orderId") String orderId);

    @Update("UPDATE shop_order SET status = #{status} WHERE id = #{id}")
    int updateOrderStatus(@Param("id") String id, @Param("status") String status);

    @Update("UPDATE shop_order SET status = 'DELIVERED', delivered_at = #{at} WHERE id = #{id}")
    int markOrderDelivered(@Param("id") String id, @Param("at") Instant at);

    @Update("UPDATE shipment SET status = 'DELIVERED' WHERE order_id = #{orderId}")
    int markShipmentDelivered(@Param("orderId") String orderId);

    @Insert("""
            INSERT INTO shipment(order_id, tracking_number, carrier, status)
            VALUES(#{orderId}, #{trackingNumber}, #{carrier}, #{status})
            """)
    int insertShipment(@Param("orderId") String orderId, @Param("trackingNumber") String trackingNumber,
                       @Param("carrier") String carrier, @Param("status") String status);

    @Update("""
            UPDATE shipment SET tracking_number = #{trackingNumber}, carrier = #{carrier}, status = #{status}
            WHERE order_id = #{orderId}
            """)
    int updateShipment(@Param("orderId") String orderId, @Param("trackingNumber") String trackingNumber,
                       @Param("carrier") String carrier, @Param("status") String status);

    @Insert("""
            INSERT INTO shipment_event(order_id, happened_at, description)
            VALUES(#{orderId}, #{happenedAt}, #{description})
            """)
    int insertShipmentEvent(@Param("orderId") String orderId, @Param("happenedAt") Instant happenedAt,
                            @Param("description") String description);
}
