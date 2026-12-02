package com.smartshop.service.impl;

import com.smartshop.common.BusinessException;
import com.smartshop.common.JsonData;
import com.smartshop.mapper.CatalogMapper;
import com.smartshop.mapper.CatalogMapper.ProductData;
import com.smartshop.mapper.CatalogMapper.ProductRow;
import com.smartshop.mapper.CatalogMapper.SearchCriteria;
import com.smartshop.service.CatalogService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class CatalogServiceImpl implements CatalogService {
    @Autowired
    private CatalogMapper catalogMapper;

    @Autowired
    private JsonData json;

    @Override
    public List<Product> search(Search search, boolean staff) {
        SearchCriteria criteria = new SearchCriteria(
                normalize(search.q()), normalize(search.sku()), normalize(search.category()),
                normalize(search.brand()), featureToken(search.feature()), normalize(search.scenario()),
                search.maxPrice(), Boolean.TRUE.equals(search.inStock()), staff);
        return catalogMapper.search(criteria).stream().map(this::toProduct).toList();
    }

    /** 商品及首个 SKU、库存一起提交，任意一步失败都会回滚。 */
    @Override
    @Transactional
    public Product create(ProductInput product, SkuInput sku) {
        //插入到product、sku、inventory三个表中，并返回根据sku查询search的结果
        String productId = UUID.randomUUID().toString();
        catalogMapper.insertProduct(toProductData(productId, product));
        return insertSku(productId, sku);
    }

    @Override
    public void updateProduct(String id, ProductInput product) {
        if (catalogMapper.updateProduct(toProductData(id, product)) == 0) {
            throw BusinessException.missing("商品");
        }
    }

    @Override
    @Transactional
    public Product addSku(String productId, SkuInput sku) {
        if (catalogMapper.findProductId(productId) == null) {
            throw BusinessException.missing("商品");
        }
        return insertSku(productId, sku);
    }

    @Override
    @Transactional
    public Product updateSku(String code, SkuInput sku) {
        if (!code.equals(sku.sku())) {
            throw BusinessException.invalid("SKU_IMMUTABLE", "SKU 编码不可变更");
        }
        if (catalogMapper.updateSku(code, sku.price(), sku.active()) == 0) {
            throw BusinessException.missing("SKU");
        }
        catalogMapper.updateInventory(code, sku.stock());
        return staffSku(code);
    }

    private Product insertSku(String productId, SkuInput sku) {
        catalogMapper.insertSku(sku.sku(), productId, sku.price(), sku.active());
        catalogMapper.insertInventory(sku.sku(), sku.stock());
        return staffSku(sku.sku());
    }

    private Product staffSku(String code) {
        return search(new Search(null, code, null, null, null, null, null, false), true)
                .stream()
                .findFirst()
                .orElseThrow(() -> BusinessException.missing("SKU"));
    }

    private ProductData toProductData(String id, ProductInput input) {
        return new ProductData(id, input.name(), input.brand(), input.category(), input.description(),
                json.encode(input.features()), json.encode(input.scenarios()), input.active());
    }

    private Product toProduct(ProductRow row) {
        return new Product(row.id(), row.sku(), row.name(), row.brand(), row.category(), row.description(),
                json.strings(row.featuresJson()), json.strings(row.scenariosJson()), row.price(), row.stock(),
                row.active(), row.productActive(), row.skuActive());
    }

    /** 搜索特性时保留 JSON 字符串的引号，避免短关键字误匹配其他标签。 */
    private String featureToken(String feature) {
        String normalized = normalize(feature);
        if (normalized == null) {
            return null;
        }
        String value = "主动降噪".equals(normalized) ? "anc" : feature.strip();
        return normalize(json.encode(value));
    }

    private String normalize(String value) {
        return value == null || value.isBlank() ? null : value.strip().toLowerCase(Locale.ROOT);
    }
}
