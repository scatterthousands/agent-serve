package com.smartshop.config;

import com.smartshop.common.JsonData;
import com.smartshop.mapper.AuthMapper;
import com.smartshop.mapper.CatalogMapper;
import com.smartshop.mapper.CatalogMapper.ProductData;
import com.smartshop.mapper.DemoDataMapper;
import com.smartshop.mapper.OrderMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

import static java.time.temporal.ChronoUnit.DAYS;
import static java.time.temporal.ChronoUnit.HOURS;

/** 开启演示模式时，按外键依赖顺序初始化账号、目录和订单。 */
@Component
@Order(0)
@ConditionalOnProperty(name = "smartshop.demo-enabled", havingValue = "true")
public class DemoData implements ApplicationRunner {
    @Autowired
    private AuthMapper authMapper;

    @Autowired
    private CatalogMapper catalogMapper;

    @Autowired
    private DemoDataMapper demoDataMapper;

    @Autowired
    private OrderMapper orderMapper;

    @Autowired
    private PasswordEncoder passwords;

    @Value("${smartshop.demo-password}")
    private String password;

    @Autowired
    private JsonData json;

    @Autowired
    private Clock clock;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void run(ApplicationArguments args) throws Exception {
        if (password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("SMARTSHOP_DEMO_PASSWORD requires at least 12 characters and at most 72 bytes");
        }
        // 演示账号和关联数据在同一事务落库，已有账号时跳过初始化以保留历史数据。
        if (authMapper.findByEmail("customer@smartshop.test").isPresent()) {
            return;
        }
        String hash = passwords.encode(password);
        user(1, "customer", "顾客小陈", "CUSTOMER", hash);
        user(2, "other", "顾客小周", "CUSTOMER", hash);
        user(3, "support", "客服小林", "SUPPORT", hash);
        user(4, "admin", "商城管理员", "ADMIN", hash);
        new ClassPathResource("demo/catalog.psv")
                .getContentAsString(StandardCharsets.UTF_8)
                .lines()
                .filter(line -> !line.startsWith("#") && !line.isBlank())
                .forEach(this::catalog);

        // 以当前时间生成签收和物流事件，确保演示订单覆盖期限内及期限外的场景。
        Instant now = clock.instant();
        order("1001", 1, "EAR-001", "DELIVERED", "DELIVERED", now.minus(5, DAYS), now.minus(2, DAYS));
        order("1002", 1, "KEY-001", "SHIPPED", "DELAYED", now.minus(4, DAYS), null);
        order("1003", 1, "MOU-001", "SHIPPED", "EXCEPTION", now.minus(7, DAYS), null);
        order("1004", 1, "PWR-001", "DELIVERED", "DELIVERED", now.minus(27, DAYS), now.minus(24, DAYS));
        order("1005", 1, "KEY-004", "PAID", null, now.minus(1, DAYS), null);
        order("2001", 2, "EAR-002", "DELIVERED", "DELIVERED", now.minus(8, DAYS), now.minus(3, DAYS));
    }

    private void user(long id, String alias, String name, String role, String hash) {
        authMapper.insertSeedUser(id, alias + "@smartshop.test", name, role, hash);
    }

    private void catalog(String line) {
        // 列顺序见 catalog.psv 首行，features 与 scenarios 在数据库中保存为 JSON 数组。
        String[] fields = line.split("\\|", -1);
        String sku = fields[0];
        String productId = "SPU-" + sku;
        String features = json.encode(List.of(fields[7].split(",")));
        String scenarios = json.encode(List.of(fields[8].split(",")));
        catalogMapper.insertProduct(new ProductData(productId, fields[1], fields[2], fields[3], fields[9],
                features, scenarios, Boolean.parseBoolean(fields[6])));
        catalogMapper.insertSku(sku, productId, new BigDecimal(fields[4]), true);
        catalogMapper.insertInventory(sku, Integer.parseInt(fields[5]));
    }

    private void order(String number, long customer, String sku, String status, String shipment,
                       Instant created, Instant delivered) {
        String id = "ORD-" + number;
        demoDataMapper.insertOrder(id, customer, status, created, delivered);
        demoDataMapper.insertOrderItemSnapshot("ITEM-" + number + "-1", id, sku);
        if (shipment == null) {
            return;
        }

        orderMapper.insertShipment(id, "DEMO-" + number, "SmartShop 模拟物流", shipment);
        orderMapper.insertShipmentEvent(id, created.plus(2, HOURS), "包裹已出库，物流已揽收");
        Instant lastEventAt = delivered == null ? created.plus(1, DAYS) : delivered;
        String lastEvent = switch (shipment) {
            case "DELIVERED" -> "顾客已签收";
            case "DELAYED" -> "转运延迟，正在重新安排配送";
            default -> "配送地址异常，请联系人工客服核对";
        };
        orderMapper.insertShipmentEvent(id, lastEventAt, lastEvent);
    }
}
