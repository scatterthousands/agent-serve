package com.smartshop.service;

import com.smartshop.service.AuthService.User;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/** 提交、接管、回复和流转客服工单的业务接口。 */
public interface TicketService {

    record Intake(
            @Size(max = 36) String orderId,
            @NotBlank @Size(max = 60) String category,
            @NotBlank @Size(max = 20) String priority,
            @NotBlank @Size(max = 120) String subject,
            @NotBlank @Size(max = 1500) String summary,
            @NotNull @Size(max = 1500) String suggestedReply,
            @NotBlank @Size(max = 2000) String description) {}

    record Manual(
            @Size(max = 36) String orderId,
            @NotBlank @Size(max = 60) String category,
            @NotBlank @Size(max = 120) String subject,
            @NotBlank @Size(max = 1500) String description) {
        public Intake intake() {
            return new Intake(orderId, category, "NORMAL", subject, description, "", description);
        }
    }

    record Edit(@Size(max = 20) String status, boolean takeOver, @Size(max = 1500) String suggestedReply,
                @Size(max = 1500) String summary) {}

    record Reply(@NotBlank @Size(max = 2000) String message) {}

    record Message(String id, String authorName, String message, Instant createdAt) {}

    record View(String id, String orderId, String category, String priority, String subject, String summary,
                String suggestedReply, String description, String status, Long assigneeId, Instant createdAt,
                List<Message> messages) {}

    List<View> list(User user);

    View get(User user, String id);

    View create(User user, Intake input, String key);

    View edit(User user, String id, Edit input);

    View reply(User user, String id, Reply input);
}
