package com.smartshop.service.impl;

import com.smartshop.common.BusinessException;
import com.smartshop.mapper.TicketMapper;
import com.smartshop.mapper.TicketMapper.Row;
import com.smartshop.service.AuthService.User;
import com.smartshop.service.IdempotencyService;
import com.smartshop.service.OrderService;
import com.smartshop.service.TicketService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class TicketServiceImpl implements TicketService {

    private static final String OPERATION = "ticket";
    private static final Set<String> CATEGORIES = Set.of("QUALITY", "LOGISTICS", "AFTERSALE", "COMPLAINT", "OTHER");
    private static final Set<String> PRIORITIES = Set.of("LOW", "NORMAL", "MEDIUM", "HIGH", "URGENT");

    // 已解决的工单允许重新处理，关闭后不再接管或追加消息。
    private static final Map<String, Set<String>> NEXT = Map.of(
            "OPEN", Set.of("IN_PROGRESS"),
            "IN_PROGRESS", Set.of("RESOLVED"),
            "RESOLVED", Set.of("IN_PROGRESS", "CLOSED"));

    @Autowired
    private TicketMapper ticketMapper;

    @Autowired
    private OrderService orderService;

    @Autowired
    private IdempotencyService idempotencyService;

    @Autowired
    private Clock clock;

    @Override
    public List<View> list(User user) {
        return ticketMapper.findAll(customerScope(user)).stream()
                .map(row -> toView(row, user, List.of()))
                .toList();
    }

    @Override
    public View get(User user, String id) {
        Row row = requireTicket(user, id, false);
        return toView(row, user, ticketMapper.findMessages(id));
    }

    @Override
    @Transactional
    public View create(User user, Intake input, String key) {
        if (user.staff()) {
            throw BusinessException.denied("FORBIDDEN", "请使用顾客账号提交工单");
        }
        if (!CATEGORIES.contains(input.category()) || !PRIORITIES.contains(input.priority())) {
            throw BusinessException.invalid("INVALID_TICKET_CATEGORY", "工单分类或优先级无效");
        }

        idempotencyService.lockAccount(user.id());
        Optional<String> replay = idempotencyService.replay(user.id(), OPERATION, key, input);
        if (replay.isPresent()) {
            return get(user, replay.get());
        }

        // 工单可以没有关联订单。提供了订单编号时，先验证它属于当前顾客。
        if (input.orderId() != null) {
            orderService.header(user, input.orderId(), false);
        }

        String id = UUID.randomUUID().toString();
        ticketMapper.insert(id, user.id(), input, clock.instant());
        ticketMapper.insertHistory(id, user.id(), "OPEN", "CREATED", clock.instant());
        idempotencyService.save(user.id(), OPERATION, key, input, id);
        return get(user, id);
    }

    @Override
    @Transactional
    public View edit(User user, String id, Edit input) {
        if (!user.staff()) {
            throw BusinessException.denied("FORBIDDEN", "只有客服可以更新工单");
        }

        // 接管和状态流转基于同一份加锁记录，防止两个客服同时接管。
        Row before = requireTicket(user, id, true);
        requireAssignee(user, before);
        requireNotClosed(before);
        Long assigneeId = input.takeOver() ? Long.valueOf(user.id()) : before.assigneeId();
        String status = input.status();
        if (status == null) {
            status = input.takeOver() && "OPEN".equals(before.status()) ? "IN_PROGRESS" : before.status();
        }
        if ((!status.equals(before.status()) && !NEXT.getOrDefault(before.status(), Set.of()).contains(status))
                || (!"OPEN".equals(status) && assigneeId == null)) {
            throw BusinessException.conflict("INVALID_TRANSITION", "工单须由客服接管并按正常顺序流转");
        }

        // 部分更新保留未提供的摘要和建议回复。
        String suggestedReply = Objects.requireNonNullElse(input.suggestedReply(), before.suggestedReply());
        String summary = Objects.requireNonNullElse(input.summary(), before.summary());
        ticketMapper.update(id, assigneeId, status, suggestedReply, summary);
        ticketMapper.insertHistory(id, user.id(), status, input.takeOver() ? "TAKEOVER" : "UPDATED", clock.instant());
        return get(user, id);
    }

    @Override
    @Transactional
    public View reply(User user, String id, Reply input) {
        Row before = requireTicket(user, id, true);
        if (user.staff()) {
            requireAssignee(user, before);
            if (before.assigneeId() == null) {
                throw BusinessException.conflict("NOT_ASSIGNED", "请先接管工单");
            }
        }
        requireNotClosed(before);

        ticketMapper.insertMessage(UUID.randomUUID().toString(), id, user.id(), input.message(), clock.instant());
        ticketMapper.insertHistory(id, user.id(), before.status(), "REPLIED", clock.instant());
        return get(user, id);
    }

    private void requireAssignee(User user, Row ticket) {
        if (ticket.assigneeId() != null && ticket.assigneeId() != user.id() && !"ADMIN".equals(user.role())) {
            throw BusinessException.denied("TICKET_ASSIGNED", "工单已由其他客服接管");
        }
    }

    private void requireNotClosed(Row ticket) {
        if ("CLOSED".equals(ticket.status())) {
            throw BusinessException.conflict("TICKET_CLOSED", "工单已关闭");
        }
    }

    private Row requireTicket(User user, String id, boolean lock) {
        Row row = ticketMapper.findById(id, customerScope(user), lock);
        if (row == null) {
            throw BusinessException.missing("工单");
        }
        return row;
    }

    private Long customerScope(User user) {
        return user.staff() ? null : user.id();
    }

    private View toView(Row row, User user, List<Message> messages) {
        // 摘要和建议回复属于客服内部信息。顾客视图保留原响应结构，字段内容为空。
        return new View(row.id(), row.orderId(), row.category(), row.priority(), row.subject(),
                user.staff() ? row.summary() : "", user.staff() ? row.suggestedReply() : "",
                row.description(), row.status(), row.assigneeId(), row.createdAt(), messages);
    }
}
