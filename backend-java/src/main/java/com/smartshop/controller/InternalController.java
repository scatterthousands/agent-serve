package com.smartshop.controller;

import com.smartshop.common.ApiResponse;
import com.smartshop.common.InternalTrust;
import com.smartshop.security.RequestAccount;
import com.smartshop.security.RequireActiveAccount;
import com.smartshop.service.CatalogService;
import com.smartshop.service.OrderService;
import com.smartshop.service.ReturnService;
import com.smartshop.service.TicketService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Agent 专用业务入口。服务凭证和用户身份校验通过后才允许执行业务。 */
@RestController
@RequestMapping("/internal")
@RequireActiveAccount(internal = true)
public class InternalController {
    @Autowired
    private CatalogService catalog;

    @Autowired
    private OrderService orders;

    @Autowired
    private ReturnService returns;

    @Autowired
    private TicketService tickets;

    @Autowired
    private RequestAccount account;

    @Autowired
    private InternalTrust trust;

    @GetMapping("/products")
    public ApiResponse<List<CatalogService.Product>> products(@Valid @ModelAttribute CatalogService.Search search) {
        return ApiResponse.ok(catalog.search(search, false));
    }

    @GetMapping("/orders")
    public ApiResponse<List<OrderService.Order>> orders() {
        return ApiResponse.ok(orders.list(account.user()));
    }

    @GetMapping("/orders/{id}")
    public ApiResponse<OrderService.Order> order(@PathVariable String id) {
        return ApiResponse.ok(orders.get(account.user(), id));
    }

    @GetMapping("/orders/{id}/logistics")
    public ApiResponse<OrderService.Logistics> logistics(@PathVariable String id) {
        return ApiResponse.ok(orders.logistics(account.user(), id));
    }

    @GetMapping("/policy")
    public ApiResponse<ReturnService.Policy> policy() {
        return ApiResponse.ok(returns.policy());
    }

    @PostMapping("/returns/eligibility")
    public ApiResponse<ReturnService.Eligibility> eligibility(@Valid @RequestBody ReturnService.Draft draft) {
        return ApiResponse.ok(returns.eligibility(account.user(), draft));
    }

    @PostMapping("/returns")
    public ApiResponse<ReturnService.View> submit(
            @Valid @RequestBody ReturnService.Draft draft,
            @RequestHeader("Idempotency-Key") String key,
            @RequestHeader(value = "X-Approval-Expires", required = false) String expires,
            @RequestHeader(value = "X-Approval-Proof", required = false) String proof) {
        var user = account.user();
        trust.requireReturnApproval(user.id(), draft.orderId(), draft.orderItemId(), draft.reason(), key, expires, proof);
        return ApiResponse.ok(returns.create(user, draft, key));
    }

    @PostMapping("/tickets")
    public ApiResponse<TicketService.View> ticket(@Valid @RequestBody TicketService.Intake input,
                                                  @RequestHeader("Idempotency-Key") String key) {
        return ApiResponse.ok(tickets.create(account.user(), input, key));
    }
}
