package com.iiot.pm.modules.maintenance.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.iiot.pm.common.api.PageResult;
import com.iiot.pm.common.exception.BusinessException;
import com.iiot.pm.modules.alert.entity.AlertEvent;
import com.iiot.pm.modules.alert.service.AlertEventService;
import com.iiot.pm.modules.auth.security.SecurityUtils;
import com.iiot.pm.modules.auth.service.AuditLogService;
import com.iiot.pm.modules.device.entity.Device;
import com.iiot.pm.modules.device.mapper.DeviceMapper;
import com.iiot.pm.modules.device.service.DeviceService;
import com.iiot.pm.modules.maintenance.entity.MaintenanceHistory;
import com.iiot.pm.modules.maintenance.entity.MaintenanceOrder;
import com.iiot.pm.modules.maintenance.mapper.MaintenanceHistoryMapper;
import com.iiot.pm.modules.maintenance.mapper.MaintenanceOrderMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

@Service
@RequiredArgsConstructor
public class MaintenanceOrderService {

    private static final DateTimeFormatter NO_FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private static final Map<String, Set<String>> ALLOWED_TRANSITIONS = Map.of(
            "PENDING", Set.of("ASSIGNED", "CANCELLED"),
            "ASSIGNED", Set.of("IN_PROGRESS", "CANCELLED"),
            "IN_PROGRESS", Set.of("COMPLETED"),
            "COMPLETED", Set.of("CLOSED", "IN_PROGRESS"),
            "CLOSED", Set.of(),
            "CANCELLED", Set.of()
    );

    private final MaintenanceOrderMapper orderMapper;
    private final MaintenanceHistoryMapper historyMapper;
    private final DeviceService deviceService;
    private final DeviceMapper deviceMapper;
    private final AlertEventService alertEventService;
    private final AuditLogService auditLogService;

    public PageResult<MaintenanceOrder> pageOrders(int page, int size, Long deviceId, String status, String priority, Long assigneeId) {
        LambdaQueryWrapper<MaintenanceOrder> qw = new LambdaQueryWrapper<MaintenanceOrder>()
                .eq(deviceId != null, MaintenanceOrder::getDeviceId, deviceId)
                .eq(StringUtils.hasText(status), MaintenanceOrder::getStatus, status)
                .eq(StringUtils.hasText(priority), MaintenanceOrder::getPriority, priority)
                .eq(assigneeId != null, MaintenanceOrder::getAssigneeId, assigneeId)
                .orderByDesc(MaintenanceOrder::getCreatedAt)
                .orderByDesc(MaintenanceOrder::getId);
        return PageResult.of(orderMapper.selectPage(new Page<>(page, size), qw));
    }

    public MaintenanceOrder getByIdOrThrow(Long id) {
        MaintenanceOrder order = orderMapper.selectById(id);
        if (order == null) {
            throw new BusinessException(404, "维修工单不存在: id=" + id);
        }
        return order;
    }

    public List<MaintenanceHistory> listHistory(Long orderId) {
        getByIdOrThrow(orderId);
        return historyMapper.selectList(new LambdaQueryWrapper<MaintenanceHistory>()
                .eq(MaintenanceHistory::getOrderId, orderId)
                .orderByAsc(MaintenanceHistory::getCreatedAt)
                .orderByAsc(MaintenanceHistory::getId));
    }

    @Transactional
    public MaintenanceOrder createOrder(Long deviceId, Long alertEventId, String title, String priority, Long assigneeId, String remark) {
        Device device = deviceService.getByIdOrThrow(deviceId);
        if (alertEventId != null) {
            AlertEvent alert = alertEventService.getByIdOrThrow(alertEventId);
            if (!alert.getDeviceId().equals(device.getId())) {
                throw new BusinessException("告警所属设备与工单目标设备不一致");
            }
            if ("CLOSED".equals(alert.getStatus())) {
                throw new BusinessException("已关闭的告警不能创建维修工单");
            }
            if (alert.getMaintenanceOrderId() != null) {
                throw new BusinessException(409, "该告警已关联维修工单，请勿重复转单");
            }
        }
        LocalDateTime now = LocalDateTime.now();
        Long operatorId = SecurityUtils.getCurrentUserId() != null ? SecurityUtils.getCurrentUserId() : 1L;

        MaintenanceOrder order = new MaintenanceOrder();
        order.setOrderNo("WO-" + now.format(NO_FMT) + "-" + ThreadLocalRandom.current().nextInt(1000, 9999));
        order.setDeviceId(device.getId());
        order.setAlertEventId(alertEventId);
        order.setTitle(title == null ? null : title.trim());
        order.setPriority(StringUtils.hasText(priority) ? priority.toUpperCase() : "MEDIUM");
        order.setCreatedBy(operatorId);
        order.setCreatedAt(now);
        order.setUpdatedAt(now);

        if (assigneeId != null) {
            order.setAssigneeId(assigneeId);
            order.setStatus("ASSIGNED");
            order.setAssignedAt(now);
        } else {
            order.setStatus("PENDING");
        }
        orderMapper.insert(order);

        recordHistory(order.getId(), "NONE", order.getStatus(), operatorId,
                StringUtils.hasText(remark) ? remark : "创建维修工单");

        if (alertEventId != null && !alertEventService.tryBindMaintenanceOrder(alertEventId, order.getId())) {
            // 并发转单兜底：事务回滚刚才插入的工单，保证一条告警最多关联一张有效工单
            throw new BusinessException(409, "该告警已关联维修工单，请勿重复转单");
        }
        auditLogService.record("MAINTENANCE", "CREATE", "POST", "/api/maintenance-orders", "创建维修工单: " + order.getOrderNo());
        return order;
    }

    @Transactional
    public MaintenanceOrder convertFromAlert(Long alertId, Long assigneeId, String remark) {
        AlertEvent alert = alertEventService.getByIdOrThrow(alertId);
        if (alert.getMaintenanceOrderId() != null) {
            throw new BusinessException(409, "该告警已关联维修工单，请勿重复转单");
        }
        if ("CLOSED".equals(alert.getStatus())) {
            throw new BusinessException("已关闭的告警不能转为维修工单");
        }
        Device device = deviceService.getByIdOrThrow(alert.getDeviceId());
        String priority = "CRITICAL".equals(alert.getSeverity()) ? "URGENT"
                : "WARNING".equals(alert.getSeverity()) ? "HIGH" : "MEDIUM";
        String title = String.format("[%s] %s 指标(%s)异常检修", device.getDeviceCode(), device.getDeviceName(), alert.getMetricCode());
        return createOrder(device.getId(), alert.getId(), title, priority, assigneeId,
                StringUtils.hasText(remark) ? remark : "由告警 " + alert.getAlertNo() + " 自动转单");
    }

    @Transactional
    public MaintenanceOrder transitionStatus(Long id, String targetStatus, Long assigneeId,
                                             String faultReason, String resolutionSteps,
                                             String spareParts, String remark) {
        if (!StringUtils.hasText(targetStatus)) {
            throw new BusinessException("目标状态不能为空");
        }
        MaintenanceOrder order = getByIdOrThrow(id);
        String from = order.getStatus();
        String to = targetStatus.trim().toUpperCase();
        Set<String> allowed = ALLOWED_TRANSITIONS.getOrDefault(from, Set.of());
        if (!allowed.contains(to)) {
            throw new BusinessException(String.format("非法工单状态流转：%s -> %s", from, to));
        }

        LocalDateTime now = LocalDateTime.now();
        Long operatorId = SecurityUtils.getCurrentUserId() != null ? SecurityUtils.getCurrentUserId() : 1L;
        enforceTransitionPermission(order, from, to, operatorId);
        Device device = deviceService.getByIdOrThrow(order.getDeviceId());

        switch (to) {
            case "ASSIGNED" -> {
                if (assigneeId == null) {
                    throw new BusinessException("分派工单时必须指定维修人员");
                }
                order.setAssigneeId(assigneeId);
                order.setAssignedAt(now);
            }
            case "IN_PROGRESS" -> {
                // 从 COMPLETED 退回返工：清理上一次完工信息，重新进入维修作业
                if ("COMPLETED".equals(from)) {
                    order.setCompletedAt(null);
                    order.setRepairMinutes(null);
                    // updateById 默认忽略 null 字段，需显式置空数据库列
                    orderMapper.update(null, new LambdaUpdateWrapper<MaintenanceOrder>()
                            .eq(MaintenanceOrder::getId, order.getId())
                            .set(MaintenanceOrder::getCompletedAt, null)
                            .set(MaintenanceOrder::getRepairMinutes, null));
                }
                if (order.getStartedAt() == null) {
                    order.setStartedAt(now);
                }
                if (order.getAssigneeId() == null) {
                    order.setAssigneeId(operatorId);
                }
                deviceService.updateOnlineStatus(device, "MAINTENANCE", "维修工单进入处理中: " + order.getOrderNo(), operatorId);
            }
            case "COMPLETED" -> {
                if (!StringUtils.hasText(faultReason) || !StringUtils.hasText(resolutionSteps)) {
                    throw new BusinessException("完工时必须填写故障根因与维修处理步骤");
                }
                order.setFaultReason(faultReason.trim());
                order.setResolutionSteps(resolutionSteps.trim());
                order.setSpareParts(StringUtils.hasText(spareParts) ? spareParts.trim() : null);
                order.setCompletedAt(now);
                LocalDateTime base = order.getStartedAt() != null ? order.getStartedAt() : order.getCreatedAt();
                int mins = (int) Math.max(1, Duration.between(base, now).toMinutes());
                order.setRepairMinutes(mins);

                device.setLastMaintenanceAt(now);
                deviceMapper.updateById(device);
                deviceService.updateOnlineStatus(device, "ONLINE", "维修完工恢复上线: " + order.getOrderNo(), operatorId);
            }
            case "CANCELLED" -> {
                // 取消工单时解除告警绑定，告警可重新转派处理
                if (order.getAlertEventId() != null) {
                    alertEventService.unbindMaintenanceOrder(order.getAlertEventId(), order.getId());
                }
            }
            case "CLOSED" -> {
                if (order.getAlertEventId() != null) {
                    AlertEvent alert = alertEventService.getByIdOrThrow(order.getAlertEventId());
                    if (!"CLOSED".equals(alert.getStatus())) {
                        alertEventService.close(alert.getId(), "关联维修工单已验收关闭: " + order.getOrderNo());
                    }
                }
            }
            default -> {}
        }

        order.setStatus(to);
        order.setUpdatedAt(now);
        orderMapper.updateById(order);

        recordHistory(order.getId(), from, to, operatorId,
                StringUtils.hasText(remark) ? remark : ("状态变更为 " + to));
        auditLogService.record("MAINTENANCE", "STATUS_" + to, "PATCH", "/api/maintenance-orders/" + id + "/status",
                String.format("工单 %s 状态流转: %s -> %s", order.getOrderNo(), from, to));
        return order;
    }

    private void enforceTransitionPermission(MaintenanceOrder order, String from, String to, Long operatorId) {
        if (SecurityUtils.getCurrentUser() == null) {
            return;
        }
        boolean isManager = SecurityUtils.hasRole("ADMIN") || SecurityUtils.hasRole("ENGINEER");
        boolean isTechnician = SecurityUtils.hasRole("TECHNICIAN");

        boolean managerOnlyTarget = "ASSIGNED".equals(to)
                || "CLOSED".equals(to)
                || "CANCELLED".equals(to)
                || ("COMPLETED".equals(from) && "IN_PROGRESS".equals(to));

        if (managerOnlyTarget) {
            if (!isManager) {
                auditLogService.recordFailure("MAINTENANCE", "RBAC_DENIED_" + to, "PATCH",
                        "/api/maintenance-orders/" + order.getId() + "/status",
                        String.format("越权拦截：尝试将工单 %s 从 %s 变更为 %s", order.getOrderNo(), from, to));
                throw new BusinessException(403, String.format("权限不足：仅管理员或设备工程师允许执行工单流转 %s -> %s", from, to));
            }
            return;
        }

        if ("IN_PROGRESS".equals(to) || "COMPLETED".equals(to)) {
            if (isManager) {
                return;
            }
            if (!isTechnician) {
                auditLogService.recordFailure("MAINTENANCE", "RBAC_DENIED_" + to, "PATCH",
                        "/api/maintenance-orders/" + order.getId() + "/status",
                        String.format("越权拦截：非维修角色尝试将工单 %s 变更为 %s", order.getOrderNo(), to));
                throw new BusinessException(403, "权限不足：当前角色无权操作该维修工单");
            }
            if (order.getAssigneeId() == null || !order.getAssigneeId().equals(operatorId)) {
                auditLogService.recordFailure("MAINTENANCE", "RBAC_DENIED_OWNER_" + to, "PATCH",
                        "/api/maintenance-orders/" + order.getId() + "/status",
                        String.format("越权拦截：维修员(uid=%s)尝试操作他人/未指派工单 %s(assigneeId=%s)",
                                operatorId, order.getOrderNo(), order.getAssigneeId()));
                throw new BusinessException(403, "权限不足：维修人员仅允许操作指派给本人的工单");
            }
        }
    }

    private void recordHistory(Long orderId, String fromStatus, String toStatus, Long operatorId, String remark) {
        MaintenanceHistory h = new MaintenanceHistory();
        h.setOrderId(orderId);
        h.setFromStatus(fromStatus);
        h.setToStatus(toStatus);
        h.setOperatorId(operatorId);
        h.setRemark(remark);
        h.setCreatedAt(LocalDateTime.now());
        historyMapper.insert(h);
    }
}
