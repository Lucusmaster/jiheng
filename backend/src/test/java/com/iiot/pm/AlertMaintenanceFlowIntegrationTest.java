package com.iiot.pm;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iiot.pm.modules.alert.entity.AlertEvent;
import com.iiot.pm.modules.alert.mapper.AlertEventMapper;
import com.iiot.pm.modules.alert.service.AlertEventService;
import com.iiot.pm.modules.device.entity.Device;
import com.iiot.pm.modules.device.mapper.DeviceMapper;
import com.iiot.pm.modules.maintenance.entity.MaintenanceOrder;
import com.iiot.pm.modules.maintenance.mapper.MaintenanceOrderMapper;
import com.iiot.pm.modules.telemetry.dto.IngestResult;
import com.iiot.pm.modules.telemetry.dto.TelemetryMessage;
import com.iiot.pm.modules.telemetry.service.TelemetryIngestionService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 告警与维修工单模块的细粒度集成测试（自包含、无 @Order 用例间数据依赖）。
 * 每个用例通过管理员 API 自建独立设备与设备专属规则，避免与 IiotPlatformIntegrationTest 的种子数据耦合。
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AlertMaintenanceFlowIntegrationTest {

    private static final AtomicInteger SEQ = new AtomicInteger(0);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TelemetryIngestionService ingestionService;

    @Autowired
    private AlertEventMapper alertEventMapper;

    @Autowired
    private AlertEventService alertEventService;

    @Autowired
    private DeviceMapper deviceMapper;

    @Autowired
    private MaintenanceOrderMapper maintenanceOrderMapper;

    private final Map<String, String> tokenCache = new ConcurrentHashMap<>();

    // ------------------------------------------------------------------ helpers

    private String login(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", username, "password", "IiotDemo@2026"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).path("data").path("token").asText();
    }

    private String token(String role) throws Exception {
        String existing = tokenCache.get(role);
        if (existing != null) {
            return existing;
        }
        String username = switch (role) {
            case "ADMIN" -> "admin";
            case "ENGINEER" -> "engineer";
            case "TECHNICIAN" -> "technician";
            case "SUPERVISOR" -> "supervisor";
            default -> throw new IllegalArgumentException("Unknown role: " + role);
        };
        String token = login(username);
        tokenCache.put(role, token);
        return token;
    }

    private String bearer(String role) throws Exception {
        return "Bearer " + token(role);
    }

    private long createDevice(String deviceType) throws Exception {
        String code = "T-" + deviceType.substring(0, 1) + "-" + Math.abs(System.nanoTime() % 100_000_000L) + "-" + SEQ.incrementAndGet();
        MvcResult res = mockMvc.perform(post("/api/devices")
                        .header("Authorization", bearer("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "deviceCode", code,
                                "deviceName", "测试设备 " + code,
                                "model", "TEST-1",
                                "deviceType", deviceType,
                                "lineId", 1,
                                "location", "集成测试工位"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deviceCode").value(code))
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).path("data").path("id").asLong();
    }

    private Device device(long id) {
        return deviceMapper.selectById(id);
    }

    private String deviceStatus(long id) throws Exception {
        MvcResult res = mockMvc.perform(request(HttpMethod.GET, "/api/devices/" + id)
                        .header("Authorization", bearer("ADMIN")))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).path("data").path("onlineStatus").asText();
    }

    private Map<String, Object> ruleBody(long deviceId, String metricCode, String operatorType,
                                         Number threshold, String severity, int consecutiveCount) {
        Map<String, Object> body = new HashMap<>();
        body.put("ruleName", "IT-RULE-" + deviceId + "-" + UUID.randomUUID().toString().substring(0, 8));
        body.put("deviceId", deviceId);
        body.put("metricCode", metricCode);
        body.put("operatorType", operatorType);
        body.put("thresholdValue", threshold);
        body.put("consecutiveCount", consecutiveCount);
        body.put("durationSeconds", 0);
        body.put("severity", severity);
        body.put("escalateAfterMin", 30);
        body.put("enabled", 1);
        return body;
    }

    private long createRule(Map<String, Object> body) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/alert-rules")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").isNumber())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).path("data").path("id").asLong();
    }

    private IngestResult ingest(String deviceCode, String metricCode, double value, LocalDateTime collectedAt) {
        return ingestionService.ingest(TelemetryMessage.builder()
                .msgId("it-" + UUID.randomUUID())
                .deviceCode(deviceCode)
                .metricCode(metricCode)
                .value(BigDecimal.valueOf(value))
                .unit("℃")
                .collectedAt(collectedAt)
                .build());
    }

    private JsonNode dataOf(MvcResult res) throws Exception {
        return objectMapper.readTree(res.getResponse().getContentAsString()).path("data");
    }

    private void closeAlert(long alertId) throws Exception {
        mockMvc.perform(post("/api/alerts/" + alertId + "/close")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"remark\":\"测试关闭告警\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));
    }

    // ------------------------------------------------------------------ 1. 端到端闭环

    @Test
    void endToEnd_faultSpikeToOrderClosed_syncsAlertAndDevice() throws Exception {
        long deviceId = createDevice("PUMP");
        String deviceCode = device(deviceId).getDeviceCode();
        long ruleId = createRule(ruleBody(deviceId, "temperature", "GTE", 75, "CRITICAL", 3));

        // 1) 通过模拟器场景接口注入 FAULT_SPIKE（经 MQTT 桥接 -> 遥测接入 -> 防抖告警引擎）
        mockMvc.perform(post("/api/simulator/scenario")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("scenario", "FAULT_SPIKE", "deviceId", deviceId))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.results").isArray());

        // 2) 验证设备转 FAULT 且产生唯一 OPEN 告警
        assertThat(deviceStatus(deviceId)).isEqualTo("FAULT");
        List<AlertEvent> openAlerts = alertEventMapper.selectList(new LambdaQueryWrapper<AlertEvent>()
                .eq(AlertEvent::getRuleId, ruleId)
                .eq(AlertEvent::getDeviceId, deviceId));
        assertThat(openAlerts).hasSize(1);
        AlertEvent openAlert = openAlerts.get(0);
        assertThat(openAlert.getStatus()).isEqualTo("OPEN");
        assertThat(openAlert.getSeverity()).isEqualTo("CRITICAL");
        assertThat(openAlert.getMetricCode()).isEqualTo("temperature");

        // 3) 转维修工单并分派给维修员（ASSIGNED），告警自动确认并绑定工单
        MvcResult convertRes = mockMvc.perform(post("/api/alerts/" + openAlert.getId() + "/convert-order")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("assigneeId", 3, "remark", "E2E 自动转单"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ASSIGNED"))
                .andExpect(jsonPath("$.data.alertEventId").value(openAlert.getId()))
                .andReturn();
        long orderId = dataOf(convertRes).path("id").asLong();

        AlertEvent bound = alertEventMapper.selectById(openAlert.getId());
        assertThat(bound.getMaintenanceOrderId()).isEqualTo(orderId);
        assertThat(bound.getStatus()).isEqualTo("ACKNOWLEDGED");

        // 4) 同一告警重复转单必须返回 409
        mockMvc.perform(post("/api/alerts/" + openAlert.getId() + "/convert-order")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":3}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409));

        // 5) 维修员接单 -> IN_PROGRESS，设备转 MAINTENANCE
        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header("Authorization", bearer("TECHNICIAN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "IN_PROGRESS", "remark", "现场接单开始检修"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"));
        assertThat(deviceStatus(deviceId)).isEqualTo("MAINTENANCE");

        // 6) 完工缺少根因/步骤 -> 400
        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header("Authorization", bearer("TECHNICIAN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "COMPLETED", "remark", "缺少必填字段"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        // 7) 正常完工 -> COMPLETED，自动计算 repairMinutes 并恢复设备 ONLINE
        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header("Authorization", bearer("TECHNICIAN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "targetStatus", "COMPLETED",
                                "faultReason", "轴承润滑脂老化导致温升",
                                "resolutionSteps", "更换轴承并加注耐高温润滑脂，复测温度回落",
                                "spareParts", "SKF-6208轴承×1"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.repairMinutes").isNumber());
        assertThat(deviceStatus(deviceId)).isEqualTo("ONLINE");

        // 8) 工程师验收关闭 -> CLOSED，关联告警同步 CLOSED，设备保持 ONLINE
        mockMvc.perform(patch("/api/maintenance-orders/" + orderId + "/status")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetStatus", "CLOSED", "remark", "复测温度正常，验收关闭"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));

        AlertEvent closed = alertEventMapper.selectById(openAlert.getId());
        assertThat(closed.getStatus()).isEqualTo("CLOSED");
        assertThat(closed.getResolvedAt()).isNotNull();
        assertThat(deviceStatus(deviceId)).isEqualTo("ONLINE");

        // 9) 流转历史：NONE->ASSIGNED -> IN_PROGRESS -> COMPLETED -> CLOSED 共 4 条
        mockMvc.perform(request(HttpMethod.GET, "/api/maintenance-orders/" + orderId + "/history")
                        .header("Authorization", bearer("ENGINEER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(4));
    }

    // ------------------------------------------------------------------ 2. RBAC 矩阵

    static Stream<Arguments> rbacCases() {
        Map<String, Integer> all200 = Map.of("ADMIN", 200, "ENGINEER", 200, "TECHNICIAN", 200, "SUPERVISOR", 200);
        Map<String, Integer> adminEngineerWrite = Map.of("ADMIN", 200, "ENGINEER", 200, "TECHNICIAN", 403, "SUPERVISOR", 403);
        Map<String, Integer> adminEngineer404 = Map.of("ADMIN", 404, "ENGINEER", 404, "TECHNICIAN", 403, "SUPERVISOR", 403);
        Map<String, Integer> orderTransition = Map.of("ADMIN", 404, "ENGINEER", 404, "TECHNICIAN", 404, "SUPERVISOR", 403);
        Map<String, Integer> auditLog = Map.of("ADMIN", 200, "ENGINEER", 403, "TECHNICIAN", 403, "SUPERVISOR", 200);

        String deviceBody = "{\"deviceCode\":\"RBAC-" + UUID.randomUUID().toString().substring(0, 8)
                + "\",\"deviceName\":\"RBAC测试设备\",\"model\":\"T-1\",\"deviceType\":\"COMPRESSOR\",\"lineId\":1,\"location\":\"RBAC工位\"}";
        String ruleBody = "{\"ruleName\":\"RBAC-" + UUID.randomUUID().toString().substring(0, 8)
                + "\",\"deviceType\":\"COMPRESSOR\",\"metricCode\":\"temperature\",\"operatorType\":\"GT\",\"thresholdValue\":9999,\"severity\":\"INFO\"}";

        Map<String, Integer> adminOnlyWrite = Map.of("ADMIN", 200, "ENGINEER", 403, "TECHNICIAN", 403, "SUPERVISOR", 403);
        List<Arguments> list = new ArrayList<>();
        addCases(list, "POST", "/api/devices", deviceBody, adminOnlyWrite);
        addCases(list, "POST", "/api/alert-rules", ruleBody, adminEngineerWrite);
        addCases(list, "PATCH", "/api/alert-rules/999999/toggle?enabled=1", null, adminEngineer404);
        addCases(list, "DELETE", "/api/alert-rules/999999", null, adminEngineer404);
        addCases(list, "POST", "/api/alerts/999999/acknowledge", "{\"remark\":\"rbac\"}", adminEngineer404);
        addCases(list, "POST", "/api/alerts/999999/close", "{\"remark\":\"rbac\"}", adminEngineer404);
        addCases(list, "POST", "/api/alerts/999999/convert-order", "{}", adminEngineer404);
        addCases(list, "POST", "/api/maintenance-orders", "{\"deviceId\":999999,\"title\":\"RBAC测试\"}", adminEngineer404);
        addCases(list, "PATCH", "/api/maintenance-orders/999999/status", "{\"targetStatus\":\"CANCELLED\"}", orderTransition);
        addCases(list, "POST", "/api/simulator/scenario", "{\"scenario\":\"FAULT_SPIKE\",\"deviceId\":999999}", adminEngineer404);
        addCases(list, "GET", "/api/audit-logs", null, auditLog);
        addCases(list, "GET", "/api/alerts", null, all200);
        addCases(list, "GET", "/api/alert-rules", null, all200);
        addCases(list, "GET", "/api/maintenance-orders", null, all200);
        addCases(list, "GET", "/api/devices", null, all200);
        return list.stream();
    }

    private static void addCases(List<Arguments> list, String method, String path, String body, Map<String, Integer> expectedByRole) {
        expectedByRole.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(e -> list.add(Arguments.of(e.getKey(), method, path, body, e.getValue())));
    }

    @ParameterizedTest(name = "[{index}] {0} {1} {2} -> {4}")
    @MethodSource("rbacCases")
    void rbacMatrix_rolePermissionBoundaries(String role, String method, String path, String body, int expectedStatus) throws Exception {
        MockHttpServletRequestBuilder builder = request(HttpMethod.valueOf(method), path)
                .header("Authorization", bearer(role));
        if (body != null) {
            builder.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        mockMvc.perform(builder)
                .andExpect(status().is(expectedStatus));
    }

    // ------------------------------------------------------------------ 3. 防抖时间窗口与重置

    @Test
    void debounceDurationWindowAndReset_andManualCloseRestoresOnline() throws Exception {
        long deviceId = createDevice("PUMP");
        String deviceCode = device(deviceId).getDeviceCode();
        Map<String, Object> rule = ruleBody(deviceId, "temperature", "GTE", 75, "CRITICAL", 3);
        rule.put("durationSeconds", 4);
        rule.put("escalateAfterMin", 5);
        long ruleId = createRule(rule);

        LocalDateTime base = LocalDateTime.now().minusMinutes(3);
        // 命中 2 次
        assertThat(ingest(deviceCode, "temperature", 80, base).isAlertTriggered()).isFalse();
        assertThat(ingest(deviceCode, "temperature", 81, base.plusSeconds(1)).isAlertTriggered()).isFalse();
        // 中间一次正常值 -> 重置防抖计数与首次命中时间
        assertThat(ingest(deviceCode, "temperature", 60, base.plusSeconds(2)).isAlertTriggered()).isFalse();

        // 重新累计：连续命中 3 次但持续仅 2 秒（<4 秒）不得触发
        assertThat(ingest(deviceCode, "temperature", 80, base.plusSeconds(3)).isAlertTriggered()).isFalse(); // count=1
        assertThat(ingest(deviceCode, "temperature", 80, base.plusSeconds(4)).isAlertTriggered()).isFalse(); // count=2
        assertThat(ingest(deviceCode, "temperature", 80, base.plusSeconds(5)).isAlertTriggered()).isFalse(); // count=3, elapsed=2
        assertThat(ingest(deviceCode, "temperature", 80, base.plusSeconds(6)).isAlertTriggered()).isFalse(); // count=4, elapsed=3
        // 达到持续 4 秒后才触发
        IngestResult triggered = ingest(deviceCode, "temperature", 80, base.plusSeconds(7));
        assertThat(triggered.isAlertTriggered()).isTrue();
        assertThat(triggered.getAlertEventId()).isNotNull();

        long alertCount = alertEventMapper.selectCount(new LambdaQueryWrapper<AlertEvent>().eq(AlertEvent::getRuleId, ruleId));
        assertThat(alertCount).isEqualTo(1L);
        assertThat(deviceStatus(deviceId)).isEqualTo("FAULT");

        // 手动关闭告警 -> 设备由 FAULT 恢复 ONLINE
        closeAlert(triggered.getAlertEventId());
        assertThat(deviceStatus(deviceId)).isEqualTo("ONLINE");

        // 告警触发/关闭后防抖状态已重置：仅再命中 1 次不得立即触发
        IngestResult afterClose = ingest(deviceCode, "temperature", 80, base.plusSeconds(8));
        assertThat(afterClose.isAlertTriggered()).isFalse();
    }

    // ------------------------------------------------------------------ 4. 运算符、规则启停/删除与规则校验

    @Test
    void operatorsBetweenOutLtLte_andRuleToggleDelete_andRuleValidation() throws Exception {
        // --- BETWEEN_OUT：低于下限或高于上限越限，区间内（含边界）正常 ---
        long devA = createDevice("PUMP");
        String codeA = device(devA).getDeviceCode();
        Map<String, Object> betweenRule = ruleBody(devA, "temperature", "BETWEEN_OUT", 10, "WARNING", 1);
        betweenRule.put("thresholdSecondary", 50);
        createRule(betweenRule);
        LocalDateTime t = LocalDateTime.now().minusMinutes(2);

        assertThat(ingest(codeA, "temperature", 30, t).isAlertTriggered()).isFalse();
        assertThat(ingest(codeA, "temperature", 10, t.plusSeconds(1)).isAlertTriggered()).isFalse(); // 等于下限正常
        assertThat(ingest(codeA, "temperature", 50, t.plusSeconds(2)).isAlertTriggered()).isFalse(); // 等于上限正常
        IngestResult lowHit = ingest(codeA, "temperature", 5, t.plusSeconds(3));
        assertThat(lowHit.isAlertTriggered()).isTrue();
        closeAlert(lowHit.getAlertEventId());
        IngestResult highHit = ingest(codeA, "temperature", 55, t.plusSeconds(4));
        assertThat(highHit.isAlertTriggered()).isTrue();
        closeAlert(highHit.getAlertEventId());

        // --- LT：严格小于 ---
        long devB = createDevice("PUMP");
        String codeB = device(devB).getDeviceCode();
        createRule(ruleBody(devB, "temperature", "LT", 20, "WARNING", 1));
        assertThat(ingest(codeB, "temperature", 25, t).isAlertTriggered()).isFalse();
        assertThat(ingest(codeB, "temperature", 20, t.plusSeconds(1)).isAlertTriggered()).isFalse();
        IngestResult ltHit = ingest(codeB, "temperature", 15, t.plusSeconds(2));
        assertThat(ltHit.isAlertTriggered()).isTrue();
        closeAlert(ltHit.getAlertEventId());

        // --- LTE：小于等于（边界值即触发） ---
        long devC = createDevice("PUMP");
        String codeC = device(devC).getDeviceCode();
        createRule(ruleBody(devC, "temperature", "LTE", 20, "WARNING", 1));
        assertThat(ingest(codeC, "temperature", 25, t).isAlertTriggered()).isFalse();
        IngestResult lteHit = ingest(codeC, "temperature", 20, t.plusSeconds(1));
        assertThat(lteHit.isAlertTriggered()).isTrue();
        closeAlert(lteHit.getAlertEventId());

        // --- 规则启停与删除 ---
        long devD = createDevice("PUMP");
        String codeD = device(devD).getDeviceCode();
        long ruleD = createRule(ruleBody(devD, "temperature", "GT", 50, "WARNING", 1));
        mockMvc.perform(patch("/api/alert-rules/" + ruleD + "/toggle")
                        .param("enabled", "0")
                        .header("Authorization", bearer("ENGINEER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(0));
        assertThat(ingest(codeD, "temperature", 80, t).isAlertTriggered()).isFalse(); // 规则停用不触发

        mockMvc.perform(patch("/api/alert-rules/" + ruleD + "/toggle")
                        .param("enabled", "1")
                        .header("Authorization", bearer("ENGINEER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(1));
        IngestResult toggleHit = ingest(codeD, "temperature", 81, t.plusSeconds(1));
        assertThat(toggleHit.isAlertTriggered()).isTrue();
        closeAlert(toggleHit.getAlertEventId());

        mockMvc.perform(request(HttpMethod.DELETE, "/api/alert-rules/" + ruleD)
                        .header("Authorization", bearer("ENGINEER")))
                .andExpect(status().isOk());
        assertThat(ingest(codeD, "temperature", 82, t.plusSeconds(2)).isAlertTriggered()).isFalse(); // 规则删除后不再触发

        // --- 规则参数校验 ---
        String engineer = bearer("ENGINEER");
        // BETWEEN_OUT 缺次阈值
        mockMvc.perform(post("/api/alert-rules").header("Authorization", engineer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "ruleName", "缺少次阈值", "metricCode", "temperature",
                                "operatorType", "BETWEEN_OUT", "thresholdValue", 10))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
        // BETWEEN_OUT 次阈值不大于主阈值
        mockMvc.perform(post("/api/alert-rules").header("Authorization", engineer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "ruleName", "次阈值倒置", "metricCode", "temperature",
                                "operatorType", "BETWEEN_OUT", "thresholdValue", 10, "thresholdSecondary", 5))))
                .andExpect(status().isBadRequest());
        // 不支持的运算符
        mockMvc.perform(post("/api/alert-rules").header("Authorization", engineer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "ruleName", "非法运算符", "metricCode", "temperature",
                                "operatorType", "EQ", "thresholdValue", 10))))
                .andExpect(status().isBadRequest());
        // 不支持的告警级别
        mockMvc.perform(post("/api/alert-rules").header("Authorization", engineer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "ruleName", "非法级别", "metricCode", "temperature",
                                "operatorType", "GT", "thresholdValue", 10, "severity", "FATAL"))))
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------ 5. 超时升级

    @Test
    void overdueOpenAlertEscalatesToCritical() throws Exception {
        long deviceId = createDevice("PUMP");
        String deviceCode = device(deviceId).getDeviceCode();
        Map<String, Object> rule = ruleBody(deviceId, "temperature", "GT", 50, "WARNING", 1);
        rule.put("escalateAfterMin", 1);
        createRule(rule);

        IngestResult triggered = ingest(deviceCode, "temperature", 60, LocalDateTime.now().minusMinutes(1));
        assertThat(triggered.isAlertTriggered()).isTrue();
        long alertId = triggered.getAlertEventId();
        assertThat(alertEventMapper.selectById(alertId).getStatus()).isEqualTo("OPEN");

        // 将告警创建时间回拨 5 分钟，模拟超时未确认
        AlertEvent alert = alertEventMapper.selectById(alertId);
        alert.setCreatedAt(LocalDateTime.now().minusMinutes(5));
        alertEventMapper.updateById(alert);

        int escalated = alertEventService.escalateOverdueAlerts();
        assertThat(escalated).isGreaterThanOrEqualTo(1);

        AlertEvent after = alertEventMapper.selectById(alertId);
        assertThat(after.getStatus()).isEqualTo("ESCALATED");
        assertThat(after.getSeverity()).isEqualTo("CRITICAL");
        assertThat(after.getEscalatedAt()).isNotNull();
    }

    // ------------------------------------------------------------------ 6. 工单校验、取消重派、返工与终态

    @Test
    void orderValidationCancelRebindReworkAndTerminalGuards() throws Exception {
        long deviceId = createDevice("PUMP");
        String deviceCode = device(deviceId).getDeviceCode();
        createRule(ruleBody(deviceId, "temperature", "GT", 50, "CRITICAL", 1));

        IngestResult triggered = ingest(deviceCode, "temperature", 80, LocalDateTime.now().minusMinutes(1));
        assertThat(triggered.isAlertTriggered()).isTrue();
        long alertId = triggered.getAlertEventId();
        assertThat(deviceStatus(deviceId)).isEqualTo("FAULT");

        // 1) 不指定维修员转单 -> PENDING，告警绑定工单并自动确认
        MvcResult conv1 = mockMvc.perform(post("/api/alerts/" + alertId + "/convert-order")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"remark\":\"先转单待派\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andReturn();
        long order1 = dataOf(conv1).path("id").asLong();
        AlertEvent linked = alertEventMapper.selectById(alertId);
        assertThat(linked.getMaintenanceOrderId()).isEqualTo(order1);
        assertThat(linked.getStatus()).isEqualTo("ACKNOWLEDGED");

        // 2) 直接用工单接口对已绑定告警重复建单 -> 409
        mockMvc.perform(post("/api/maintenance-orders")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "deviceId", deviceId, "alertEventId", alertId, "title", "重复告警建单"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409));

        // 3) PENDING -> ASSIGNED 缺 assigneeId -> 400
        mockMvc.perform(patch("/api/maintenance-orders/" + order1 + "/status")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"ASSIGNED\"}"))
                .andExpect(status().isBadRequest());
        // 4) PENDING -> COMPLETED 非法流转 -> 400
        mockMvc.perform(patch("/api/maintenance-orders/" + order1 + "/status")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"COMPLETED\",\"faultReason\":\"x\",\"resolutionSteps\":\"y\"}"))
                .andExpect(status().isBadRequest());

        // 5) 取消 PENDING 工单 -> CANCELLED，告警解除绑定
        mockMvc.perform(patch("/api/maintenance-orders/" + order1 + "/status")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"CANCELLED\",\"remark\":\"误派取消\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
        assertThat(alertEventMapper.selectById(alertId).getMaintenanceOrderId()).isNull();

        // 6) CANCELLED 终态不可再流转
        mockMvc.perform(patch("/api/maintenance-orders/" + order1 + "/status")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"ASSIGNED\",\"assigneeId\":3}"))
                .andExpect(status().isBadRequest());

        // 7) 取消后告警可重新转派（生成新工单并重新绑定）
        MvcResult conv2 = mockMvc.perform(post("/api/alerts/" + alertId + "/convert-order")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":3,\"remark\":\"重新派单\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ASSIGNED"))
                .andReturn();
        long order2 = dataOf(conv2).path("id").asLong();
        assertThat(alertEventMapper.selectById(alertId).getMaintenanceOrderId()).isEqualTo(order2);

        // 8) 已重新绑定，再次转单仍 409
        mockMvc.perform(post("/api/alerts/" + alertId + "/convert-order")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"assigneeId\":3}"))
                .andExpect(status().isConflict());

        // 9) 接单 -> MAINTENANCE；缺字段完工 -> 400；正常完工 -> COMPLETED
        mockMvc.perform(patch("/api/maintenance-orders/" + order2 + "/status")
                        .header("Authorization", bearer("TECHNICIAN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"IN_PROGRESS\",\"remark\":\"开始维修\"}"))
                .andExpect(status().isOk());
        assertThat(deviceStatus(deviceId)).isEqualTo("MAINTENANCE");

        mockMvc.perform(patch("/api/maintenance-orders/" + order2 + "/status")
                        .header("Authorization", bearer("TECHNICIAN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"COMPLETED\",\"faultReason\":\"\",\"resolutionSteps\":\"\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(patch("/api/maintenance-orders/" + order2 + "/status")
                        .header("Authorization", bearer("TECHNICIAN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "targetStatus", "COMPLETED",
                                "faultReason", "轴承磨损",
                                "resolutionSteps", "更换轴承并试机",
                                "spareParts", "轴承×1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));

        // 10) 验收不合格退回返工 -> IN_PROGRESS，清理上次完工信息，设备回到 MAINTENANCE
        mockMvc.perform(patch("/api/maintenance-orders/" + order2 + "/status")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"IN_PROGRESS\",\"remark\":\"复测仍有异响，退回返工\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("IN_PROGRESS"));
        MaintenanceOrder rework = maintenanceOrderMapper.selectById(order2);
        assertThat(rework.getCompletedAt()).isNull();
        assertThat(rework.getRepairMinutes()).isNull();
        assertThat(deviceStatus(deviceId)).isEqualTo("MAINTENANCE");

        // 11) 返工后再次完工并验收关闭 -> 告警 CLOSED，设备 ONLINE
        mockMvc.perform(patch("/api/maintenance-orders/" + order2 + "/status")
                        .header("Authorization", bearer("TECHNICIAN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "targetStatus", "COMPLETED",
                                "faultReason", "轴承磨损伴联轴器偏心",
                                "resolutionSteps", "更换轴承并校正联轴器同轴度",
                                "spareParts", "轴承×1, 联轴器弹性垫×2"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"));

        mockMvc.perform(patch("/api/maintenance-orders/" + order2 + "/status")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"CLOSED\",\"remark\":\"返工后复测合格，验收关闭\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));
        assertThat(alertEventMapper.selectById(alertId).getStatus()).isEqualTo("CLOSED");
        assertThat(deviceStatus(deviceId)).isEqualTo("ONLINE");

        // 12) CLOSED 终态不可再流转
        mockMvc.perform(patch("/api/maintenance-orders/" + order2 + "/status")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"IN_PROGRESS\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(patch("/api/maintenance-orders/" + order2 + "/status")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetStatus\":\"CANCELLED\"}"))
                .andExpect(status().isBadRequest());

        // 13) 告警与工单设备不一致校验 -> 400
        long otherDevice = createDevice("PUMP");
        mockMvc.perform(post("/api/maintenance-orders")
                        .header("Authorization", bearer("ENGINEER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "deviceId", otherDevice, "alertEventId", alertId, "title", "设备不匹配校验"))))
                .andExpect(status().isBadRequest());
    }
}
