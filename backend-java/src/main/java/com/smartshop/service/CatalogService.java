package com.smartshop.service;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

/** 商品目录及 SKU 库存管理。 */
public interface CatalogService {
    record Product(String id, String sku, String name, String brand, String category,
                   String description, List<String> features, List<String> scenarios,
                   BigDecimal price, int stock, boolean active, boolean productActive, boolean skuActive) {}

    record Search(@Size(max = 100) String q, @Size(max = 60) String sku, @Size(max = 60) String category,
                  @Size(max = 80) String brand, @Size(max = 80) String feature, @Size(max = 80) String scenario,
                  @DecimalMin("0") BigDecimal maxPrice, Boolean inStock) {}

    record ProductInput(@NotBlank @Size(max = 120) String name, @NotBlank @Size(max = 80) String brand,
                        @NotBlank @Size(max = 60) String category, @NotNull @Size(max = 1200) String description,
                        @NotNull @Size(max = 12) List<@NotBlank @Size(max = 60) String> features,
                        @NotNull @Size(max = 12) List<@NotBlank @Size(max = 60) String> scenarios,
                        boolean active) {}

    record SkuInput(@NotBlank @Pattern(regexp = "[A-Za-z0-9._-]{1,60}") String sku,
                    @NotNull @DecimalMin("0") @Digits(integer = 10, fraction = 2) BigDecimal price,
                    @NotNull @Min(0) Integer stock, boolean active) {}

    List<Product> search(Search search, boolean staff);

    Product create(ProductInput product, SkuInput sku);

    void updateProduct(String id, ProductInput product);

    Product addSku(String productId, SkuInput sku);

    Product updateSku(String code, SkuInput sku);
}
