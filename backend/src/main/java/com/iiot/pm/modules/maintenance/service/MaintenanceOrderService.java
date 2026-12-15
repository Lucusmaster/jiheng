package com.iiot.pm.modules.maintenance.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
        LocalDateTime now = LocalDateTime.now();
        Long operatorId = SecurityUtils.getCurrentUserId() != null ? SecurityUtils.getCurrentUserId() : 1L;

        MaintenanceOrder order = new MaintenanceOrder();
        order.setOrderNo("WO-" + now.format(NO_FMT) + "-" + ThreadLocalRandom.current().nextInt(1000, 9999));
        order.setDeviceId(device.getId());
        order.setAlertEventId(alertEventId);
        order.setTitle(title);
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

        if (alertEventId != null) {
            alertEventService.bindMaintenanceOrder(alertEventId, order.getId());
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
        MaintenanceOrder order = getByIdOrThrow(id);
        String from = order.getStatus();
        String to = targetStatus.toUpperCase();
        Set<String> allowed = ALLOWED_TRANSITIONS.getOrDefault(from, Set.of());
        if (!allowed.contains(to)) {
            throw new BusinessException(String.format("非法工单状态流转：%s -> %s", from, to));
        }

        LocalDateTime now = LocalDateTime.now();
        Long operatorId = SecurityUtils.getCurrentUserId() != null ? SecurityUtils.getCurrentUserId() : 1L;
        assertTransitionRole(to, order, operatorId);
        Device device = deviceService.getByIdOrThrow(order.getDeviceId());

        switch (to) {
            case "CANCELLED" -> {
                // 工单取消后必须释放告警，否则该告警会被永久标记为“已转单”而无法再次派单
                if (order.getAlertEventId() != null) {
                    alertEventService.unbindMaintenanceOrder(order.getAlertEventId(), order.getId());
                }
            }
            case "ASSIGNED" -> {
                if (assigneeId == null) {
                    throw new BusinessException("分派工单时必须指定维修人员");
                }
                order.setAssigneeId(assigneeId);
                order.setAssignedAt(now);
            }
            case "IN_PROGRESS" -> {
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
                order.setSpareParts(spareParts);
                order.setCompletedAt(now);
                LocalDateTime base = order.getStartedAt() != null ? order.getStartedAt() : order.getCreatedAt();
                int mins = (int) Math.max(1, Duration.between(base, now).toMinutes());
                order.setRepairMinutes(mins);

                device.setLastMaintenanceAt(now);
                deviceMapper.updateById(device);
            }
            case "CLOSED" -> {
                if (order.getAlertEventId() != null) {
                    AlertEvent alert = alertEventService.getByIdOrThrow(order.getAlertEventId());
                    if (!"CLOSED".equals(alert.getStatus())) {
                        alertEventService.close(alert.getId(), "关联维修工单已验收关闭: " + order.getOrderNo());
                    }
                }
                // 设备恢复在线由“工程师验收关闭”触发，而不是维修员完工时提前恢复
                Device current = deviceService.getByIdOrThrow(order.getDeviceId());
                if ("MAINTENANCE".equals(current.getOnlineStatus())) {
                    deviceService.updateOnlineStatus(current, "ONLINE",
                            "工单验收关闭恢复上线: " + order.getOrderNo(), operatorId);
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

    /**
     * 按目标状态做细粒度 RBAC 校验：分派/取消/验收关闭属于管理动作，
     * 维修人员只能推进自己名下工单的“处理中/完工”。
     */
    private void assertTransitionRole(String to, MaintenanceOrder order, Long operatorId) {
        boolean manager = SecurityUtils.hasRole("ADMIN") || SecurityUtils.hasRole("ENGINEER");
        boolean technician = SecurityUtils.hasRole("TECHNICIAN");
        switch (to) {
            case "ASSIGNED", "CANCELLED", "CLOSED" -> {
                if (!manager) {
                    throw new BusinessException(403, "仅管理员或设备工程师可执行该工单流转: " + to);
                }
            }
            case "IN_PROGRESS", "COMPLETED" -> {
                if (manager) {
                    return;
                }
                if (!technician) {
                    throw new BusinessException(403, "无权限执行工单流转: " + to);
                }
                if (order.getAssigneeId() == null || !order.getAssigneeId().equals(operatorId)) {
                    throw new BusinessException(403, "维修人员只能操作分配给自己的工单");
                }
            }
            default -> { }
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
