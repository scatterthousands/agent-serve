package com.smartshop.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.Instant;

/** 演示订单所需的初始化写入。 */
@Mapper
public interface DemoDataMapper {
    @Insert("""
            INSERT INTO shop_order(id, customer_id, status, created_at, delivered_at)
            VALUES (#{id}, #{customerId}, #{status}, #{createdAt}, #{deliveredAt,jdbcType=TIMESTAMP})
            """)
    int insertOrder(@Param("id") String id, @Param("customerId") long customerId,
                    @Param("status") String status, @Param("createdAt") Instant createdAt,
                    @Param("deliveredAt") Instant deliveredAt);

    int insertOrderItemSnapshot(@Param("itemId") String itemId, @Param("orderId") String orderId,
                                @Param("sku") String sku);
}
