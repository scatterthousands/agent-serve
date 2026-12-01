package com.smartshop.business;

import com.smartshop.aftersale.Returns;
import com.smartshop.auth.AuthService;
import com.smartshop.common.ApiResponse;
import com.smartshop.common.InternalTrust;
import com.smartshop.order.Orders;
import com.smartshop.product.Catalog;
import com.smartshop.ticket.Tickets;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/internal")
public class InternalController {
    private static final String SECRET = "X-Internal-Secret";
    private final Catalog catalog;
    private final Orders orders;
    private final Returns returns;
    private final Tickets tickets;
    private final AuthService auth;
    private final InternalTrust trust;

    public InternalController(Catalog catalog, Orders orders, Returns returns, Tickets tickets, AuthService auth, InternalTrust trust) {
        this.catalog = catalog;
        this.orders = orders;
        this.returns = returns;
        this.tickets = tickets;
        this.auth = auth;
        this.trust = trust;
    }

    @GetMapping("/products")
    ApiResponse<List<Catalog.Product>> products(@RequestHeader(value=SECRET, required=false) String secret,
                                                @AuthenticationPrincipal Jwt jwt, @Valid @ModelAttribute Catalog.Search search) {
        caller(secret, jwt);
        return ApiResponse.ok(catalog.search(search, false));
    }

    @GetMapping("/orders")
    ApiResponse<List<Orders.Order>> orders(@RequestHeader(value=SECRET, required=false) String secret,
                                         @AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(orders.list(caller(secret, jwt)));
    }

    @GetMapping("/orders/{id}")
    ApiResponse<Orders.Order> order(@RequestHeader(value=SECRET, required=false) String secret,
                                    @AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        return ApiResponse.ok(orders.get(caller(secret, jwt), id));
    }

    @GetMapping("/orders/{id}/logistics")
    ApiResponse<Orders.Logistics> logistics(@RequestHeader(value=SECRET, required=false) String secret,
                                            @AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        return ApiResponse.ok(orders.logistics(caller(secret, jwt), id));
    }

    @GetMapping("/policy")
    ApiResponse<Returns.Policy> policy(@RequestHeader(value=SECRET, required=false) String secret,
                                       @AuthenticationPrincipal Jwt jwt) {
        caller(secret, jwt);
        return ApiResponse.ok(returns.policy());
    }

    @PostMapping("/returns/eligibility")
    ApiResponse<Returns.Eligibility> eligibility(@RequestHeader(value=SECRET, required=false) String secret,
                                                 @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Returns.Draft draft) {
        return ApiResponse.ok(returns.eligibility(caller(secret, jwt), draft));
    }

    @PostMapping("/returns")
    ApiResponse<Returns.View> submit(@RequestHeader(value=SECRET, required=false) String secret,
                                      @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Returns.Draft draft,
                                      @RequestHeader("Idempotency-Key") String key,
                                      @RequestHeader(value="X-Approval-Expires", required=false) String expires,
                                      @RequestHeader(value="X-Approval-Proof", required=false) String proof) {
        var user = caller(secret, jwt);
        trust.requireReturnApproval(user.id(), draft.orderId(), draft.orderItemId(), draft.reason(), key, expires, proof);
        return ApiResponse.ok(returns.create(user, draft, key));
    }

    @PostMapping("/tickets")
    ApiResponse<Tickets.View> ticket(@RequestHeader(value=SECRET, required=false) String secret,
                                      @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Tickets.Intake input,
                                      @RequestHeader("Idempotency-Key") String key) {
        return ApiResponse.ok(tickets.create(caller(secret, jwt), input, key));
    }

    private AuthService.User caller(String secret, Jwt jwt) {
        trust.require(secret);
        return auth.current(jwt);
    }
}
