package com.iiot.pm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iiot.pm.modules.device.entity.Device;
import com.iiot.pm.modules.device.entity.DeviceStatusHistory;
import com.iiot.pm.modules.device.mapper.DeviceMapper;
import com.iiot.pm.modules.device.mapper.DeviceStatusHistoryMapper;
import com.iiot.pm.modules.maintenance.entity.MaintenanceOrder;
import com.iiot.pm.modules.maintenance.mapper.MaintenanceOrderMapper;
import com.iiot.pm.modules.prediction.entity.ModelPrediction;
import com.iiot.pm.modules.prediction.mapper.ModelPredictionMapper;
import com.iiot.pm.modules.telemetry.entity.TelemetryRecord;
import com.iiot.pm.modules.telemetry.mapper.TelemetryRecordMapper;
import org.junit.jupiter.api.Test;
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
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 预测与报表模块独立集成测试。
 * <ul>
 *   <li>使用独立 H2 内存库，不依赖 {@link IiotPlatformIntegrationTest} 的 @Order 状态链；</li>
 *   <li>覆盖窗口取样、可解释因子、复核校验、对照评测可复现性，以及报表 MTTR/可用率与窗口裁剪。</li>
 * </ul>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:iiot_pm_prediction_report_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PredictionReportIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TelemetryRecordMapper telemetryRecordMapper;

    @Autowired
    private MaintenanceOrderMapper maintenanceOrderMapper;

    @Autowired
    private DeviceMapper deviceMapper;

    @Autowired
    private DeviceStatusHistoryMapper statusHistoryMapper;

    @Autowired
    private ModelPredictionMapper predictionMapper;

    private String loginAndGetToken(String username) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "username", username,
                                "password", "IiotDemo@2026"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString())
                .path("data").path("token").asText();
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }

    @Test
    void predictionEvaluationSamplesLatestWindowRecordsAndReturnsExplainableFactors() throws Exception {
        String engineerToken = loginAndGetToken("engineer");

        // 窗口内写入 130 条温度记录：前 129 条为 50~59℃，最后一条为 92℃。
        // 正确实现应取「最近 120 条」，latestValue 必须是 92.0；旧实现按升序 LIMIT 会取到最早的 120 条。
        LocalDateTime lastCollectedAt = LocalDateTime.now().minusSeconds(2);
        for (int i = 0; i < 130; i++) {
            TelemetryRecord record = new TelemetryRecord();
            record.setMsgId("pred-window-" + i + "-" + UUID.randomUUID());
            record.setDeviceId(5L);
            record.setDeviceCode("M-07");
            record.setMetricCode("temperature");
            record.setMetricValue(BigDecimal.valueOf(i == 129 ? 92.0 : 50.0 + (i % 10)));
            record.setUnit("℃");
            record.setCollectedAt(lastCollectedAt.minusSeconds((129L - i) * 10L));
            record.setReceivedAt(LocalDateTime.now());
            record.setIngestDelayMs(0L);
            record.setIsOutOfOrder(0);
            record.setQualityStatus("VALID");
            record.setRawPayload("{}");
            telemetryRecordMapper.insert(record);
        }

        MvcResult result = mockMvc.perform(post("/api/predictions/5/evaluate")
                        .param("windowMinutes", "300")
                        .header("Authorization", bearer(engineerToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.algorithmVersion").isNotEmpty())
                .andExpect(jsonPath("$.data.riskScore").isNumber())
                .andExpect(jsonPath("$.data.reviewStatus").value("UNREVIEWED"))
                .andExpect(jsonPath("$.data.recommendation").value(org.hamcrest.Matchers.containsString("人工复核")))
                .andExpect(jsonPath("$.data.explainableFactors").isString())
                .andReturn();

        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
        double riskScore = data.path("riskScore").asDouble();
        assertThat(riskScore).isBetween(0.0, 100.0);
        assertThat(data.path("riskLevel").asText()).isIn("LOW", "MEDIUM", "HIGH");

        JsonNode explainable = objectMapper.readTree(data.path("explainableFactors").asText());
        assertThat(explainable.path("disclaimer").asText()).contains("不替代人工诊断");
        assertThat(explainable.path("scoreBreakdown").path("zScoreDeviation").isNumber()).isTrue();
        assertThat(explainable.path("scoreBreakdown").path("trendSlope").isNumber()).isTrue();
        assertThat(explainable.path("scoreBreakdown").path("proximityAndAlerts").isNumber()).isTrue();

        JsonNode temperatureFactor = null;
        for (JsonNode factor : explainable.path("metricFactors")) {
            if ("temperature".equals(factor.path("metricCode").asText())) {
                temperatureFactor = factor;
            }
        }
        assertThat(temperatureFactor).isNotNull();
        assertThat(temperatureFactor.path("sampleCount").asInt()).isEqualTo(120);
        assertThat(temperatureFactor.path("latestValue").asDouble()).isEqualTo(92.0);
        assertThat(temperatureFactor.path("status").asText()).isEqualTo("EXCEEDED");
    }

    @Test
    void predictionEndpointsRespectRoleMatrix() throws Exception {
        String technicianToken = loginAndGetToken("technician");
        String supervisorToken = loginAndGetToken("supervisor");
        String engineerToken = loginAndGetToken("engineer");
        String adminToken = loginAndGetToken("admin");

        mockMvc.perform(get("/api/predictions"))
                .andExpect(status().isUnauthorized());

        // 只读列表：维修员可查看
        mockMvc.perform(get("/api/predictions")
                        .header("Authorization", bearer(technicianToken)))
                .andExpect(status().isOk());

        // 评估与复核仅 ADMIN/ENGINEER
        mockMvc.perform(post("/api/predictions/5/evaluate")
                        .header("Authorization", bearer(technicianToken)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/predictions/5/evaluate")
                        .header("Authorization", bearer(supervisorToken)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/predictions/evaluate-all")
                        .header("Authorization", bearer(technicianToken)))
                .andExpect(status().isForbidden());

        String reviewBody = objectMapper.writeValueAsString(Map.of("reviewStatus", "CONFIRMED"));
        mockMvc.perform(post("/api/predictions/1/review")
                        .header("Authorization", bearer(technicianToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reviewBody))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/predictions/1/review")
                        .header("Authorization", bearer(supervisorToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reviewBody))
                .andExpect(status().isForbidden());

        // 独立对照评测允许 ADMIN/ENGINEER/SUPERVISOR，维修员越权 403
        mockMvc.perform(post("/api/predictions/benchmark-eval")
                        .param("seed", "20260401")
                        .header("Authorization", bearer(technicianToken)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/predictions/benchmark-eval")
                        .param("seed", "20260401")
                        .header("Authorization", bearer(supervisorToken)))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/predictions/benchmark-eval")
                        .param("seed", "20260401")
                        .header("Authorization", bearer(adminToken)))
                .andExpect(status().isOk());

        // 工程师评估设备并复核自己生成的预测记录
        MvcResult eval = mockMvc.perform(post("/api/predictions/2/evaluate")
                        .param("windowMinutes", "15")
                        .header("Authorization", bearer(engineerToken)))
                .andExpect(status().isOk())
                .andReturn();
        long predictionId = objectMapper.readTree(eval.getResponse().getContentAsString())
                .path("data").path("id").asLong();
        mockMvc.perform(post("/api/predictions/" + predictionId + "/review")
                        .header("Authorization", bearer(engineerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reviewBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reviewStatus").value("CONFIRMED"));
    }

    @Test
    void predictionReviewRejectsInvalidStatusAndUnknownPrediction() throws Exception {
        String engineerToken = loginAndGetToken("engineer");

        MvcResult eval = mockMvc.perform(post("/api/predictions/4/evaluate")
                        .param("windowMinutes", "30")
                        .header("Authorization", bearer(engineerToken)))
                .andExpect(status().isOk())
                .andReturn();
        long predictionId = objectMapper.readTree(eval.getResponse().getContentAsString())
                .path("data").path("id").asLong();

        mockMvc.perform(post("/api/predictions/" + predictionId + "/review")
                        .header("Authorization", bearer(engineerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reviewStatus", "APPROVED"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));

        ModelPrediction unchanged = predictionMapper.selectById(predictionId);
        assertThat(unchanged.getReviewStatus()).isEqualTo("UNREVIEWED");
        assertThat(unchanged.getReviewedBy()).isNull();

        mockMvc.perform(post("/api/predictions/999999/review")
                        .header("Authorization", bearer(engineerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reviewStatus", "CONFIRMED"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));

        mockMvc.perform(post("/api/predictions/" + predictionId + "/review")
                        .header("Authorization", bearer(engineerToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("reviewStatus", "DISMISSED"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reviewStatus").value("DISMISSED"))
                .andExpect(jsonPath("$.data.reviewedBy").isNumber())
                .andExpect(jsonPath("$.data.reviewedAt").isNotEmpty());

        ModelPrediction reviewed = predictionMapper.selectById(predictionId);
        assertThat(reviewed.getReviewStatus()).isEqualTo("DISMISSED");
        assertThat(reviewed.getReviewedBy()).isNotNull();
        assertThat(reviewed.getReviewedAt()).isNotNull();
    }

    @Test
    void benchmarkEvaluationIsReproducibleAndReflectsRequestedThresholds() throws Exception {
        String supervisorToken = loginAndGetToken("supervisor");

        MvcResult run1 = mockMvc.perform(post("/api/predictions/benchmark-eval")
                        .param("seed", "20260401")
                        .header("Authorization", bearer(supervisorToken)))
                .andExpect(status().isOk())
                .andReturn();
        MvcResult run2 = mockMvc.perform(post("/api/predictions/benchmark-eval")
                        .param("seed", "20260401")
                        .header("Authorization", bearer(supervisorToken)))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode d1 = objectMapper.readTree(run1.getResponse().getContentAsString()).path("data");
        JsonNode d2 = objectMapper.readTree(run2.getResponse().getContentAsString()).path("data");

        assertThat(d1.path("segments")).isEqualTo(d2.path("segments"));
        assertThat(d1.path("showcaseCurve")).isEqualTo(d2.path("showcaseCurve"));
        assertThat(d1.path("baseline").path("totalFaults").asInt()).isEqualTo(5);
        assertThat(d1.path("baseline").path("totalFaults").asInt())
                .isEqualTo(d1.path("trendModel").path("totalFaults").asInt());
        assertThat(d1.path("trendModel").path("detected").asInt()).isEqualTo(5);
        assertThat(d1.path("trendModel").path("falsePositives").asInt()).isZero();
        assertThat(d1.path("trendModel").path("medianLeadGainOverBaselineSec").asDouble()).isGreaterThan(0.0);
        assertThat(d1.path("methodologyNote").asText()).isNotBlank();
        assertThat(d1.path("showcaseCurve").size()).isGreaterThan(0);

        MvcResult custom = mockMvc.perform(post("/api/predictions/benchmark-eval")
                        .param("seed", "42")
                        .param("fixedTempThreshold", "90.0")
                        .param("riskScoreThreshold", "80.0")
                        .header("Authorization", bearer(supervisorToken)))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode customData = objectMapper.readTree(custom.getResponse().getContentAsString()).path("data");
        assertThat(customData.path("seed").asLong()).isEqualTo(42L);
        assertThat(customData.path("fixedTempThreshold").asDouble()).isEqualTo(90.0);
        assertThat(customData.path("riskScoreThreshold").asDouble()).isEqualTo(80.0);
    }

    @Test
    void healthReportComputesMttrAvailabilityAndOngoingDowntimeFromStatusHistory() throws Exception {
        String supervisorToken = loginAndGetToken("supervisor");
        LocalDateTime now = LocalDateTime.now();

        // M-01 插入一张窗口内已关闭、维修耗时 30 分钟的工单
        MaintenanceOrder order = new MaintenanceOrder();
        order.setOrderNo("WO-RPT-" + UUID.randomUUID().toString().substring(0, 8));
        order.setDeviceId(1L);
        order.setTitle("报表口径测试：窗口内完工工单");
        order.setPriority("HIGH");
        order.setStatus("CLOSED");
        order.setCreatedBy(2L);
        order.setRepairMinutes(30);
        order.setCreatedAt(now.minusMinutes(10));
        order.setCompletedAt(now.minusMinutes(5));
        order.setUpdatedAt(now.minusMinutes(5));
        maintenanceOrderMapper.insert(order);

        // M-08 当前为 FAULT，状态历史显示 45 分钟前进入故障
        LocalDateTime faultStart = now.minusMinutes(45);
        Device device = deviceMapper.selectById(6L);
        device.setOnlineStatus("FAULT");
        device.setUpdatedAt(faultStart);
        deviceMapper.updateById(device);

        DeviceStatusHistory history = new DeviceStatusHistory();
        history.setDeviceId(6L);
        history.setFromStatus("ONLINE");
        history.setToStatus("FAULT");
        history.setReason("报表测试模拟故障");
        history.setOccurredAt(faultStart);
        statusHistoryMapper.insert(history);

        MvcResult result = mockMvc.perform(get("/api/reports/device-health")
                        .param("windowDays", "1")
                        .header("Authorization", bearer(supervisorToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.summary.windowDays").value(1))
                .andExpect(jsonPath("$.data.summary.totalDevices").value(6))
                .andExpect(jsonPath("$.data.summary.overallMttrMinutes").value(30.0))
                .andExpect(jsonPath("$.data.summary.completedOrders").value(1))
                .andExpect(jsonPath("$.data.metricDefinitions.availabilityRate").isNotEmpty())
                .andExpect(jsonPath("$.data.metricDefinitions.mttrMinutes").isNotEmpty())
                .andExpect(jsonPath("$.data.metricDefinitions.downtimeMinutes").isNotEmpty())
                .andExpect(jsonPath("$.data.metricDefinitions.riskScore").isNotEmpty())
                .andReturn();

        JsonNode data = objectMapper.readTree(result.getResponse().getContentAsString()).path("data");
        JsonNode devices = data.path("devices");
        assertThat(devices.size()).isEqualTo(6);

        JsonNode m01 = findDevice(devices, "M-01");
        assertThat(m01).isNotNull();
        assertThat(m01.path("downtimeMinutes").asInt()).isEqualTo(30);
        assertThat(m01.path("mttrMinutes").asDouble()).isEqualTo(30.0);
        assertThat(m01.path("availabilityRate").asDouble())
                .isCloseTo((1440.0 - 30.0) / 1440.0 * 100.0, within(0.02));

        JsonNode m08 = findDevice(devices, "M-08");
        assertThat(m08).isNotNull();
        int ongoingMinutes = m08.path("downtimeMinutes").asInt();
        assertThat(ongoingMinutes).isBetween(44, 46);
        assertThat(m08.path("availabilityRate").asDouble())
                .isCloseTo((1440.0 - ongoingMinutes) / 1440.0 * 100.0, within(0.02));
        assertThat(m08.path("onlineStatus").asText()).isEqualTo("FAULT");
    }

    @Test
    void healthReportClampsWindowAndAllowsReadRoles() throws Exception {
        mockMvc.perform(get("/api/reports/device-health"))
                .andExpect(status().isUnauthorized());

        String technicianToken = loginAndGetToken("technician");
        String engineerToken = loginAndGetToken("engineer");
        String supervisorToken = loginAndGetToken("supervisor");
        String adminToken = loginAndGetToken("admin");

        for (String token : new String[]{technicianToken, engineerToken, supervisorToken, adminToken}) {
            mockMvc.perform(get("/api/reports/device-health")
                            .header("Authorization", bearer(token)))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(get("/api/reports/device-health")
                        .param("windowDays", "0")
                        .header("Authorization", bearer(engineerToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.summary.windowDays").value(1));

        mockMvc.perform(get("/api/reports/device-health")
                        .param("windowDays", "999")
                        .header("Authorization", bearer(engineerToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.summary.windowDays").value(90))
                .andExpect(jsonPath("$.data.devices").isArray());

        mockMvc.perform(get("/api/reports/device-health")
                        .param("windowDays", "7")
                        .header("Authorization", bearer(supervisorToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.summary.windowDays").value(7))
                .andExpect(jsonPath("$.data.summary.totalDevices").value(6))
                .andExpect(jsonPath("$.data.summary.avgAvailabilityRate").isNumber())
                .andExpect(jsonPath("$.data.summary.overallMttrMinutes").isNumber())
                .andExpect(jsonPath("$.data.summary.totalAlerts").isNumber());
    }

    private JsonNode findDevice(JsonNode devices, String deviceCode) {
        for (JsonNode device : devices) {
            if (deviceCode.equals(device.path("deviceCode").asText())) {
                return device;
            }
        }
        return null;
    }
}
