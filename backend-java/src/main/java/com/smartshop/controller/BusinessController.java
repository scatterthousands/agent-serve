package com.smartshop.controller;

import com.smartshop.common.ApiResponse;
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
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 商城公开与登录后业务入口。参数校验完成后交由对应 Service 处理。 */
@RestController
@RequestMapping("/api")
public class BusinessController {
    @Autowired
    private CatalogService catalog;

    @Autowired
    private OrderService orders;

    @Autowired
    private ReturnService returns;

    @Autowired
    private TicketService tickets;

    @Autowired
    private RequestAccount requestAccount;

    @GetMapping("/products")
    ApiResponse<List<CatalogService.Product>> products(@Valid @ModelAttribute CatalogService.Search search) {
        return ApiResponse.ok(catalog.search(search, false));
    }

    @GetMapping("/orders")
    @RequireActiveAccount
    public ApiResponse<List<OrderService.Order>> orders() {
        return ApiResponse.ok(orders.list(requestAccount.user()));
    }

    @GetMapping("/orders/{id}")
    @RequireActiveAccount
    public ApiResponse<OrderService.Order> order(@PathVariable String id) {
        return ApiResponse.ok(orders.get(requestAccount.user(), id));
    }

    @GetMapping("/orders/{id}/logistics")
    @RequireActiveAccount
    public ApiResponse<OrderService.Logistics> logistics(@PathVariable String id) {
        return ApiResponse.ok(orders.logistics(requestAccount.user(), id));
    }

    @GetMapping("/policy")
    ApiResponse<ReturnService.Policy> policy() {
        return ApiResponse.ok(returns.policy());
    }

    @GetMapping("/returns")
    @RequireActiveAccount
    public ApiResponse<List<ReturnService.View>> returns() {
        return ApiResponse.ok(returns.list(requestAccount.user()));
    }

    @GetMapping("/returns/{id}")
    @RequireActiveAccount
    public ApiResponse<ReturnService.View> returns(@PathVariable String id) {
        return ApiResponse.ok(returns.get(requestAccount.user(), id));
    }

    @PostMapping("/returns/eligibility")
    @RequireActiveAccount
    public ApiResponse<ReturnService.Eligibility> eligibility(@Valid @RequestBody ReturnService.Draft draft) {
        return ApiResponse.ok(returns.eligibility(requestAccount.user(), draft));
    }

    @PostMapping("/returns")
    @RequireActiveAccount
    public ApiResponse<ReturnService.View> createReturn(@Valid @RequestBody ReturnService.Manual request,
                                                        @RequestHeader("Idempotency-Key") String key) {
        return ApiResponse.ok(returns.createManual(requestAccount.user(), request, key));
    }

    @PatchMapping("/returns/{id}")
    @RequireActiveAccount
    public ApiResponse<ReturnService.View> updateReturn(@PathVariable String id, @Valid @RequestBody ReturnService.Change change) {
        return ApiResponse.ok(returns.transition(requestAccount.user(), id, change));
    }

    @GetMapping("/tickets")
    @RequireActiveAccount
    public ApiResponse<List<TicketService.View>> tickets() {
        return ApiResponse.ok(tickets.list(requestAccount.user()));
    }

    @GetMapping("/tickets/{id}")
    @RequireActiveAccount
    public ApiResponse<TicketService.View> ticket(@PathVariable String id) {
        return ApiResponse.ok(tickets.get(requestAccount.user(), id));
    }

    @PostMapping("/tickets")
    @RequireActiveAccount
    public ApiResponse<TicketService.View> createTicket(@Valid @RequestBody TicketService.Manual ticket,
                                                        @RequestHeader("Idempotency-Key") String key) {
        return ApiResponse.ok(tickets.create(requestAccount.user(), ticket.intake(), key));
    }

    @PatchMapping("/tickets/{id}")
    @RequireActiveAccount
    public ApiResponse<TicketService.View> editTicket(@PathVariable String id, @Valid @RequestBody TicketService.Edit edit) {
        return ApiResponse.ok(tickets.edit(requestAccount.user(), id, edit));
    }

    @PostMapping("/tickets/{id}/messages")
    @RequireActiveAccount
    public ApiResponse<TicketService.View> replyTicket(@PathVariable String id, @Valid @RequestBody TicketService.Reply reply) {
        return ApiResponse.ok(tickets.reply(requestAccount.user(), id, reply));
    }
}
