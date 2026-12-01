package com.smartshop.business;

import com.smartshop.aftersale.Returns;
import com.smartshop.auth.AuthService;
import com.smartshop.common.ApiResponse;
import com.smartshop.common.BusinessException;
import com.smartshop.order.Orders;
import com.smartshop.product.Catalog;
import com.smartshop.ticket.Tickets;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api")
public class BusinessController {
    private final Catalog catalog;
    private final Orders orders;
    private final Returns returns;
    private final Tickets tickets;
    private final AuthService auth;

    public BusinessController(Catalog catalog, Orders orders, Returns returns, Tickets tickets, AuthService auth) {
        this.catalog = catalog;
        this.orders = orders;
        this.returns = returns;
        this.tickets = tickets;
        this.auth = auth;
    }

    @GetMapping("/products")
    ApiResponse<List<Catalog.Product>> products(@Valid @ModelAttribute Catalog.Search search) {
        return ApiResponse.ok(catalog.search(search, false));
    }

    @GetMapping("/orders")
    ApiResponse<List<Orders.Order>> orders(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(orders.list(auth.current(jwt)));
    }

    @GetMapping("/orders/{id}")
    ApiResponse<Orders.Order> order(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        return ApiResponse.ok(orders.get(auth.current(jwt), id));
    }

    @GetMapping("/orders/{id}/logistics")
    ApiResponse<Orders.Logistics> logistics(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        return ApiResponse.ok(orders.logistics(auth.current(jwt), id));
    }

    @GetMapping("/policy")
    ApiResponse<Returns.Policy> policy() { return ApiResponse.ok(returns.policy()); }

    @GetMapping("/returns")
    ApiResponse<List<Returns.View>> returns(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(returns.list(auth.current(jwt)));
    }

    @GetMapping("/returns/{id}")
    ApiResponse<Returns.View> returns(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        return ApiResponse.ok(returns.get(auth.current(jwt), id));
    }

    @PostMapping("/returns/eligibility")
    ApiResponse<Returns.Eligibility> eligibility(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Returns.Draft draft) {
        return ApiResponse.ok(returns.eligibility(auth.current(jwt), draft));
    }

    @PostMapping("/returns")
    ApiResponse<Returns.View> createReturn(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Returns.Manual request,
                                          @RequestHeader("Idempotency-Key") String key) {
        if (!request.confirmed()) throw BusinessException.denied("APPROVAL_REQUIRED", "请先确认退货申请内容");
        return ApiResponse.ok(returns.create(auth.current(jwt), request.draft(), key));
    }

    @PatchMapping("/returns/{id}")
    ApiResponse<Returns.View> updateReturn(@AuthenticationPrincipal Jwt jwt, @PathVariable String id,
                                          @Valid @RequestBody Returns.Change change) {
        return ApiResponse.ok(returns.transition(auth.current(jwt), id, change));
    }

    @GetMapping("/tickets")
    ApiResponse<List<Tickets.View>> tickets(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.ok(tickets.list(auth.current(jwt)));
    }

    @GetMapping("/tickets/{id}")
    ApiResponse<Tickets.View> ticket(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        return ApiResponse.ok(tickets.get(auth.current(jwt), id));
    }

    @PostMapping("/tickets")
    ApiResponse<Tickets.View> createTicket(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Tickets.Manual ticket,
                                           @RequestHeader("Idempotency-Key") String key) {
        return ApiResponse.ok(tickets.create(auth.current(jwt), ticket.intake(), key));
    }

    @PatchMapping("/tickets/{id}")
    ApiResponse<Tickets.View> editTicket(@AuthenticationPrincipal Jwt jwt, @PathVariable String id,
                                         @Valid @RequestBody Tickets.Edit edit) {
        return ApiResponse.ok(tickets.edit(auth.current(jwt), id, edit));
    }

    @PostMapping("/tickets/{id}/messages")
    ApiResponse<Tickets.View> replyTicket(@AuthenticationPrincipal Jwt jwt, @PathVariable String id,
                                          @Valid @RequestBody Tickets.Reply reply) {
        return ApiResponse.ok(tickets.reply(auth.current(jwt), id, reply));
    }
}
