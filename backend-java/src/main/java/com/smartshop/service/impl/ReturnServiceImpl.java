package com.smartshop.service.impl;

import com.smartshop.common.BusinessException;
import com.smartshop.mapper.ReturnMapper;
import com.smartshop.mapper.ReturnMapper.Row;
import com.smartshop.service.AuthService.User;
import com.smartshop.service.IdempotencyService;
import com.smartshop.service.OrderService;
import com.smartshop.service.ReturnService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class ReturnServiceImpl implements ReturnService {

    private static final String OPERATION = "return";

    // 审核通过后先确认收到商品，再记录退款状态。其他状态没有下一步。
    private static final Map<String, Set<String>> NEXT = Map.of(
            "REQUESTED", Set.of("APPROVED", "REJECTED"),
            "APPROVED", Set.of("RECEIVED"),
            "RECEIVED", Set.of("REFUNDED"));

    @Autowired
    private ReturnMapper returnMapper;

    @Autowired
    private OrderService orderService;

    @Autowired
    private IdempotencyService idempotencyService;

    @Autowired
    private Clock clock;

    @Override
    public Policy policy() {
        return Objects.requireNonNull(returnMapper.findPolicy(), "售后策略尚未初始化");
    }

    @Override
    public Policy changePolicy(Policy policy) {
        returnMapper.updatePolicy(policy);
        return policy;
    }

    @Override
    public List<View> list(User user) {
        return returnMapper.findAll(customerScope(user)).stream().map(this::toView).toList();
    }

    @Override
    public View get(User user, String id) {
        return toView(requireReturn(user, id, false));
    }

    @Override
    public Eligibility eligibility(User user, Draft draft) {
        requireCustomer(user);
        OrderService.Header order = orderService.header(user, draft.orderId(), false);
        return qualify(order, draft.orderItemId());
    }

    @Override
    @Transactional
    public View createManual(User user, Manual request, String key) {
        if (!request.confirmed()) {
            throw BusinessException.denied("APPROVAL_REQUIRED", "请先确认退货申请内容");
        }

        // 当前入口已开启事务，复用已授权申请的整条写入流程。
        return create(user, request.draft(), key);
    }

    @Override
    @Transactional
    public View create(User user, Draft draft, String key) {
        requireCustomer(user);

        // 锁定顾客账号后再读取幂等记录，确保重试和首次写入按顺序处理。
        idempotencyService.lockAccount(user.id());
        Optional<String> replay = idempotencyService.replay(user.id(), OPERATION, key, draft);
        if (replay.isPresent()) {
            return get(user, replay.get());
        }

        // 持有订单锁重新判断资格，避免用确认前读取的订单状态提交退货。
        OrderService.Header order = orderService.header(user, draft.orderId(), true);
        Eligibility eligibility = qualify(order, draft.orderItemId());
        if (!eligibility.eligible()) {
            throw BusinessException.conflict("RETURN_INELIGIBLE", eligibility.reason());
        }

        String id = UUID.randomUUID().toString();
        returnMapper.insert(id, user.id(), draft.orderId(), draft.orderItemId(), draft.reason(), clock.instant());
        returnMapper.insertHistory(id, user.id(), "REQUESTED", "已提交，等待客服审核", clock.instant());
        idempotencyService.save(user.id(), OPERATION, key, draft, id);
        return get(user, id);
    }

    @Override
    @Transactional
    public View transition(User user, String id, Change change) {
        if (!user.staff()) {
            throw BusinessException.denied("FORBIDDEN", "只有客服可以审核售后");
        }

        Row before = requireReturn(user, id, true);
        if (!NEXT.getOrDefault(before.status(), Set.of()).contains(change.status())) {
            throw BusinessException.conflict("INVALID_TRANSITION", "售后状态流转不允许");
        }

        returnMapper.updateStatus(id, change.status());
        returnMapper.insertHistory(id, user.id(), change.status(), change.note(), clock.instant());
        return get(user, id);
    }

    private Eligibility qualify(OrderService.Header order, String itemId) {
        orderService.item(order.id(), itemId);
        int days = policy().windowDays();
        if (!"DELIVERED".equals(order.status()) || order.deliveredAt() == null) {
            return new Eligibility(false, "订单尚未签收，当前不符合退货条件", days);
        }
        if (clock.instant().isAfter(order.deliveredAt().plus(days, ChronoUnit.DAYS))) {
            return new Eligibility(false, "商品已超过退货申请期限", days);
        }
        if (returnMapper.findIdByItemId(itemId) != null) {
            return new Eligibility(false, "此商品已经提交过售后申请", days);
        }
        return new Eligibility(true, "符合退货申请条件，提交后需要客服审核", days);
    }

    private Row requireReturn(User user, String id, boolean lock) {
        Row row = returnMapper.findById(id, customerScope(user), lock);
        if (row == null) {
            throw BusinessException.missing("售后申请");
        }
        return row;
    }

    private View toView(Row row) {
        List<History> history = returnMapper.findHistory(row.id());
        return new View(row.id(), row.orderId(), row.orderItemId(), row.reason(), row.status(), row.createdAt(), history);
    }

    private Long customerScope(User user) {
        return user.staff() ? null : user.id();
    }

    private void requireCustomer(User user) {
        if (user.staff()) {
            throw BusinessException.denied("FORBIDDEN", "请使用订单所属的顾客账号提交申请");
        }
    }
}
