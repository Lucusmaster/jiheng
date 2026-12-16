package com.iiot.pm.modules.alert.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iiot.pm.config.TelemetryWebSocketHandler;
import com.iiot.pm.modules.alert.entity.AlertEvent;
import com.iiot.pm.modules.alert.entity.AlertRule;
import com.iiot.pm.modules.alert.mapper.AlertEventMapper;
import com.iiot.pm.modules.device.entity.Device;
import com.iiot.pm.modules.device.service.DeviceService;
import com.iiot.pm.modules.telemetry.entity.TelemetryRecord;
import com.iiot.pm.modules.telemetry.store.TelemetryStateStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

@Slf4j
@Service
@RequiredArgsConstructor
public class AlertEngineService {

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final AlertRuleService alertRuleService;
    private final AlertEventMapper alertEventMapper;
    private final TelemetryStateStore stateStore;
    private final DeviceService deviceService;
    private final TelemetryWebSocketHandler webSocketHandler;

    public AlertEvent evaluate(Device device, TelemetryRecord record) {
        List<AlertRule> rules = alertRuleService.findMatchingEnabledRules(
                device.getId(), device.getDeviceType(), record.getMetricCode());
        AlertEvent firstTriggered = null;

        for (AlertRule rule : rules) {
            boolean breached = isBreached(record.getMetricValue(), rule);
            if (!breached) {
                stateStore.resetDebounce(rule.getId(), device.getId());
                continue;
            }

            TelemetryStateStore.DebounceState debounce =
                    stateStore.incrementDebounce(rule.getId(), device.getId(), record.getCollectedAt());
            long elapsedSeconds = Math.max(0,
                    Duration.between(debounce.getFirstHitAt(), record.getCollectedAt()).getSeconds());

            int requiredCount = rule.getConsecutiveCount() == null ? 1 : rule.getConsecutiveCount();
            int requiredDuration = rule.getDurationSeconds() == null ? 0 : rule.getDurationSeconds();
            if (debounce.getHitCount() < requiredCount || elapsedSeconds < requiredDuration) {
                continue;
            }

            // Suppress duplicate active alerts for the same (ruleId, deviceId)
            long activeCount = alertEventMapper.selectCount(new LambdaQueryWrapper<AlertEvent>()
                    .eq(AlertEvent::getRuleId, rule.getId())
                    .eq(AlertEvent::getDeviceId, device.getId())
                    .in(AlertEvent::getStatus, List.of("OPEN", "ACKNOWLEDGED", "ESCALATED")));
            if (activeCount > 0) {
                // 已有活跃告警时清理防抖累计，告警关闭后的下一次越限必须重新满足连续命中/持续时长
                stateStore.resetDebounce(rule.getId(), device.getId());
                continue;
            }

            LocalDateTime now = LocalDateTime.now();
            long alertLatencyMs = Math.max(0, Duration.between(record.getCollectedAt(), now).toMillis());

            AlertEvent event = new AlertEvent();
            event.setAlertNo("ALT-" + now.format(NO_FMT) + "-" + ThreadLocalRandom.current().nextInt(1000, 9999));
            event.setRuleId(rule.getId());
            event.setDeviceId(device.getId());
            event.setMetricCode(record.getMetricCode());
            event.setTriggerValue(record.getMetricValue());
            event.setThresholdValue(rule.getThresholdValue());
            event.setSeverity(rule.getSeverity());
            event.setStatus("OPEN");
            event.setTriggerReason(String.format("规则[%s]连续命中 %d 次（持续 %ds），当前值 %s %s 阈值 %s",
                    rule.getRuleName(), debounce.getHitCount(), elapsedSeconds,
                    record.getMetricValue().stripTrailingZeros().toPlainString(),
                    rule.getOperatorType(),
                    rule.getThresholdValue().stripTrailingZeros().toPlainString()));
            event.setTriggeredAt(record.getCollectedAt());
            event.setAlertLatencyMs(alertLatencyMs);
            event.setCreatedAt(now);
            event.setUpdatedAt(now);
            alertEventMapper.insert(event);
            // 告警已落地，重置防抖累计，防止下次越限仅凭一次命中就重复触发
            stateStore.resetDebounce(rule.getId(), device.getId());

            if ("CRITICAL".equals(rule.getSeverity()) && !"MAINTENANCE".equals(device.getOnlineStatus())) {
                deviceService.updateOnlineStatus(device, "FAULT", "触发严重告警: " + event.getAlertNo(), null);
            }

            webSocketHandler.broadcast("ALERT", Map.of(
                    "alertId", event.getId(),
                    "alertNo", event.getAlertNo(),
                    "deviceId", device.getId(),
                    "deviceCode", device.getDeviceCode(),
                    "deviceName", device.getDeviceName(),
                    "metricCode", event.getMetricCode(),
                    "triggerValue", event.getTriggerValue(),
                    "severity", event.getSeverity(),
                    "triggerReason", event.getTriggerReason(),
                    "alertLatencyMs", alertLatencyMs
            ));

            if (firstTriggered == null) {
                firstTriggered = event;
            }
        }
        return firstTriggered;
    }

    private boolean isBreached(BigDecimal value, AlertRule rule) {
        if (value == null || rule.getThresholdValue() == null || rule.getOperatorType() == null) {
            return false;
        }
        int cmp = value.compareTo(rule.getThresholdValue());
        return switch (rule.getOperatorType().toUpperCase()) {
            case "GT" -> cmp > 0;
            case "GTE" -> cmp >= 0;
            case "LT" -> cmp < 0;
            case "LTE" -> cmp <= 0;
            case "BETWEEN_OUT" -> rule.getThresholdSecondary() != null
                    && (value.compareTo(rule.getThresholdValue()) < 0
                    || value.compareTo(rule.getThresholdSecondary()) > 0);
            default -> false;
        };
    }
}
