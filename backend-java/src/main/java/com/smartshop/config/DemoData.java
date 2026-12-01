package com.smartshop.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.smartshop.common.JsonData;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Component
@Order(0)
@ConditionalOnProperty(name="smartshop.demo-enabled", havingValue="true")
public class DemoData implements ApplicationRunner {
    private final JdbcClient db;
    private final PasswordEncoder passwords;
    private final String password;
    private final JsonData json;
    private final Clock clock;

    public DemoData(JdbcClient db, PasswordEncoder passwords, @Value("${smartshop.demo-password}") String password,
                    JsonData json, Clock clock) {
        this.db = db;
        this.passwords = passwords;
        this.password = password;
        this.json = json;
        this.clock = clock;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws Exception {
        if (password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("SMARTSHOP_DEMO_PASSWORD requires at least 12 characters and at most 72 bytes");
        }
        if (db.sql("SELECT id FROM shop_user WHERE email='customer@smartshop.test'").query(Long.class).optional().isPresent()) return;
        String hash = passwords.encode(password);
        user(1, "customer", "顾客小陈", "CUSTOMER", hash);
        user(2, "other", "顾客小周", "CUSTOMER", hash);
        user(3, "support", "客服小林", "SUPPORT", hash);
        user(4, "admin", "商城管理员", "ADMIN", hash);
        new ClassPathResource("demo/catalog.psv").getContentAsString(StandardCharsets.UTF_8).lines()
                .filter(line -> !line.startsWith("#") && !line.isBlank()).forEach(this::catalog);
        Instant now = clock.instant();
        order("1001", 1, "EAR-001", "DELIVERED", "DELIVERED", now.minus(5, ChronoUnit.DAYS), now.minus(2, ChronoUnit.DAYS));
        order("1002", 1, "KEY-001", "SHIPPED", "DELAYED", now.minus(4, ChronoUnit.DAYS), null);
        order("1003", 1, "MOU-001", "SHIPPED", "EXCEPTION", now.minus(7, ChronoUnit.DAYS), null);
        order("1004", 1, "PWR-001", "DELIVERED", "DELIVERED", now.minus(27, ChronoUnit.DAYS), now.minus(24, ChronoUnit.DAYS));
        order("1005", 1, "KEY-004", "PAID", null, now.minus(1, ChronoUnit.DAYS), null);
        order("2001", 2, "EAR-002", "DELIVERED", "DELIVERED", now.minus(8, ChronoUnit.DAYS), now.minus(3, ChronoUnit.DAYS));
    }

    private void user(long id, String alias, String name, String role, String hash) {
        db.sql("INSERT INTO shop_user(id,email,display_name,role,password_hash) VALUES(?,?,?,?,?)")
                .params(id, alias + "@smartshop.test", name, role, hash).update();
    }

    private void catalog(String line) {
        String[] f = line.split("\\|", -1);
        String sku = f[0];
        String productId = "SPU-" + sku;
        db.sql("INSERT INTO product(id,name,brand,category,description,features_json,scenarios_json,active) VALUES(?,?,?,?,?,?,?,?)")
                .params(productId, f[1], f[2], f[3], f[9], json.encode(List.of(f[7].split(","))),
                        json.encode(List.of(f[8].split(","))), Boolean.parseBoolean(f[6])).update();
        db.sql("INSERT INTO sku(code,product_id,price) VALUES(?,?,?)").params(sku, productId, new BigDecimal(f[4])).update();
        db.sql("INSERT INTO inventory(sku_code,stock) VALUES(?,?)").params(sku, Integer.parseInt(f[5])).update();
    }

    private void order(String number, long customer, String sku, String status, String shipment, Instant created, Instant delivered) {
        String id = "ORD-" + number;
        db.sql("INSERT INTO shop_order(id,customer_id,status,created_at,delivered_at) VALUES(:id,:user,:status,:created,:delivered)")
                .param("id", id).param("user", customer).param("status", status).param("created", Timestamp.from(created))
                .param("delivered", delivered == null ? null : Timestamp.from(delivered), Types.TIMESTAMP).update();
        db.sql("""
                INSERT INTO order_item(id,order_id,sku_code,item_name,price,quantity)
                SELECT ?,?,s.code,p.name,s.price,1 FROM sku s JOIN product p ON p.id=s.product_id WHERE s.code=?
                """).params("ITEM-" + number + "-1", id, sku).update();
        if (shipment == null) return;
        db.sql("INSERT INTO shipment(order_id,tracking_number,carrier,status) VALUES(?,?,?,?)")
                .params(id, "DEMO-" + number, "SmartShop 模拟物流", shipment).update();
        event(id, created.plus(2, ChronoUnit.HOURS), "包裹已出库，物流已揽收");
        event(id, delivered != null ? delivered : created.plus(1, ChronoUnit.DAYS), switch (shipment) {
            case "DELIVERED" -> "顾客已签收";
            case "DELAYED" -> "转运延迟，正在重新安排配送";
            default -> "配送地址异常，请联系人工客服核对";
        });
    }

    private void event(String id, Instant when, String description) {
        db.sql("INSERT INTO shipment_event(order_id,happened_at,description) VALUES(?,?,?)")
                .params(id, Timestamp.from(when), description).update();
    }
}
