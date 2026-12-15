package com.iiot.pm;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iiot.pm.modules.alert.entity.AlertEvent;
import com.iiot.pm.modules.alert.mapper.AlertEventMapper;
import com.iiot.pm.modules.device.entity.Device;
import com.iiot.pm.modules.device.mapper.DeviceMapper;
import com.iiot.pm.modules.maintenance.entity.MaintenanceOrder;
import com.iiot.pm.modules.maintenance.mapper.MaintenanceOrderMapper;
import com.iiot.pm.modules.telemetry.dto.IngestResult;
import com.iiot.pm.modules.telemetry.dto.TelemetryMessage;
import com.iiot.pm.modules.telemetry.entity.TelemetryRecord;
import com.iiot.pm.modules.telemetry.mapper.TelemetryRecordMapper;
import com.iiot.pm.modules.telemetry.service.DeviceHeartbeatScheduler;
import com.iiot.pm.modules.telemetry.service.TelemetryIngestionService;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class IiotPlatformIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TelemetryIngestionService ingestionService;

    @Autowired
    private TelemetryRecordMapper telemetryRecordMapper;

    @Autowired
    private AlertEventMapper alertEventMapper;

    @Autowired
    private DeviceMapper deviceMapper;

    @Autowired
    private MaintenanceOrderMapper orderMapper;

    @Autowired
    private DeviceHeartbeatScheduler heartbeatScheduler;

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
    @Order(1)
    void test01_loginSuccessAndWrongPasswordRejected() throws Exception {
        String token = loginAndGetToken("admin", "IiotDemo@2026");
        assertThat(token).isNotBlank();

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", "admin", "password", "WrongPass"))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    @Order(2)
    void test02_rbacUnauthorizedAndForbiddenChecks() throws Exception {
        mockMvc.perform(get("/api/devices"))
                .andExpect(status().isUnauthorized());

        String techToken = loginAndGetToken("technician", "IiotDemo@2026");
        String supervisorToken = loginAndGetToken("supervisor", "IiotDemo@2026");

        String devicePayload = objectMapper.writeValueAsString(Map.of(
                "deviceCode", "M-99",
                "deviceName", "越权测试电机",
                "model", "SIEM-1LE0",
                "deviceType", "MOTOR",
                "lineId", 1,
                "location", "输送一线"
        ));
        mockMvc.perform(post("/api/devices")
                        .header("Authorization", "Bearer " + supervisorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(devicePayload))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        String rulePayload = objectMapper.writeValueAsString(Map.of(
                "ruleName", "越权告警规则",
                "metricCode", "temperature",
                "operatorType", "GTE",
                "thresholdValue", 75
        ));
        mockMvc.perform(post("/api/alert-rules")
                        .header("Authorization", "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rulePayload))
                .andExpect(status().isForbidden());
    }

    @Test
    @Order(3)
    void test03_registerDeviceAndRejectDuplicateCode() throws Exception {
        String adminToken = loginAndGetToken("admin", "IiotDemo@2026");
        String payload = objectMapper.writeValueAsString(Map.of(
                "deviceCode", "M-09",
                "deviceName", "M-09 备用输送电机",
                "model", "SIEM-1LE0-132",
                "deviceType", "MOTOR",
                "lineId", 2,
                "location", "输送二线 · 备用工位"
        ));
        MvcResult res = mockMvc.perform(post("/api/devices")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deviceCode").value("M-09"))
                .andReturn();

        Long newId = objectMapper.readTree(res.getResponse().getContentAsString()).path("data").path("id").asLong();
        mockMvc.perform(get("/api/devices/" + newId + "/metrics")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(3));

        mockMvc.perform(post("/api/devices")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isConflict());
    }

    @Test
    @Order(4)
    void test04_normalTelemetryIngestionLatestAndHistory() throws Exception {
        String token = loginAndGetToken("engineer", "IiotDemo@2026");
        LocalDateTime now = LocalDateTime.now();
        IngestResult res = ingestionService.ingest(TelemetryMessage.builder()
                .msgId("t04-" + UUID.randomUUID())
                .deviceCode("M-07")
                .metricCode("temperature")
                .value(BigDecimal.valueOf(60.50))
                .unit("℃")
                .collectedAt(now)
                .build());
        assertThat(res.getStatus()).isEqualTo("ACCEPTED");

        mockMvc.perform(get("/api/devices/5/latest-metrics")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.metricCode=='temperature')].value").isNotEmpty());

        mockMvc.perform(get("/api/devices/5/telemetry")
                        .param("metricCode", "temperature")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());
    }

    @Test
    @Order(5)
    void test05_duplicateMsgIdDeduplication() {
        String dupId = "t05-dup-" + UUID.randomUUID();
        TelemetryMessage msg = TelemetryMessage.builder()
                .msgId(dupId)
                .deviceCode("M-02")
                .metricCode("temperature")
                .value(BigDecimal.valueOf(55.40))
                .collectedAt(LocalDateTime.now())
                .build();

        IngestResult first = ingestionService.ingest(msg);
        IngestResult second = ingestionService.ingest(msg);

        assertThat(first.getStatus()).isEqualTo("ACCEPTED");
        assertThat(second.getStatus()).isEqualTo("DUPLICATE");
        Long count = telemetryRecordMapper.selectCount(new LambdaQueryWrapper<TelemetryRecord>()
                .eq(TelemetryRecord::getMsgId, dupId));
        assertThat(count).isEqualTo(1L);
    }

    @Test
    @Order(6)
    void test06_outOfOrderTelemetryPreservesLatestSnapshot() throws Exception {
        String token = loginAndGetToken("engineer", "IiotDemo@2026");
        LocalDateTime newerTime = LocalDateTime.now();
        LocalDateTime olderTime = newerTime.minusMinutes(10);

        IngestResult newer = ingestionService.ingest(TelemetryMessage.builder()
                .msgId("t06-new-" + UUID.randomUUID())
                .deviceCode("M-02")
                .metricCode("current")
                .value(BigDecimal.valueOf(24.60))
                .collectedAt(newerTime)
                .build());
        assertThat(newer.getStatus()).isEqualTo("ACCEPTED");

        IngestResult older = ingestionService.ingest(TelemetryMessage.builder()
                .msgId("t06-old-" + UUID.randomUUID())
                .deviceCode("M-02")
                .metricCode("current")
                .value(BigDecimal.valueOf(14.10))
                .collectedAt(olderTime)
                .build());
        assertThat(older.getStatus()).isEqualTo("OUT_OF_ORDER");
        assertThat(older.isOutOfOrder()).isTrue();

        MvcResult latestRes = mockMvc.perform(get("/api/devices/2/latest-metrics")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode arr = objectMapper.readTree(latestRes.getResponse().getContentAsString()).path("data");
        double currentVal = 0;
        for (JsonNode n : arr) {
            if ("current".equals(n.path("metricCode").asText())) {
                currentVal = n.path("value").asDouble();
            }
        }
        assertThat(currentVal).isEqualTo(24.60);
    }

    @Test
    @Order(7)
    void test07_invalidOutOfRangeTelemetryRejected() {
        IngestResult invalid = ingestionService.ingest(TelemetryMessage.builder()
                .msgId("t07-bad-" + UUID.randomUUID())
                .deviceCode("M-07")
                .metricCode("temperature")
                .value(BigDecimal.valueOf(999.99))
                .collectedAt(LocalDateTime.now())
                .build());
        assertThat(invalid.getStatus()).isEqualTo("INVALID");
        assertThat(invalid.isAlertTriggered()).isFalse();
    }

    @Test
    @Order(8)
    void test08_deviceOfflineHeartbeatDetection() throws Exception {
        String token = loginAndGetToken("engineer", "IiotDemo@2026");
        Device dev = deviceMapper.selectById(4L); // M-06
        dev.setOnlineStatus("ONLINE");
        dev.setLastSeenAt(LocalDateTime.now().minusSeconds(120));
        deviceMapper.updateById(dev);

        int count = heartbeatScheduler.checkOfflineDevices();
        assertThat(count).isGreaterThanOrEqualTo(1);
        assertThat(deviceMapper.selectById(4L).getOnlineStatus()).isEqualTo("OFFLINE");

        mockMvc.perform(get("/api/devices/4/status-history")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].toStatus").value("OFFLINE"));
    }

    @Test
    @Order(9)
    void test09_alertDebounceAndSuppressionOnM07() {
        // Seeded rule T-04: MOTOR temperature >= 75.0, consecutive_count = 3
        LocalDateTime base = LocalDateTime.now();
        IngestResult hit1 = ingestionService.ingest(TelemetryMessage.builder()
                .msgId("t09-1-" + UUID.randomUUID())
                .deviceCode("M-07")
                .metricCode("temperature")
                .value(BigDecimal.valueOf(76.2))
                .collectedAt(base.plusSeconds(1))
                .build());
        IngestResult hit2 = ingestionService.ingest(TelemetryMessage.builder()
                .msgId("t09-2-" + UUID.randomUUID())
                .deviceCode("M-07")
                .metricCode("temperature")
                .value(BigDecimal.valueOf(78.8))
                .collectedAt(base.plusSeconds(4))
                .build());
        assertThat(hit1.isAlertTriggered()).isFalse();
        assertThat(hit2.isAlertTriggered()).isFalse();

        IngestResult hit3 = ingestionService.ingest(TelemetryMessage.builder()
                .msgId("t09-3-" + UUID.randomUUID())
                .deviceCode("M-07")
                .metricCode("temperature")
                .value(BigDecimal.valueOf(81.3))
                .collectedAt(base.plusSeconds(7))
                .build());
        assertThat(hit3.isAlertTriggered()).isTrue();
        assertThat(hit3.getAlertEventId()).isNotNull();

        IngestResult hit4 = ingestionService.ingest(TelemetryMessage.builder()
                .msgId("t09-4-" + UUID.randomUUID())
                .deviceCode("M-07")
                .metricCode("temperature")
                .value(BigDecimal.valueOf(82.1))
                .collectedAt(base.plusSeconds(8))
                .build());
        assertThat(hit4.isAlertTriggered()).isFalse();
    }

    @Test
    @Order(10)
    void test10_alertAcknowledgeAndConvertToMaintenanceOrder() throws Exception {
        String engineerToken = loginAndGetToken("engineer", "IiotDemo@2026");
        AlertEvent openAlert = alertEventMapper.selectOne(new LambdaQueryWrapper<AlertEvent>()
                .eq(AlertEvent::getDeviceId, 5L) // M-07
                .eq(AlertEvent::getStatus, "OPEN")
                .last("LIMIT 1"));
        assertThat(openAlert).isNotNull();

        mockMvc.perform(post("/api/alerts/" + openAlert.getId() + "/acknowledge")
                        .header("Authorization", "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("remark", "工程师已核对 M-07 持续高温记录"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACKNOWLEDGED"));

        mockMvc.perform(post("/api/alerts/" + openAlert.getId() + "/convert-order")
                        .header("Authorization", "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("assigneeId", 3, "remark", "检修 M-07 轴承冷却风扇"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ASSIGNED"))
                .andExpect(jsonPath("$.data.alertEventId").value(openAlert.getId()));
    }

    @Test
    @Order(11)
    void test11_maintenanceOrderStateMachineAndIllegalTransitionRejected() throws Exception {
        String engineerToken = loginAndGetToken("engineer", "IiotDemo@2026");
        String techToken = loginAndGetToken("technician", "IiotDemo@2026");

        MvcResult created = mockMvc.perform(post("/api/maintenance-orders")
                        .header("Authorization", "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "deviceId", 3,
                                "title", "M-03 轴承预防性润滑维护",
                                "priority", "HIGH"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andReturn();
        Long orderId = objectMapper.readTree(created.getResponse().getContentAsString()).path("data").path("id").asLong();

        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "targetStatus", "COMPLETED",
                                "faultReason", "跳过接单",
                                "resolutionSteps", "非法测试"
                        ))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "ASSIGNED", "assigneeId", 3))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ASSIGNED"));

        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "IN_PROGRESS", "remark", "到达工位开始维修"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"));

        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + techToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "targetStatus", "COMPLETED",
                                "faultReason", "冷却风道积尘并伴有轴承润滑脂老化",
                                "resolutionSteps", "清理冷却风扇并加注耐高温润滑脂，复测 61.5℃ 正常",
                                "spareParts", "SKF-6208轴承×1, 润滑脂200g"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.repairMinutes").isNumber());

        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "CLOSED", "remark", "复检降温至61.5℃，同意关闭"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));

        mockMvc.perform(get("/api/maintenance-orders/" + orderId + "/history")
                        .header("Authorization", "Bearer " + engineerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(5));
    }

    @Test
    @Order(12)
    void test12_predictiveMaintenanceExplainableEvaluationAndReview() throws Exception {
        String engineerToken = loginAndGetToken("engineer", "IiotDemo@2026");

        MvcResult evalRes = mockMvc.perform(post("/api/predictions/5/evaluate")
                        .param("windowMinutes", "30")
                        .header("Authorization", "Bearer " + engineerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.riskScore").isNumber())
                .andExpect(jsonPath("$.data.explainableFactors").isString())
                .andExpect(jsonPath("$.data.recommendation").value(org.hamcrest.Matchers.containsString("人工复核")))
                .andReturn();

        Long predId = objectMapper.readTree(evalRes.getResponse().getContentAsString()).path("data").path("id").asLong();
        mockMvc.perform(post("/api/predictions/" + predId + "/review")
                        .header("Authorization", "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reviewStatus", "CONFIRMED"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reviewStatus").value("CONFIRMED"));
    }

    @Test
    @Order(13)
    void test13_deviceHealthReportReturnsAvailabilityMttrAndDefinitions() throws Exception {
        String supervisorToken = loginAndGetToken("supervisor", "IiotDemo@2026");
        mockMvc.perform(get("/api/reports/device-health")
                        .param("windowDays", "7")
                        .header("Authorization", "Bearer " + supervisorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.summary.totalDevices").isNumber())
                .andExpect(jsonPath("$.data.summary.avgAvailabilityRate").isNumber())
                .andExpect(jsonPath("$.data.summary.overallMttrMinutes").isNumber())
                .andExpect(jsonPath("$.data.metricDefinitions.availabilityRate").isNotEmpty())
                .andExpect(jsonPath("$.data.metricDefinitions.mttrMinutes").isNotEmpty());
    }

    @Test
    @Order(14)
    void test14_simulatorBenchmarkReturnsThroughputAndLatency() throws Exception {
        String engineerToken = loginAndGetToken("engineer", "IiotDemo@2026");
        mockMvc.perform(post("/api/simulator/benchmark")
                        .header("Authorization", "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("messageCount", 120, "concurrency", 4))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalMessages").value(120))
                .andExpect(jsonPath("$.data.acceptedMessages").value(120))
                .andExpect(jsonPath("$.data.throughputMsgPerSec").isNumber())
                .andExpect(jsonPath("$.data.p95IngestDelayMs").isNumber());
    }

    @Test
    @Order(15)
    void test15_independentBenchmarkComparisonReproducibleAndEarlyLeadTime() throws Exception {
        String engineerToken = loginAndGetToken("engineer", "IiotDemo@2026");

        MvcResult run1 = mockMvc.perform(post("/api/predictions/benchmark-eval")
                        .param("seed", "20260401")
                        .param("fixedTempThreshold", "75.0")
                        .param("riskScoreThreshold", "58.0")
                        .header("Authorization", "Bearer " + engineerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.baseline.totalFaults").value(5))
                .andExpect(jsonPath("$.data.trendModel.detected").value(5))
                .andExpect(jsonPath("$.data.trendModel.falsePositives").value(0))
                .andReturn();

        MvcResult run2 = mockMvc.perform(post("/api/predictions/benchmark-eval")
                        .param("seed", "20260401")
                        .param("fixedTempThreshold", "75.0")
                        .param("riskScoreThreshold", "58.0")
                        .header("Authorization", "Bearer " + engineerToken))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode d1 = objectMapper.readTree(run1.getResponse().getContentAsString()).path("data");
        JsonNode d2 = objectMapper.readTree(run2.getResponse().getContentAsString()).path("data");
        // Fixed seed guarantees identical reproducible results and positive lead time gain over fixed threshold
        assertThat(d1.path("trendModel").path("medianLeadGainOverBaselineSec").asDouble()).isGreaterThan(0.0);
        assertThat(d1.path("segments")).isEqualTo(d2.path("segments"));
    }

    private void transition(long orderId, String token, Map<String, Object> body, int expectStatus) throws Exception {
        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().is(expectStatus));
    }

    @Test
    @Order(16)
    void test16_transitionRoleGuardEnforcesMaintenanceRbac() throws Exception {
        String adminToken = loginAndGetToken("admin", "IiotDemo@2026");
        String engineerToken = loginAndGetToken("engineer", "IiotDemo@2026");
        String techToken = loginAndGetToken("technician", "IiotDemo@2026");

        MvcResult created = mockMvc.perform(post("/api/maintenance-orders")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "deviceId", 4,
                                "title", "RBAC 校验用维修工单",
                                "priority", "MEDIUM"))))
                .andExpect(status().isOk())
                .andReturn();
        long orderId = objectMapper.readTree(created.getResponse().getContentAsString()).path("data").path("id").asLong();

        // 维修人员不能自行派单
        transition(orderId, techToken, Map.of("targetStatus", "ASSIGNED", "assigneeId", 3), 403);

        // 工程师完成派单
        transition(orderId, engineerToken, Map.of("targetStatus", "ASSIGNED", "assigneeId", 3), 200);
        transition(orderId, techToken, Map.of("targetStatus", "IN_PROGRESS"), 200);
        transition(orderId, techToken, Map.of(
                "targetStatus", "COMPLETED",
                "faultReason", "RBAC 测试根因",
                "resolutionSteps", "RBAC 测试步骤"), 200);

        // 维修人员不能自行验收关闭，必须由工程师复核
        transition(orderId, techToken, Map.of("targetStatus", "CLOSED"), 403);
        transition(orderId, engineerToken, Map.of("targetStatus", "CLOSED"), 200);
    }

    @Test
    @Order(17)
    void test17_cancelOrderReleasesAlertForConvertAgain() throws Exception {
        String engineerToken = loginAndGetToken("engineer", "IiotDemo@2026");

        MaintenanceOrder bound = orderMapper.selectOne(new LambdaQueryWrapper<MaintenanceOrder>()
                .isNotNull(MaintenanceOrder::getAlertEventId)
                .eq(MaintenanceOrder::getStatus, "ASSIGNED")
                .last("LIMIT 1"));
        assertThat(bound).isNotNull();

        // 取消工单应释放告警关联
        transition(bound.getId(), engineerToken,
                Map.of("targetStatus", "CANCELLED", "remark", "取消后重新派单测试"), 200);

        // 同一告警可以再次转单（修复前固定返回 409）
        mockMvc.perform(post("/api/alerts/" + bound.getAlertEventId() + "/convert-order")
                        .header("Authorization", "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("assigneeId", 3, "remark", "取消后重新转单"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ASSIGNED"))
                .andExpect(jsonPath("$.data.alertEventId").value(bound.getAlertEventId()));
    }

    @Test
    @Order(18)
    void test18_deviceRestoredOnlineOnlyAfterOrderClosed() throws Exception {
        String adminToken = loginAndGetToken("admin", "IiotDemo@2026");
        String engineerToken = loginAndGetToken("engineer", "IiotDemo@2026");
        String techToken = loginAndGetToken("technician", "IiotDemo@2026");

        MvcResult created = mockMvc.perform(post("/api/maintenance-orders")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "deviceId", 6,
                                "title", "设备恢复时机校验工单",
                                "priority", "LOW"))))
                .andExpect(status().isOk())
                .andReturn();
        long orderId = objectMapper.readTree(created.getResponse().getContentAsString()).path("data").path("id").asLong();

        transition(orderId, engineerToken, Map.of("targetStatus", "ASSIGNED", "assigneeId", 3), 200);
        transition(orderId, techToken, Map.of("targetStatus", "IN_PROGRESS"), 200);
        assertThat(deviceMapper.selectById(6L).getOnlineStatus()).isEqualTo("MAINTENANCE");

        transition(orderId, techToken, Map.of(
                "targetStatus", "COMPLETED",
                "faultReason", "过载测试",
                "resolutionSteps", "更换轴承"), 200);
        assertThat(deviceMapper.selectById(6L).getOnlineStatus())
                .as("维修员完工后设备仍处于维修状态，等待工程师验收")
                .isEqualTo("MAINTENANCE");

        transition(orderId, engineerToken, Map.of("targetStatus", "CLOSED"), 200);
        assertThat(deviceMapper.selectById(6L).getOnlineStatus()).isEqualTo("ONLINE");
    }

    @Test
    @Order(19)
    void test19_simulatorSyncScenarioReturnsRealEvidence() throws Exception {
        String engineerToken = loginAndGetToken("engineer", "IiotDemo@2026");
        mockMvc.perform(post("/api/simulator/scenario")
                        .header("Authorization", "Bearer " + engineerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "scenario", "DUPLICATE_MSG",
                                "deviceId", 2,
                                "sync", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.results[0].status").value("ACCEPTED"))
                .andExpect(jsonPath("$.data.results[1].status").value("DUPLICATE"));
    }
}
