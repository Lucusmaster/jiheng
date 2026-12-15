package com.iiot.pm.modules.prediction.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iiot.pm.common.exception.BusinessException;
import com.iiot.pm.config.TelemetryWebSocketHandler;
import com.iiot.pm.modules.alert.entity.AlertEvent;
import com.iiot.pm.modules.alert.mapper.AlertEventMapper;
import com.iiot.pm.modules.auth.security.SecurityUtils;
import com.iiot.pm.modules.auth.service.AuditLogService;
import com.iiot.pm.modules.device.entity.Device;
import com.iiot.pm.modules.device.entity.DeviceMetric;
import com.iiot.pm.modules.device.service.DeviceService;
import com.iiot.pm.modules.prediction.entity.ModelPrediction;
import com.iiot.pm.modules.prediction.mapper.ModelPredictionMapper;
import com.iiot.pm.modules.telemetry.entity.TelemetryRecord;
import com.iiot.pm.modules.telemetry.mapper.TelemetryRecordMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class PredictiveMaintenanceService {

    private static final String ALGO_VERSION = "zscore-slope-explainable-v1.0";

    private final DeviceService deviceService;
    private final TelemetryRecordMapper telemetryRecordMapper;
    private final AlertEventMapper alertEventMapper;
    private final ModelPredictionMapper predictionMapper;
    private final AuditLogService auditLogService;
    private final TelemetryWebSocketHandler webSocketHandler;
    private final ObjectMapper objectMapper;

    public ModelPrediction evaluateDevice(Long deviceId, int windowMinutes) {
        Device device = deviceService.getByIdOrThrow(deviceId);
        int safeWindow = Math.max(5, Math.min(windowMinutes, 1440));
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime since = now.minusMinutes(safeWindow);

        List<DeviceMetric> metrics = deviceService.listMetrics(deviceId);
        List<Map<String, Object>> factors = new ArrayList<>();

        double maxZScore = 0.0;
        double maxNormSlope = 0.0;
        double maxProximity = 0.0;
        String worstMetricName = "综合运行指标";

        for (DeviceMetric metric : metrics) {
            // 先按采集时间倒序取窗口内最近 120 条，再反转为时间正序参与趋势计算；
            // 若直接 orderByAsc + LIMIT，窗口数据量超过 120 时只会评估到最早的一批样本。
            List<TelemetryRecord> records = telemetryRecordMapper.selectList(new LambdaQueryWrapper<TelemetryRecord>()
                    .eq(TelemetryRecord::getDeviceId, deviceId)
                    .eq(TelemetryRecord::getMetricCode, metric.getMetricCode())
                    .ge(TelemetryRecord::getCollectedAt, since)
                    .orderByDesc(TelemetryRecord::getCollectedAt)
                    .orderByDesc(TelemetryRecord::getId)
                    .last("LIMIT 120"));
            Collections.reverse(records);

            if (records.isEmpty()) {
                records = telemetryRecordMapper.selectList(new LambdaQueryWrapper<TelemetryRecord>()
                        .eq(TelemetryRecord::getDeviceId, deviceId)
                        .eq(TelemetryRecord::getMetricCode, metric.getMetricCode())
                        .orderByDesc(TelemetryRecord::getCollectedAt)
                        .last("LIMIT 30"));
                Collections.reverse(records);
            }
            if (records.isEmpty()) {
                continue;
            }

            double[] values = records.stream().mapToDouble(r -> r.getMetricValue().doubleValue()).toArray();
            double latest = values[values.length - 1];
            double normalLow = metric.getNormalLow() != null ? metric.getNormalLow().doubleValue() : 0.0;
            double normalHigh = metric.getNormalHigh() != null ? metric.getNormalHigh().doubleValue() : 100.0;
            double normalSpan = Math.max(1.0, normalHigh - normalLow);
            double baselineMid = (normalLow + normalHigh) / 2.0;

            double mean = Arrays.stream(values).average().orElse(baselineMid);
            double variance = Arrays.stream(values).map(v -> Math.pow(v - mean, 2)).average().orElse(0.0);
            double std = Math.sqrt(variance);

            // Combine rolling Z-Score with normal-baseline deviation so constant high values also score high
            double rollingZ = std > 0.05 ? Math.abs(latest - mean) / std : 0.0;
            double baselineStd = Math.max(0.5, normalSpan / 4.0);
            double baselineZ = latest > normalHigh ? (latest - normalHigh) / baselineStd
                    : (latest < normalLow ? (normalLow - latest) / baselineStd : 0.0);
            double effectiveZ = Math.max(rollingZ, baselineZ * 1.4);

            double slope = computeLinearSlope(values);
            double normSlope = slope > 0 ? (slope / normalSpan) * 10.0 : 0.0;
            double proximity = Math.max(0.0, (latest - normalLow) / normalSpan);

            if (effectiveZ > maxZScore) {
                maxZScore = effectiveZ;
                worstMetricName = metric.getMetricName();
            }
            maxNormSlope = Math.max(maxNormSlope, normSlope);
            maxProximity = Math.max(maxProximity, proximity);

            factors.add(Map.of(
                    "metricCode", metric.getMetricCode(),
                    "metricName", metric.getMetricName(),
                    "unit", metric.getUnit(),
                    "sampleCount", values.length,
                    "latestValue", round2(latest),
                    "windowMean", round2(mean),
                    "zScore", round2(effectiveZ),
                    "trendSlope", round4(slope),
                    "normalRange", round2(normalLow) + " ~ " + round2(normalHigh),
                    "status", latest > normalHigh ? "EXCEEDED" : (proximity > 0.85 ? "NEAR_LIMIT" : "NORMAL")
            ));
        }

        long recentAlerts24h = alertEventMapper.selectCount(new LambdaQueryWrapper<AlertEvent>()
                .eq(AlertEvent::getDeviceId, deviceId)
                .ge(AlertEvent::getTriggeredAt, now.minusHours(24)));

        // Weighted transparent scoring (0~100): Anomaly 45 + Trend 35 + Proximity & Alert Frequency 20
        double zComponent = Math.min(45.0, (maxZScore / 3.5) * 45.0);
        double slopeComponent = Math.min(35.0, maxNormSlope * 35.0);
        double contextComponent = Math.min(20.0,
                Math.max(0.0, (maxProximity - 0.6) * 20.0) + Math.min(12.0, recentAlerts24h * 4.0));

        double totalScore = Math.min(100.0, Math.max(0.0, zComponent + slopeComponent + contextComponent));
        String riskLevel = totalScore >= 70.0 ? "HIGH" : (totalScore >= 40.0 ? "MEDIUM" : "LOW");

        String recommendation = switch (riskLevel) {
            case "HIGH" -> String.format("【辅助建议，需人工复核】设备[%s] %s 偏离度/上升趋势显著（风险分 %.1f，近24h告警 %d 次），建议工程师尽快安排停机点检或创建预防性维修工单。",
                    device.getDeviceCode(), worstMetricName, totalScore, recentAlerts24h);
            case "MEDIUM" -> String.format("【辅助建议，需人工复核】设备[%s] %s 出现轻度劣化趋势（风险分 %.1f），建议缩短巡检周期并持续观察实时曲线。",
                    device.getDeviceCode(), worstMetricName, totalScore);
            default -> String.format("【辅助建议，需人工复核】设备[%s]当前指标处于稳定区间（风险分 %.1f），按既定周期（%d 天）执行常规维保即可。",
                    device.getDeviceCode(), totalScore, device.getMaintenanceCycleDays());
        };

        Map<String, Object> explainable = new LinkedHashMap<>();
        explainable.put("disclaimer", "预测结果仅作为维护辅助决策依据，不替代人工诊断，请由设备工程师复核确认。");
        explainable.put("scoreBreakdown", Map.of(
                "zScoreDeviation", round2(zComponent),
                "trendSlope", round2(slopeComponent),
                "proximityAndAlerts", round2(contextComponent)
        ));
        explainable.put("recentAlerts24h", recentAlerts24h);
        explainable.put("metricFactors", factors);

        ModelPrediction prediction = new ModelPrediction();
        prediction.setDeviceId(deviceId);
        prediction.setAlgorithmVersion(ALGO_VERSION);
        prediction.setRiskScore(BigDecimal.valueOf(totalScore).setScale(2, RoundingMode.HALF_UP));
        prediction.setRiskLevel(riskLevel);
        prediction.setWindowMinutes(safeWindow);
        try {
            prediction.setExplainableFactors(objectMapper.writeValueAsString(explainable));
        } catch (Exception e) {
            prediction.setExplainableFactors("{}");
        }
        prediction.setRecommendation(recommendation);
        prediction.setReviewStatus("UNREVIEWED");
        prediction.setPredictedAt(now);
        predictionMapper.insert(prediction);

        webSocketHandler.broadcast("PREDICTION", Map.of(
                "predictionId", prediction.getId(),
                "deviceId", deviceId,
                "deviceCode", device.getDeviceCode(),
                "riskScore", prediction.getRiskScore(),
                "riskLevel", prediction.getRiskLevel()
        ));
        return prediction;
    }

    public List<ModelPrediction> evaluateAllDevices(int windowMinutes) {
        return deviceService.listAllDevices().stream()
                .map(d -> evaluateDevice(d.getId(), windowMinutes))
                .toList();
    }

    public List<ModelPrediction> listLatestPredictions(Long deviceId) {
        LambdaQueryWrapper<ModelPrediction> qw = new LambdaQueryWrapper<ModelPrediction>()
                .eq(deviceId != null, ModelPrediction::getDeviceId, deviceId)
                .orderByDesc(ModelPrediction::getPredictedAt)
                .orderByDesc(ModelPrediction::getId)
                .last("LIMIT 30");
        return predictionMapper.selectList(qw);
    }

    public ModelPrediction reviewPrediction(Long id, String reviewStatus) {
        ModelPrediction prediction = predictionMapper.selectById(id);
        if (prediction == null) {
            throw new BusinessException(404, "预测记录不存在");
        }
        String normalized = reviewStatus == null ? "" : reviewStatus.toUpperCase();
        if (!Set.of("CONFIRMED", "DISMISSED").contains(normalized)) {
            throw new BusinessException("复核状态仅支持 CONFIRMED 或 DISMISSED");
        }
        prediction.setReviewStatus(normalized);
        prediction.setReviewedBy(SecurityUtils.getCurrentUserId());
        prediction.setReviewedAt(LocalDateTime.now());
        predictionMapper.updateById(prediction);
        auditLogService.record("PREDICTION", "REVIEW_" + normalized, "POST", "/api/predictions/" + id + "/review",
                "人工复核预测记录 #" + id + " -> " + normalized);
        return prediction;
    }

    private double computeLinearSlope(double[] y) {
        int n = y.length;
        if (n < 2) return 0.0;
        double sumX = 0, sumY = 0, sumXY = 0, sumX2 = 0;
        for (int i = 0; i < n; i++) {
            sumX += i;
            sumY += y[i];
            sumXY += i * y[i];
            sumX2 += (double) i * i;
        }
        double denom = n * sumX2 - sumX * sumX;
        return denom == 0 ? 0.0 : (n * sumXY - sumX * sumY) / denom;
    }

    private double round2(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    private double round4(double v) {
        return BigDecimal.valueOf(v).setScale(4, RoundingMode.HALF_UP).doubleValue();
    }
}
