package com.iiot.pm.modules.alert.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.iiot.pm.common.api.PageResult;
import com.iiot.pm.common.exception.BusinessException;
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
import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class AlertEventService {

    private final AlertEventMapper alertEventMapper;
    private final AlertRuleMapper alertRuleMapper;
    private final DeviceService deviceService;
    private final AuditLogService auditLogService;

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
        if (!List.of("OPEN", "ESCALATED").contains(event.getStatus())) {
            throw new BusinessException("当前告警状态不允许确认: " + event.getStatus());
        }
        event.setStatus("ACKNOWLEDGED");
        event.setAcknowledgedBy(SecurityUtils.getCurrentUserId());
        event.setAcknowledgedAt(LocalDateTime.now());
        if (StringUtils.hasText(remark)) {
            event.setCloseRemark(remark);
        }
        event.setUpdatedAt(LocalDateTime.now());
        alertEventMapper.updateById(event);
        auditLogService.record("ALERT", "ACKNOWLEDGE", "POST", "/api/alerts/" + id + "/acknowledge", "确认告警: " + event.getAlertNo());
        return event;
    }

    @Transactional
    public AlertEvent close(Long id, String remark) {
        AlertEvent event = getByIdOrThrow(id);
        if ("CLOSED".equals(event.getStatus())) {
            throw new BusinessException("该告警已关闭，请勿重复操作");
        }
        event.setStatus("CLOSED");
        event.setResolvedAt(LocalDateTime.now());
        event.setCloseRemark(StringUtils.hasText(remark) ? remark : "人工关闭告警");
        event.setUpdatedAt(LocalDateTime.now());
        alertEventMapper.updateById(event);

        // If device was FAULT and has no other active CRITICAL alerts, restore ONLINE
        long remainingCritical = alertEventMapper.selectCount(new LambdaQueryWrapper<AlertEvent>()
                .eq(AlertEvent::getDeviceId, event.getDeviceId())
                .eq(AlertEvent::getSeverity, "CRITICAL")
                .in(AlertEvent::getStatus, List.of("OPEN", "ACKNOWLEDGED", "ESCALATED")));
        if (remainingCritical == 0) {
            Device device = deviceService.getByIdOrThrow(event.getDeviceId());
            if ("FAULT".equals(device.getOnlineStatus())) {
                deviceService.updateOnlineStatus(device, "ONLINE", "严重告警已关闭恢复运行", SecurityUtils.getCurrentUserId());
            }
        }
        auditLogService.record("ALERT", "CLOSE", "POST", "/api/alerts/" + id + "/close", "关闭告警: " + event.getAlertNo());
        return event;
    }

    public void bindMaintenanceOrder(Long alertId, Long orderId) {
        AlertEvent event = getByIdOrThrow(alertId);
        event.setMaintenanceOrderId(orderId);
        if ("OPEN".equals(event.getStatus()) || "ESCALATED".equals(event.getStatus())) {
            event.setStatus("ACKNOWLEDGED");
            event.setAcknowledgedBy(SecurityUtils.getCurrentUserId());
            event.setAcknowledgedAt(LocalDateTime.now());
        }
        event.setUpdatedAt(LocalDateTime.now());
        alertEventMapper.updateById(event);
    }

    /**
     * 工单取消时解除告警与工单的关联，避免告警被永久占用、无法再次转单。
     * 这里用 UpdateWrapper 显式写入 null，MyBatis-Plus 默认会忽略实体里的 null 字段。
     */
    public void unbindMaintenanceOrder(Long alertId, Long orderId) {
        AlertEvent event = getByIdOrThrow(alertId);
        if (event.getMaintenanceOrderId() != null && event.getMaintenanceOrderId().equals(orderId)) {
            alertEventMapper.update(null, new com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper<AlertEvent>()
                    .eq(AlertEvent::getId, alertId)
                    .set(AlertEvent::getMaintenanceOrderId, null)
                    .set(AlertEvent::getUpdatedAt, LocalDateTime.now()));
        }
    }

    @Scheduled(fixedDelay = 60_000)
    public void escalateOverdueAlerts() {
        if (!schedulerEnabled) return;
        List<AlertEvent> openEvents = alertEventMapper.selectList(
                new LambdaQueryWrapper<AlertEvent>().eq(AlertEvent::getStatus, "OPEN"));
        LocalDateTime now = LocalDateTime.now();
        for (AlertEvent event : openEvents) {
            AlertRule rule = alertRuleMapper.selectById(event.getRuleId());
            int min = (rule != null && rule.getEscalateAfterMin() != null) ? rule.getEscalateAfterMin() : 30;
            if (event.getCreatedAt() != null && event.getCreatedAt().plusMinutes(min).isBefore(now)) {
                event.setStatus("ESCALATED");
                event.setSeverity("CRITICAL");
                event.setEscalatedAt(now);
                event.setUpdatedAt(now);
                alertEventMapper.updateById(event);
                log.info("Escalated unacknowledged alert {} after {} min", event.getAlertNo(), min);
            }
        }
    }
}
