package com.smartshop.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.util.List;

/** 商品、SKU 和库存表的持久化操作。 */
@Mapper
public interface CatalogMapper {
    record SearchCriteria(String q, String sku, String category, String brand, String feature,
                          String scenario, BigDecimal maxPrice, boolean inStock, boolean includeInactive) {}

    record ProductData(String id, String name, String brand, String category, String description,
                       String featuresJson, String scenariosJson, boolean active) {}

    /** 联表结果包含组合上架状态和商品、SKU 各自的上架状态。 */
    record ProductRow(String id, String sku, String name, String brand, String category,
                      String description, String featuresJson, String scenariosJson, BigDecimal price,
                      int stock, boolean active, boolean productActive, boolean skuActive) {}

    List<ProductRow> search(SearchCriteria criteria);

    @Select("SELECT id FROM product WHERE id = #{id}")
    String findProductId(@Param("id") String id);

    @Insert("""
            INSERT INTO product(id, name, brand, category, description, features_json, scenarios_json, active)
            VALUES(#{id}, #{name}, #{brand}, #{category}, #{description}, #{featuresJson}, #{scenariosJson}, #{active})
            """)
    int insertProduct(ProductData product);

    @Update("""
            UPDATE product
            SET name = #{name}, brand = #{brand}, category = #{category}, description = #{description},
                features_json = #{featuresJson}, scenarios_json = #{scenariosJson}, active = #{active}
            WHERE id = #{id}
            """)
    int updateProduct(ProductData product);

    @Insert("""
            INSERT INTO sku(code, product_id, price, active)
            VALUES(#{code}, #{productId}, #{price}, #{active})
            """)
    int insertSku(@Param("code") String code, @Param("productId") String productId,
                  @Param("price") BigDecimal price, @Param("active") boolean active);

    @Update("UPDATE sku SET price = #{price}, active = #{active} WHERE code = #{code}")
    int updateSku(@Param("code") String code, @Param("price") BigDecimal price, @Param("active") boolean active);

    @Insert("INSERT INTO inventory(sku_code, stock) VALUES(#{code}, #{stock})")
    int insertInventory(@Param("code") String code, @Param("stock") int stock);

    @Update("UPDATE inventory SET stock = #{stock} WHERE sku_code = #{code}")
    int updateInventory(@Param("code") String code, @Param("stock") int stock);
}
