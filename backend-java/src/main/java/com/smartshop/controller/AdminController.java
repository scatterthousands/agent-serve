package com.smartshop.controller;

import com.smartshop.common.ApiResponse;
import com.smartshop.security.RequestAccount;
import com.smartshop.security.RequireActiveAccount;
import com.smartshop.service.CatalogService;
import com.smartshop.service.OrderService;
import com.smartshop.service.ReturnService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 商品、订单和售后政策管理入口。管理员权限由安全规则统一校验。 */
@RestController
@RequestMapping("/api/admin")
@RequireActiveAccount
public class AdminController {
    public record NewProduct(@Valid @NotNull CatalogService.ProductInput product, @Valid @NotNull CatalogService.SkuInput sku) {}

    @Autowired
    private CatalogService catalog;

    @Autowired
    private OrderService orders;

    @Autowired
    private ReturnService returns;

    @Autowired
    private RequestAccount requestAccount;

    @GetMapping("/products")
    public ApiResponse<List<CatalogService.Product>> products(@Valid @ModelAttribute CatalogService.Search search) {
        return ApiResponse.ok(catalog.search(search, true));
    }

    @PostMapping("/products")
    public ApiResponse<CatalogService.Product> createProduct(@Valid @RequestBody NewProduct input) {
        return ApiResponse.ok(catalog.create(input.product(), input.sku()));
    }

    @PutMapping("/products/{id}")
    public ApiResponse<Map<String, String>> updateProduct(@PathVariable String id,
                                                          @Valid @RequestBody CatalogService.ProductInput input) {
        catalog.updateProduct(id, input);
        return ApiResponse.ok(Map.of("id", id));
    }

    //2026/12/3/1：44看到这里
    @PostMapping("/products/{id}/skus")
    public ApiResponse<CatalogService.Product> createSku(@PathVariable String id, @Valid @RequestBody CatalogService.SkuInput input) {
        return ApiResponse.ok(catalog.addSku(id, input));
    }

    @PutMapping("/skus/{code}")
    public ApiResponse<CatalogService.Product> updateSku(@PathVariable String code, @Valid @RequestBody CatalogService.SkuInput input) {
        return ApiResponse.ok(catalog.updateSku(code, input));
    }

    @PutMapping("/orders/{id}")
    public ApiResponse<OrderService.Order> updateOrder(@PathVariable String id, @Valid @RequestBody OrderService.ChangeStatus input) {
        return ApiResponse.ok(orders.changeStatus(requestAccount.user(), id, input));
    }

    //更新配送订单信息
    @PutMapping("/orders/{id}/logistics")
    public ApiResponse<OrderService.Logistics> updateShipment(@PathVariable String id,
                                                               @Valid @RequestBody OrderService.ShipmentInput input) {
        return ApiResponse.ok(orders.writeShipment(requestAccount.user(), id, input));
    }

    //从数据库读取当前政策，返回退货期限 windowDays 和政策说明 description
    @GetMapping("/policy")
    public ApiResponse<ReturnService.Policy> policy() {
        return ApiResponse.ok(returns.policy());
    }

    //接收管理员提交的新政策
    @PutMapping("/policy")
    public ApiResponse<ReturnService.Policy> updatePolicy(@Valid @RequestBody ReturnService.Policy input) {
        return ApiResponse.ok(returns.changePolicy(input));
    }
}
