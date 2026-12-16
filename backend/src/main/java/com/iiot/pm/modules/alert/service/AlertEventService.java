package com.iiot.pm.modules.alert.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.iiot.pm.common.api.PageResult;
import com.iiot.pm.common.exception.BusinessException;
import com.iiot.pm.config.TelemetryWebSocketHandler;
import com.iiot.pm.modules.alert.entity.AlertEvent;
import com.iiot.pm.modules.alert.entity.AlertRule;
import com.iiot.pm.modules.alert.mapper.AlertEventMapper;
import com.iiot.pm.modules.alert.mapper.AlertRuleMapper;
import com.iiot.pm.modules.auth.security.SecurityUtils;
import com.iiot.pm.modules.auth.service.AuditLogService;
import com.iiot.pm.modules.device.entity.Device;
import com.iiot.pm.modules.device.service.DeviceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class AlertEventService {

    private static final List<String> ACTIVE_STATUSES = List.of("OPEN", "ACKNOWLEDGED", "ESCALATED");
    private static final List<String> ACKNOWLEDGEABLE_STATUSES = List.of("OPEN", "ESCALATED");

    private final AlertEventMapper alertEventMapper;
    private final AlertRuleMapper alertRuleMapper;
    private final DeviceService deviceService;
    private final AuditLogService auditLogService;
    private final TelemetryWebSocketHandler webSocketHandler;

    @Value("${iiot.scheduler.enabled:true}")
    private boolean schedulerEnabled;

    public PageResult<AlertEvent> pageAlerts(int page, int size, Long deviceId, String status, String severity, String metricCode, String sortDir) {
        LambdaQueryWrapper<AlertEvent> qw = new LambdaQueryWrapper<AlertEvent>()
                .eq(deviceId != null, AlertEvent::getDeviceId, deviceId)
                .eq(StringUtils.hasText(status), AlertEvent::getStatus, status)
                .eq(StringUtils.hasText(severity), AlertEvent::getSeverity, severity)
                .eq(StringUtils.hasText(metricCode), AlertEvent::getMetricCode, metricCode);
        boolean asc = "asc".equalsIgnoreCase(sortDir);
        qw.orderBy(true, asc, AlertEvent::getTriggeredAt).orderByDesc(AlertEvent::getId);
        return PageResult.of(alertEventMapper.selectPage(new Page<>(page, size), qw));
    }

    public AlertEvent getByIdOrThrow(Long id) {
        AlertEvent event = alertEventMapper.selectById(id);
        if (event == null) {
            throw new BusinessException(404, "告警事件不存在: id=" + id);
        }
        return event;
    }

    @Transactional
    public AlertEvent acknowledge(Long id, String remark) {
        AlertEvent event = getByIdOrThrow(id);
        if (!ACKNOWLEDGEABLE_STATUSES.contains(event.getStatus())) {
            throw new BusinessException("当前告警状态不允许确认: " + event.getStatus());
        }
        LocalDateTime now = LocalDateTime.now();
        Long operatorId = SecurityUtils.getCurrentUserId();
        String finalRemark = StringUtils.hasText(remark) ? remark.trim() : null;

        // 条件更新保证并发确认/关闭时只有一次成功
        LambdaUpdateWrapper<AlertEvent> update = new LambdaUpdateWrapper<AlertEvent>()
                .eq(AlertEvent::getId, id)
                .in(AlertEvent::getStatus, ACKNOWLEDGEABLE_STATUSES)
                .set(AlertEvent::getStatus, "ACKNOWLEDGED")
                .set(AlertEvent::getAcknowledgedBy, operatorId)
                .set(AlertEvent::getAcknowledgedAt, now)
                .set(AlertEvent::getUpdatedAt, now);
        if (finalRemark != null) {
            update.set(AlertEvent::getCloseRemark, finalRemark);
        }
        if (alertEventMapper.update(null, update) == 0) {
            throw new BusinessException("告警状态已变化，请刷新后重试: " + event.getAlertNo());
        }

        event.setStatus("ACKNOWLEDGED");
        event.setAcknowledgedBy(operatorId);
        event.setAcknowledgedAt(now);
        if (finalRemark != null) {
            event.setCloseRemark(finalRemark);
        }
        event.setUpdatedAt(now);
        auditLogService.record("ALERT", "ACKNOWLEDGE", "POST", "/api/alerts/" + id + "/acknowledge", "确认告警: " + event.getAlertNo());
        return event;
    }

    @Transactional
    public AlertEvent close(Long id, String remark) {
        AlertEvent event = getByIdOrThrow(id);
        if ("CLOSED".equals(event.getStatus())) {
            throw new BusinessException("该告警已关闭，请勿重复操作");
        }
        LocalDateTime now = LocalDateTime.now();
        String finalRemark = StringUtils.hasText(remark) ? remark.trim() : "人工关闭告警";

        // 条件更新兜底并发重复关闭（如工单验收与人工关闭同时发生）
        int updated = alertEventMapper.update(null, new LambdaUpdateWrapper<AlertEvent>()
                .eq(AlertEvent::getId, id)
                .ne(AlertEvent::getStatus, "CLOSED")
                .set(AlertEvent::getStatus, "CLOSED")
                .set(AlertEvent::getResolvedAt, now)
                .set(AlertEvent::getCloseRemark, finalRemark)
                .set(AlertEvent::getUpdatedAt, now));
        if (updated == 0) {
            throw new BusinessException("该告警已关闭，请勿重复操作");
        }
        event.setStatus("CLOSED");
        event.setResolvedAt(now);
        event.setCloseRemark(finalRemark);
        event.setUpdatedAt(now);

        // If device was FAULT and has no other active CRITICAL alerts, restore ONLINE
        long remainingCritical = alertEventMapper.selectCount(new LambdaQueryWrapper<AlertEvent>()
                .eq(AlertEvent::getDeviceId, event.getDeviceId())
                .eq(AlertEvent::getSeverity, "CRITICAL")
                .in(AlertEvent::getStatus, ACTIVE_STATUSES));
        if (remainingCritical == 0) {
            Device device = deviceService.getByIdOrThrow(event.getDeviceId());
            if ("FAULT".equals(device.getOnlineStatus())) {
                deviceService.updateOnlineStatus(device, "ONLINE", "严重告警已关闭恢复运行", SecurityUtils.getCurrentUserId());
            }
        }
        auditLogService.record("ALERT", "CLOSE", "POST", "/api/alerts/" + id + "/close", "关闭告警: " + event.getAlertNo());
        return event;
    }

    /**
     * 原子绑定告警与维修工单：仅当告警尚未绑定工单时成功，避免并发重复转单。
     *
     * @return true=绑定成功；false=该告警已绑定其他工单
     */
    public boolean tryBindMaintenanceOrder(Long alertId, Long orderId) {
        AlertEvent event = getByIdOrThrow(alertId);
        LocalDateTime now = LocalDateTime.now();
        int updated = alertEventMapper.update(null, new LambdaUpdateWrapper<AlertEvent>()
                .eq(AlertEvent::getId, alertId)
                .isNull(AlertEvent::getMaintenanceOrderId)
                .set(AlertEvent::getMaintenanceOrderId, orderId)
                .set(AlertEvent::getUpdatedAt, now));
        if (updated == 0) {
            return false;
        }
        // 转单后自动将未确认告警置为已确认（已确认/已关闭状态保持不变）
        if (ACKNOWLEDGEABLE_STATUSES.contains(event.getStatus())) {
            alertEventMapper.update(null, new LambdaUpdateWrapper<AlertEvent>()
                    .eq(AlertEvent::getId, alertId)
                    .in(AlertEvent::getStatus, ACKNOWLEDGEABLE_STATUSES)
                    .set(AlertEvent::getStatus, "ACKNOWLEDGED")
                    .set(AlertEvent::getAcknowledgedBy, SecurityUtils.getCurrentUserId())
                    .set(AlertEvent::getAcknowledgedAt, now)
                    .set(AlertEvent::getUpdatedAt, now));
        }
        return true;
    }

    /**
     * 维修工单取消时解除告警绑定，使告警可重新转派。
     */
    public boolean unbindMaintenanceOrder(Long alertId, Long orderId) {
        int updated = alertEventMapper.update(null, new LambdaUpdateWrapper<AlertEvent>()
                .eq(AlertEvent::getId, alertId)
                .eq(AlertEvent::getMaintenanceOrderId, orderId)
                .set(AlertEvent::getMaintenanceOrderId, null)
                .set(AlertEvent::getUpdatedAt, LocalDateTime.now()));
        return updated > 0;
    }

    @Scheduled(fixedDelay = 60_000)
    public void scheduledEscalateOverdueAlerts() {
        if (!schedulerEnabled) {
            return;
        }
        int escalated = escalateOverdueAlerts();
        if (escalated > 0) {
            log.info("Escalated {} overdue unacknowledged alerts", escalated);
        }
    }

    /**
     * 扫描超时未确认的 OPEN 告警并升级为 CRITICAL/ESCALATED。
     * 与调度开关解耦，便于单元/集成测试直接调用。
     *
     * @return 本次升级的告警数量
     */
    public int escalateOverdueAlerts() {
        List<AlertEvent> openEvents = alertEventMapper.selectList(
                new LambdaQueryWrapper<AlertEvent>().eq(AlertEvent::getStatus, "OPEN"));
        LocalDateTime now = LocalDateTime.now();
        int escalated = 0;
        for (AlertEvent event : openEvents) {
            AlertRule rule = alertRuleMapper.selectById(event.getRuleId());
            int min = (rule != null && rule.getEscalateAfterMin() != null) ? rule.getEscalateAfterMin() : 30;
            if (event.getCreatedAt() != null && event.getCreatedAt().plusMinutes(min).isBefore(now)) {
                event.setStatus("ESCALATED");
                event.setSeverity("CRITICAL");
                event.setEscalatedAt(now);
                event.setUpdatedAt(now);
                alertEventMapper.updateById(event);
                escalated++;
                log.info("Escalated unacknowledged alert {} after {} min", event.getAlertNo(), min);
                broadcastEscalated(event);
            }
        }
        return escalated;
    }

    private void broadcastEscalated(AlertEvent event) {
        try {
            Device device = deviceService.getByIdOrThrow(event.getDeviceId());
            Map<String, Object> payload = new HashMap<>();
            payload.put("alertId", event.getId());
            payload.put("alertNo", event.getAlertNo());
            payload.put("deviceId", device.getId());
            payload.put("deviceCode", device.getDeviceCode());
            payload.put("deviceName", device.getDeviceName());
            payload.put("metricCode", event.getMetricCode());
            payload.put("triggerValue", event.getTriggerValue());
            payload.put("severity", event.getSeverity());
            payload.put("status", event.getStatus());
            payload.put("triggerReason", "告警超时未确认，已自动升级: " + event.getTriggerReason());
            webSocketHandler.broadcast("ALERT", payload);
        } catch (Exception ex) {
            log.warn("Failed to broadcast escalated alert {}: {}", event.getAlertNo(), ex.getMessage());
        }
    }
}
