package com.smartshop.business;

import com.smartshop.aftersale.Returns;
import com.smartshop.auth.AuthService;
import com.smartshop.common.ApiResponse;
import com.smartshop.order.Orders;
import com.smartshop.product.Catalog;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin")
public class AdminController {
    public record NewProduct(@Valid @NotNull Catalog.ProductInput product, @Valid @NotNull Catalog.SkuInput sku) {}
    private final Catalog catalog;
    private final Orders orders;
    private final Returns returns;
    private final AuthService auth;

    public AdminController(Catalog catalog, Orders orders, Returns returns, AuthService auth) {
        this.catalog = catalog;
        this.orders = orders;
        this.returns = returns;
        this.auth = auth;
    }

    @GetMapping("/products")
    ApiResponse<List<Catalog.Product>> products(@AuthenticationPrincipal Jwt jwt, @Valid @ModelAttribute Catalog.Search search) {
        auth.current(jwt);
        return ApiResponse.ok(catalog.search(search, true));
    }

    @PostMapping("/products")
    ApiResponse<Catalog.Product> createProduct(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody NewProduct input) {
        auth.current(jwt);
        return ApiResponse.ok(catalog.create(input.product(), input.sku()));
    }

    @PutMapping("/products/{id}")
    ApiResponse<Map<String, String>> updateProduct(@AuthenticationPrincipal Jwt jwt, @PathVariable String id,
                                                   @Valid @RequestBody Catalog.ProductInput input) {
        auth.current(jwt);
        catalog.updateProduct(id, input);
        return ApiResponse.ok(Map.of("id", id));
    }

    @PostMapping("/products/{id}/skus")
    ApiResponse<Catalog.Product> createSku(@AuthenticationPrincipal Jwt jwt, @PathVariable String id,
                                           @Valid @RequestBody Catalog.SkuInput input) {
        auth.current(jwt);
        return ApiResponse.ok(catalog.addSku(id, input));
    }

    @PutMapping("/skus/{code}")
    ApiResponse<Catalog.Product> updateSku(@AuthenticationPrincipal Jwt jwt, @PathVariable String code,
                                           @Valid @RequestBody Catalog.SkuInput input) {
        auth.current(jwt);
        return ApiResponse.ok(catalog.updateSku(code, input));
    }

    @PutMapping("/orders/{id}")
    ApiResponse<Orders.Order> updateOrder(@AuthenticationPrincipal Jwt jwt, @PathVariable String id,
                                          @Valid @RequestBody Orders.ChangeStatus input) {
        return ApiResponse.ok(orders.changeStatus(auth.current(jwt), id, input));
    }

    @PutMapping("/orders/{id}/logistics")
    ApiResponse<Orders.Logistics> updateShipment(@AuthenticationPrincipal Jwt jwt, @PathVariable String id,
                                                  @Valid @RequestBody Orders.ShipmentInput input) {
        return ApiResponse.ok(orders.writeShipment(auth.current(jwt), id, input));
    }

    @GetMapping("/policy")
    ApiResponse<Returns.Policy> policy(@AuthenticationPrincipal Jwt jwt) {
        auth.current(jwt);
        return ApiResponse.ok(returns.policy());
    }

    @PutMapping("/policy")
    ApiResponse<Returns.Policy> updatePolicy(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Returns.Policy input) {
        auth.current(jwt);
        return ApiResponse.ok(returns.changePolicy(input));
    }
}
