package com.smartshop.product;

import com.smartshop.common.BusinessException;
import com.smartshop.common.JsonData;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;

@Service
public class Catalog {
    public record Product(String id, String sku, String name, String brand, String category,
                          String description, List<String> features, List<String> scenarios,
                          BigDecimal price, int stock, boolean active, boolean productActive, boolean skuActive) {}

    public record Search(@Size(max=100) String q, @Size(max=60) String sku, @Size(max=60) String category,
                         @Size(max=80) String brand, @Size(max=80) String feature, @Size(max=80) String scenario,
                         @DecimalMin("0") BigDecimal maxPrice, Boolean inStock) {}

    public record ProductInput(@NotBlank @Size(max=120) String name, @NotBlank @Size(max=80) String brand,
                               @NotBlank @Size(max=60) String category, @NotNull @Size(max=1200) String description,
                               @NotNull @Size(max=12) List<@NotBlank @Size(max=60) String> features,
                               @NotNull @Size(max=12) List<@NotBlank @Size(max=60) String> scenarios, boolean active) {}

    public record SkuInput(@NotBlank @Pattern(regexp="[A-Za-z0-9._-]{1,60}") String sku,
                           @NotNull @DecimalMin("0") @Digits(integer=10, fraction=2) BigDecimal price,
                           @NotNull @Min(0) Integer stock, boolean active) {}

    private static final String CATALOG = """
            SELECT p.id,s.code,p.name,p.brand,p.category,p.description,p.features_json,p.scenarios_json,s.price,i.stock,
                   CASE WHEN p.active AND s.active THEN TRUE ELSE FALSE END AS active,
                   p.active AS product_active,s.active AS sku_active
            FROM product p JOIN sku s ON p.id=s.product_id JOIN inventory i ON i.sku_code=s.code
            WHERE 1=1
            """;
    private final JdbcClient db;
    private final JsonData json;

    public Catalog(JdbcClient db, JsonData json) {
        this.db = db;
        this.json = json;
    }

    public List<Product> search(Search search, boolean staff) {
        StringBuilder sql = new StringBuilder(CATALOG);
        Map<String, Object> args = new HashMap<>();
        if (!staff) sql.append(" AND p.active=TRUE AND s.active=TRUE");
        append(sql, args, "category", search.category(), "LOWER(p.category)=:category");
        append(sql, args, "sku", search.sku(), "LOWER(s.code)=:sku");
        append(sql, args, "brand", search.brand(), "LOWER(p.brand)=:brand");
        append(sql, args, "q", search.q(),
                "(LOCATE(:q,LOWER(p.name)) > 0 OR LOCATE(:q,LOWER(s.code)) > 0 OR LOCATE(:q,LOWER(p.brand)) > 0)");
        append(sql, args, "scenario", search.scenario(), "LOCATE(:scenario,LOWER(p.scenarios_json)) > 0");
        if (search.feature() != null && !search.feature().isBlank()) {
            String value = "主动降噪".equals(search.feature().strip()) ? "anc" : search.feature();
            append(sql, args, "feature", json.encode(value.strip()), "LOCATE(:feature,LOWER(p.features_json)) > 0");
        }
        if (search.maxPrice() != null) {
            sql.append(" AND s.price<=:maxPrice");
            args.put("maxPrice", search.maxPrice());
        }
        if (Boolean.TRUE.equals(search.inStock())) sql.append(" AND i.stock>0");
        sql.append(" ORDER BY s.price,s.code LIMIT 100");
        return db.sql(sql.toString()).params(args).query((row, index) ->
                new Product(row.getString("id"), row.getString("code"), row.getString("name"), row.getString("brand"),
                        row.getString("category"), row.getString("description"), json.strings(row.getString("features_json")),
                        json.strings(row.getString("scenarios_json")), row.getBigDecimal("price"), row.getInt("stock"),
                        row.getBoolean("active"), row.getBoolean("product_active"), row.getBoolean("sku_active"))).list();
    }

    @Transactional
    public Product create(ProductInput product, SkuInput sku) {
        String id = UUID.randomUUID().toString();
        db.sql("INSERT INTO product(id,name,brand,category,description,features_json,scenarios_json,active) VALUES(?,?,?,?,?,?,?,?)")
                .params(id, product.name(), product.brand(), product.category(), product.description(),
                        json.encode(product.features()), json.encode(product.scenarios()), product.active()).update();
        return addSku(id, sku);
    }

    public void updateProduct(String id, ProductInput product) {
        int updated = db.sql("""
                UPDATE product SET name=?,brand=?,category=?,description=?,features_json=?,scenarios_json=?,active=? WHERE id=?
                """).params(product.name(), product.brand(), product.category(), product.description(),
                json.encode(product.features()), json.encode(product.scenarios()), product.active(), id).update();
        if (updated == 0) throw BusinessException.missing("商品");
    }

    @Transactional
    public Product addSku(String productId, SkuInput sku) {
        if (db.sql("SELECT id FROM product WHERE id=?").param(productId).query(String.class).optional().isEmpty()) {
            throw BusinessException.missing("商品");
        }
        db.sql("INSERT INTO sku(code,product_id,price,active) VALUES(?,?,?,?)")
                .params(sku.sku(), productId, sku.price(), sku.active()).update();
        db.sql("INSERT INTO inventory(sku_code,stock) VALUES(?,?)").params(sku.sku(), sku.stock()).update();
        return staffSku(sku.sku());
    }

    @Transactional
    public Product updateSku(String code, SkuInput sku) {
        if (!code.equals(sku.sku())) throw BusinessException.invalid("SKU_IMMUTABLE", "SKU 编码不可变更");
        int updated = db.sql("UPDATE sku SET price=?,active=? WHERE code=?")
                .params(sku.price(), sku.active(), code).update();
        if (updated == 0) throw BusinessException.missing("SKU");
        db.sql("UPDATE inventory SET stock=? WHERE sku_code=?").params(sku.stock(), code).update();
        return staffSku(code);
    }

    private Product staffSku(String code) {
        return search(new Search(null, code, null, null, null, null, null, false), true)
                .stream().findFirst().orElseThrow(() -> BusinessException.missing("SKU"));
    }

    private void append(StringBuilder sql, Map<String, Object> args, String key, String value, String condition) {
        if (value != null && !value.isBlank()) {
            sql.append(" AND ").append(condition);
            args.put(key, value.strip().toLowerCase(Locale.ROOT));
        }
    }
}
