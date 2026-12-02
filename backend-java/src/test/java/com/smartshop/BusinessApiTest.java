package com.smartshop;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartshop.service.ChatSessionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class BusinessApiTest {
    private static final String INTERNAL_SECRET = UUID.randomUUID().toString();
    private static final String JWT_SECRET = UUID.randomUUID().toString();
    private static final String DEMO_PASSWORD = UUID.randomUUID().toString();

    @DynamicPropertySource
    static void keys(DynamicPropertyRegistry properties) {
        properties.add("smartshop.jwt-secret", () -> JWT_SECRET);
        properties.add("smartshop.internal-secret", () -> INTERNAL_SECRET);
        properties.add("smartshop.demo-enabled", () -> true);
        properties.add("smartshop.demo-password", () -> DEMO_PASSWORD);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired Clock clock;
    @Autowired ChatSessionService sessions;
    @Autowired JdbcTemplate jdbc;

    @Test
    void readinessCatalogAndAdminBoundaries() throws Exception {
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/api/products").param("category", "headphones").param("feature", "ANC")
                        .param("maxPrice", "500").param("inStock", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].sku").value("EAR-002"))
                .andExpect(jsonPath("$.data[1].price").value(399));
        mvc.perform(get("/api/products").param("sku", "EAR-004"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].stock").value(0));
        mvc.perform(get("/api/products").param("sku", "EAR-005"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(auth(get("/api/admin/products"), login("customer"))).andExpect(status().isForbidden());
        mvc.perform(auth(get("/api/admin/products").param("sku", "EAR-005"), login("admin")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].active").value(false));
    }

    @Test
    void identityIsDerivedFromJwtAndTraceIsPropagated() throws Exception {
        String customer = login("customer");
        mvc.perform(auth(get("/internal/orders/ORD-1001"), customer)).andExpect(status().isForbidden());
        mvc.perform(internal(get("/internal/orders/ORD-1001/logistics"), customer).header("X-Trace-Id", "cross-service-123"))
                .andExpect(status().isOk()).andExpect(header().string("X-Trace-Id", "cross-service-123"))
                .andExpect(jsonPath("$.traceId").value("cross-service-123"))
                .andExpect(jsonPath("$.data.status").value("DELIVERED"));
        mvc.perform(internal(get("/internal/orders/ORD-2001"), customer).header("X-User-Id", "2"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    @Test
    void previouslyIssuedTokensUseCurrentAccountState() throws Exception {
        String admin = login("admin");
        String customer = login("customer");

        // 登录后修改数据，模拟客户端仍持有签名和有效期都合法的旧令牌。
        jdbc.update("UPDATE shop_user SET role = 'SUPPORT' WHERE email = ?", "admin@smartshop.test");
        jdbc.update("UPDATE shop_user SET active = FALSE WHERE email = ?", "customer@smartshop.test");

        mvc.perform(auth(get("/api/admin/products"), admin))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("ROLE_CHANGED"));
        mvc.perform(auth(get("/api/orders"), customer))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("ACCOUNT_DISABLED"));
        mvc.perform(auth(get("/internal/orders"), customer))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("INVALID_SERVICE_CREDENTIALS"));
        mvc.perform(auth(get("/internal/orders"), customer).header("X-Internal-Secret", "wrong-secret"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("INVALID_SERVICE_CREDENTIALS"));
        mvc.perform(internal(get("/internal/orders"), customer))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("ACCOUNT_DISABLED"));
        mvc.perform(get("/api/products")).andExpect(status().isOk());
    }

    @Test
    void preStreamOwnershipFailureKeepsJsonEnvelope() throws Exception {
        sessions.createIfAbsent(1, "some-customer-session");
        mvc.perform(auth(post("/api/ai/approve"), login("other")).contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .content("{\"sessionId\":\"some-customer-session\",\"approvalId\":\"valid-id\",\"approved\":true}"))
                .andExpect(status().isNotFound()).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    @Test
    void deliveryStatusRequiresShipmentAndCreatesOneMatchingEvent() throws Exception {
        String admin = login("admin");
        mvc.perform(auth(put("/api/admin/orders/ORD-1005"), admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"SHIPPED\"}"))
                .andExpect(status().isOk());
        mvc.perform(auth(put("/api/admin/orders/ORD-1005"), admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DELIVERED\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("SHIPMENT_REQUIRED"));
        mvc.perform(auth(get("/api/orders/ORD-1005"), admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SHIPPED"));
        mvc.perform(auth(put("/api/admin/orders/ORD-1005/logistics"), admin).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"trackingNumber":"TEST-1005","carrier":"测试物流","status":"IN_TRANSIT","description":"开始配送"}
                                """))
                .andExpect(status().isOk());
        String deliveredAt = data(mvc.perform(auth(put("/api/admin/orders/ORD-1005"), admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"DELIVERED\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).path("deliveredAt").asText();
        mvc.perform(auth(put("/api/admin/orders/ORD-1005"), admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DELIVERED\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.deliveredAt").value(deliveredAt));
        mvc.perform(auth(get("/api/orders/ORD-1005/logistics"), admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DELIVERED"))
                .andExpect(jsonPath("$.data.events.length()").value(2))
                .andExpect(jsonPath("$.data.events[1].at").value(deliveredAt));
    }

    @Test
    void returnRequiresApprovalAndReplaysSafely() throws Exception {
        String customer = login("customer");
        String support = login("support");
        String reason = "左边没有声音";
        String draft = json.writeValueAsString(Map.of("orderId", "ORD-1001", "orderItemId", "ITEM-1001-1", "reason", reason));
        String unconfirmed = json.writeValueAsString(Map.of("orderId", "ORD-1001", "orderItemId", "ITEM-1001-1",
                "reason", reason, "confirmed", false));
        mvc.perform(auth(post("/api/returns"), customer).header("Idempotency-Key", "manual-unconfirmed")
                        .contentType(MediaType.APPLICATION_JSON).content(unconfirmed))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error.code").value("APPROVAL_REQUIRED"));
        var eligibility = internal(post("/internal/returns/eligibility"), customer).contentType(MediaType.APPLICATION_JSON).content(draft);
        mvc.perform(eligibility).andExpect(status().isOk()).andExpect(jsonPath("$.data.eligible").value(true));
        String expires = Long.toString(clock.instant().getEpochSecond() + 90);
        String stale = Long.toString(clock.instant().getEpochSecond() - 1);
        String key = "return-once";
        String proof = proof(reason, key, expires);

        mvc.perform(returnRequest(customer, draft, key)).andExpect(status().isForbidden());
        mvc.perform(returnRequest(customer, draft, key).header("X-Approval-Expires", stale)
                        .header("X-Approval-Proof", proof(reason, key, stale)))
                .andExpect(status().isForbidden());
        mvc.perform(returnRequest(customer, draft.replace(reason, "其他原因"), key).header("X-Approval-Expires", expires)
                        .header("X-Approval-Proof", proof)).andExpect(status().isForbidden());
        mvc.perform(auth(get("/api/returns"), customer)).andExpect(status().isOk()).andExpect(jsonPath("$.data.length()").value(0));

        String id = data(mvc.perform(returnRequest(customer, draft, key).header("X-Approval-Expires", expires)
                        .header("X-Approval-Proof", proof)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REQUESTED")).andReturn().getResponse().getContentAsByteArray()).path("id").asText();
        mvc.perform(returnRequest(customer, draft, key).header("X-Approval-Expires", expires).header("X-Approval-Proof", proof))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(id));
        String differentKey = "different-return";
        mvc.perform(returnRequest(customer, draft, differentKey).header("X-Approval-Expires", expires)
                        .header("X-Approval-Proof", proof(reason, differentKey, expires)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("RETURN_INELIGIBLE"));
        mvc.perform(auth(patch("/api/returns/{id}", id), support).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"REFUNDED\",\"note\":\"skip review\"}"))
                .andExpect(status().isConflict());
        mvc.perform(auth(patch("/api/returns/{id}", id), support).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\",\"note\":\"eligible\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.history.length()").value(2));
    }

    @Test
    void supportTakesOverAndCustomerCanReadReply() throws Exception {
        String customer = login("customer");
        String support = login("support");
        String draft = json.writeValueAsString(Map.of("orderId", "ORD-1002", "category", "LOGISTICS", "priority", "HIGH",
                "subject", "包裹延迟", "summary", "用户反馈未按时到达", "description", "需要人工帮助处理物流延迟",
                "suggestedReply", "我们会协助核实转运进度"));
        JsonNode ticket = data(mvc.perform(internal(post("/internal/tickets"), customer).header("Idempotency-Key", "ticket-once")
                        .contentType(MediaType.APPLICATION_JSON).content(draft)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        String id = ticket.path("id").asText();
        assertEquals("OPEN", ticket.path("status").asText());
        mvc.perform(auth(get("/api/tickets/{id}", id), support)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.summary").value("用户反馈未按时到达"));
        mvc.perform(auth(get("/api/tickets/{id}", id), login("other"))).andExpect(status().isNotFound());
        mvc.perform(auth(patch("/api/tickets/{id}", id), support).contentType(MediaType.APPLICATION_JSON).content("{\"takeOver\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("IN_PROGRESS"));
        String reply = "我们会协助联系物流";
        mvc.perform(auth(post("/api/tickets/{id}/messages", id), support).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("message", reply))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.messages.length()").value(1));
        mvc.perform(auth(get("/api/tickets/{id}", id), customer)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.messages[0].message").value(reply));
    }

    private String login(String alias) throws Exception {
        byte[] body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", alias + "@smartshop.test", "password", DEMO_PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return data(body).path("token").asText();
    }

    private JsonNode data(byte[] body) throws Exception { return json.readTree(body).path("data"); }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, String token) {
        return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
    }

    private MockHttpServletRequestBuilder internal(MockHttpServletRequestBuilder request, String token) {
        return auth(request, token).header("X-Internal-Secret", INTERNAL_SECRET);
    }

    private MockHttpServletRequestBuilder returnRequest(String customer, String draft, String key) {
        return internal(post("/internal/returns"), customer).contentType(MediaType.APPLICATION_JSON).content(draft)
                .header("Idempotency-Key", key);
    }

    private String proof(String reason, String key, String expires) throws Exception {
        var hmac = Mac.getInstance("HmacSHA256");
        hmac.init(new SecretKeySpec(INTERNAL_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String source = String.join("\n", "return", "1", "ORD-1001", "ITEM-1001-1", key, expires, reason);
        return HexFormat.of().formatHex(hmac.doFinal(source.getBytes(StandardCharsets.UTF_8)));
    }
}
