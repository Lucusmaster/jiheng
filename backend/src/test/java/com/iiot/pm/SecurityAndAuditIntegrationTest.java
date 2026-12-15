package com.iiot.pm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iiot.pm.modules.auth.security.LoginUser;
import com.iiot.pm.modules.auth.security.WebSocketAuthHandshakeInterceptor;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SecurityAndAuditIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private WebSocketAuthHandshakeInterceptor webSocketAuthHandshakeInterceptor;

    private String loginAndGetToken(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", username, "password", password))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        return root.path("data").path("token").asText();
    }

    @Test
    void loginConfigExposesDemoFlagWithoutLeakingPassword() throws Exception {
        MvcResult res = mockMvc.perform(get("/api/auth/login-config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allowDemoInit").value(true))
                .andExpect(jsonPath("$.data.defaultDemoPasswordActive").value(true))
                .andReturn();

        String body = res.getResponse().getContentAsString();
        assertThat(body).doesNotContain("IiotDemo@2026");

        // Deprecated endpoint is no longer permitted anonymously
        mockMvc.perform(get("/api/auth/demo-accounts"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void malformedOrTamperedJwtRejectedWith401() throws Exception {
        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));

        String validToken = loginAndGetToken("admin", "IiotDemo@2026");
        String tampered = validToken.substring(0, validToken.length() - 2) + "xx";
        mockMvc.perform(get("/api/devices")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tampered))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void webSocketHandshakeInterceptorEnforcesJwtAuth() throws Exception {
        String engineerToken = loginAndGetToken("engineer", "IiotDemo@2026");

        // 1. Missing token -> rejected with 401
        MockHttpServletRequest missingReq = new MockHttpServletRequest("GET", "/ws/telemetry");
        MockHttpServletResponse missingRes = new MockHttpServletResponse();
        boolean missingAllowed = webSocketAuthHandshakeInterceptor.beforeHandshake(
                new ServletServerHttpRequest(missingReq),
                new ServletServerHttpResponse(missingRes),
                null,
                new HashMap<>());
        assertThat(missingAllowed).isFalse();
        assertThat(missingRes.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());

        // 2. Invalid token -> rejected with 401
        MockHttpServletRequest badReq = new MockHttpServletRequest("GET", "/ws/telemetry");
        badReq.setQueryString("token=not-a-valid-jwt");
        MockHttpServletResponse badRes = new MockHttpServletResponse();
        boolean badAllowed = webSocketAuthHandshakeInterceptor.beforeHandshake(
                new ServletServerHttpRequest(badReq),
                new ServletServerHttpResponse(badRes),
                null,
                new HashMap<>());
        assertThat(badAllowed).isFalse();
        assertThat(badRes.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED.value());

        // 3. Valid query ?token=... -> accepted and stores LoginUser
        MockHttpServletRequest queryReq = new MockHttpServletRequest("GET", "/ws/telemetry");
        queryReq.setQueryString("token=" + engineerToken);
        MockHttpServletResponse queryRes = new MockHttpServletResponse();
        Map<String, Object> queryAttrs = new HashMap<>();
        boolean queryAllowed = webSocketAuthHandshakeInterceptor.beforeHandshake(
                new ServletServerHttpRequest(queryReq),
                new ServletServerHttpResponse(queryRes),
                null,
                queryAttrs);
        assertThat(queryAllowed).isTrue();
        assertThat(queryAttrs.get(WebSocketAuthHandshakeInterceptor.ATTR_LOGIN_USER))
                .isInstanceOfSatisfying(LoginUser.class, user -> {
                    assertThat(user.getUsername()).isEqualTo("engineer");
                    assertThat(user.getRoles()).contains("ENGINEER");
                });

        // 4. Valid Authorization header -> accepted
        MockHttpServletRequest headerReq = new MockHttpServletRequest("GET", "/ws/telemetry");
        headerReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + engineerToken);
        MockHttpServletResponse headerRes = new MockHttpServletResponse();
        Map<String, Object> headerAttrs = new HashMap<>();
        boolean headerAllowed = webSocketAuthHandshakeInterceptor.beforeHandshake(
                new ServletServerHttpRequest(headerReq),
                new ServletServerHttpResponse(headerRes),
                null,
                headerAttrs);
        assertThat(headerAllowed).isTrue();
        assertThat(headerAttrs).containsKey(WebSocketAuthHandshakeInterceptor.ATTR_LOGIN_USER);
    }

    @Test
    void maintenanceOrderTransitionRbacEnforcedByTargetStatusAndAssignee() throws Exception {
        String engineerToken = loginAndGetToken("engineer", "IiotDemo@2026");
        String techToken = loginAndGetToken("technician", "IiotDemo@2026");

        // Create PENDING order
        MvcResult created = mockMvc.perform(post("/api/maintenance-orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "deviceId", 1,
                                "title", "RBAC 权限隔离测试工单",
                                "priority", "MEDIUM"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        Long orderId = objectMapper.readTree(created.getResponse().getContentAsString()).path("data").path("id").asLong();

        // Technician cannot self-assign (PENDING -> ASSIGNED)
        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "ASSIGNED", "assigneeId", 3))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        // Technician cannot cancel (PENDING -> CANCELLED)
        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "CANCELLED"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        // Engineer assigns to engineer (userId=2), NOT technician (userId=3)
        MvcResult otherOrderRes = mockMvc.perform(post("/api/maintenance-orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "deviceId", 2,
                                "title", "他人指派工单归属校验",
                                "priority", "LOW",
                                "assigneeId", 2
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        Long otherOrderId = objectMapper.readTree(otherOrderRes.getResponse().getContentAsString()).path("data").path("id").asLong();

        // Technician (userId=3) cannot start an order assigned to userId=2
        mockMvc.perform(patch("/api/maintenance-orders/" + otherOrderId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "IN_PROGRESS"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        // Engineer assigns first order to technician (userId=3)
        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "ASSIGNED", "assigneeId", 3))))
                .andExpect(status().isOk());

        // Technician cannot cancel assigned order
        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "CANCELLED"))))
                .andExpect(status().isForbidden());

        // Technician starts and completes own order
        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "IN_PROGRESS"))))
                .andExpect(status().isOk());

        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "targetStatus", "COMPLETED",
                                "faultReason", "润滑脂不足",
                                "resolutionSteps", "补充高温润滑脂并复测正常"
                        ))))
                .andExpect(status().isOk());

        // Technician cannot self-close (COMPLETED -> CLOSED) or reopen (COMPLETED -> IN_PROGRESS)
        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "CLOSED"))))
                .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "IN_PROGRESS"))))
                .andExpect(status().isForbidden());

        // Engineer closes order successfully
        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "CLOSED", "remark", "工程师复核通过"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));
    }

    @Test
    void roleAccessMatrixAcrossDeviceSimulatorAndAuditLogs() throws Exception {
        String engineerToken = loginAndGetToken("engineer", "IiotDemo@2026");
        String techToken = loginAndGetToken("technician", "IiotDemo@2026");
        String supervisorToken = loginAndGetToken("supervisor", "IiotDemo@2026");

        // ENGINEER cannot register devices (ADMIN only)
        mockMvc.perform(post("/api/devices")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "deviceCode", "M-98",
                                "deviceName", "工程师越权测试",
                                "model", "SIEM-1LE0",
                                "deviceType", "MOTOR",
                                "lineId", 1,
                                "location", "输送一线"
                        ))))
                .andExpect(status().isForbidden());

        // TECHNICIAN & ENGINEER cannot read audit logs (ADMIN/SUPERVISOR only)
        mockMvc.perform(get("/api/audit-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + techToken))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/audit-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + engineerToken))
                .andExpect(status().isForbidden());

        // SUPERVISOR can read audit logs
        mockMvc.perform(get("/api/audit-logs")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + supervisorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.records").isArray());

        // TECHNICIAN cannot invoke simulator scenarios
        mockMvc.perform(post("/api/simulator/scenario")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("scenario", "DUPLICATE_MSG", "deviceId", 1))))
                .andExpect(status().isForbidden());
    }

    @Test
    void auditLogsRecordRealLoginActorFailedLoginClientIpAndRbacDenials() throws Exception {
        // Trigger a failed login with X-Forwarded-For
        mockMvc.perform(post("/api/auth/login")
                        .header("X-Forwarded-For", "10.20.30.40, 127.0.0.1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", "admin", "password", "BadPwd123"))))
                .andExpect(status().isUnauthorized());

        // Trigger a successful login with X-Forwarded-For
        MvcResult loginRes = mockMvc.perform(post("/api/auth/login")
                        .header("X-Forwarded-For", "10.20.30.40")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", "admin", "password", "IiotDemo@2026"))))
                .andExpect(status().isOk())
                .andReturn();
        String adminToken = objectMapper.readTree(loginRes.getResponse().getContentAsString())
                .path("data").path("token").asText();

        MvcResult auditRes = mockMvc.perform(get("/api/audit-logs")
                        .param("module", "AUTH")
                        .param("username", "admin")
                        .param("size", "20")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode records = objectMapper.readTree(auditRes.getResponse().getContentAsString())
                .path("data").path("records");
        boolean foundSuccessWithIp = false;
        boolean foundFailWithIp = false;
        for (JsonNode rec : records) {
            if ("LOGIN".equals(rec.path("action").asText())
                    && "admin".equals(rec.path("username").asText())
                    && "SUCCESS".equals(rec.path("resultStatus").asText())
                    && "10.20.30.40".equals(rec.path("clientIp").asText())) {
                foundSuccessWithIp = true;
            }
            if ("LOGIN_FAIL".equals(rec.path("action").asText())
                    && "admin".equals(rec.path("username").asText())
                    && "FAIL".equals(rec.path("resultStatus").asText())
                    && "10.20.30.40".equals(rec.path("clientIp").asText())) {
                foundFailWithIp = true;
            }
        }
        assertThat(foundSuccessWithIp).isTrue();
        assertThat(foundFailWithIp).isTrue();

        // Trigger an RBAC denial inside @Transactional maintenance transition and verify audit log still persists
        String engineerToken = loginAndGetToken("engineer", "IiotDemo@2026");
        String techToken = loginAndGetToken("technician", "IiotDemo@2026");
        MvcResult orderRes = mockMvc.perform(post("/api/maintenance-orders")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "deviceId", 1,
                                "title", "审计越权留痕测试工单",
                                "priority", "LOW"
                        ))))
                .andExpect(status().isOk())
                .andReturn();
        Long orderId = objectMapper.readTree(orderRes.getResponse().getContentAsString()).path("data").path("id").asLong();

        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "ASSIGNED", "assigneeId", 3))))
                .andExpect(status().isForbidden());

        MvcResult deniedAuditRes = mockMvc.perform(get("/api/audit-logs")
                        .param("module", "MAINTENANCE")
                        .param("username", "technician")
                        .param("size", "20")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode maintRecords = objectMapper.readTree(deniedAuditRes.getResponse().getContentAsString())
                .path("data").path("records");
        boolean foundRbacDenied = false;
        for (JsonNode rec : maintRecords) {
            if ("RBAC_DENIED_ASSIGNED".equals(rec.path("action").asText())
                    && "FAIL".equals(rec.path("resultStatus").asText())) {
                foundRbacDenied = true;
                break;
            }
        }
        assertThat(foundRbacDenied).isTrue();
    }
}
