package com.smartshop.service;

import com.smartshop.service.AuthService.User;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/** 售后策略、退货申请和客服审核的业务接口。 */
public interface ReturnService {

    record Draft(
            @NotBlank @Size(max = 36) String orderId,
            @NotBlank @Size(max = 36) String orderItemId,
            @NotBlank @Size(max = 1000) String reason) {}

    record Manual(
            @NotBlank @Size(max = 36) String orderId,
            @NotBlank @Size(max = 36) String orderItemId,
            @NotBlank @Size(max = 1000) String reason,
            boolean confirmed) {
        public Draft draft() {
            return new Draft(orderId, orderItemId, reason);
        }
    }

    record Policy(@Min(1) @Max(365) int windowDays, @NotBlank @Size(max = 1500) String description) {}

    record Eligibility(boolean eligible, String reason, int windowDays) {}

    record History(String status, String note, Instant createdAt) {}

    record View(String id, String orderId, String orderItemId, String reason, String status,
                Instant createdAt, List<History> history) {}

    record Change(@NotBlank @Size(max = 20) String status, @NotBlank @Size(max = 1000) String note) {}

    Policy policy();

    Policy changePolicy(Policy policy);

    List<View> list(User user);

    View get(User user, String id);

    Eligibility eligibility(User user, Draft draft);

    View createManual(User user, Manual request, String key);

    /** 提交已由入口层验证授权的申请，写入前会再次检查订单和商品资格。 */
    View create(User user, Draft draft, String key);

    View transition(User user, String id, Change change);
}
