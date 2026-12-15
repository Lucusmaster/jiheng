package com.iiot.pm.modules.report.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.iiot.pm.modules.alert.entity.AlertEvent;
import com.iiot.pm.modules.alert.mapper.AlertEventMapper;
import com.iiot.pm.modules.device.entity.Device;
import com.iiot.pm.modules.device.entity.DeviceStatusHistory;
import com.iiot.pm.modules.device.mapper.DeviceStatusHistoryMapper;
import com.iiot.pm.modules.device.service.DeviceService;
import com.iiot.pm.modules.maintenance.entity.MaintenanceOrder;
import com.iiot.pm.modules.maintenance.mapper.MaintenanceOrderMapper;
import com.iiot.pm.modules.prediction.entity.ModelPrediction;
import com.iiot.pm.modules.prediction.mapper.ModelPredictionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

@Service
@RequiredArgsConstructor
public class ReportService {

    private final DeviceService deviceService;
    private final AlertEventMapper alertEventMapper;
    private final MaintenanceOrderMapper maintenanceOrderMapper;
    private final ModelPredictionMapper predictionMapper;
    private final DeviceStatusHistoryMapper statusHistoryMapper;

    public Map<String, Object> getDeviceHealthReport(int windowDays) {
        int safeDays = Math.max(1, Math.min(windowDays, 90));
        double totalWindowMinutes = safeDays * 24.0 * 60.0;
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime since = now.minusDays(safeDays);

        List<Device> devices = deviceService.listAllDevices();
        List<AlertEvent> alerts = alertEventMapper.selectList(new LambdaQueryWrapper<AlertEvent>()
                .ge(AlertEvent::getTriggeredAt, since));
        List<MaintenanceOrder> orders = maintenanceOrderMapper.selectList(new LambdaQueryWrapper<MaintenanceOrder>()
                .ge(MaintenanceOrder::getCreatedAt, since));
        // MTTR 与停机时长按「统计窗口内完工」口径，而不是按工单创建时间口径
        List<MaintenanceOrder> completedOrders = maintenanceOrderMapper.selectList(new LambdaQueryWrapper<MaintenanceOrder>()
                .in(MaintenanceOrder::getStatus, List.of("COMPLETED", "CLOSED"))
                .isNotNull(MaintenanceOrder::getCompletedAt)
                .ge(MaintenanceOrder::getCompletedAt, since));

        List<Map<String, Object>> deviceItems = new ArrayList<>();
        double sumAvailability = 0.0;
        int totalRepairMinutes = 0;
        int repairedOrderCount = 0;
        long totalOpenAlerts = 0;

        for (Device d : devices) {
            List<AlertEvent> devAlerts = alerts.stream().filter(a -> d.getId().equals(a.getDeviceId())).toList();
            List<MaintenanceOrder> devOrders = orders.stream().filter(o -> d.getId().equals(o.getDeviceId())).toList();

            long criticalAlerts = devAlerts.stream().filter(a -> "CRITICAL".equals(a.getSeverity())).count();
            long openAlerts = devAlerts.stream().filter(a -> List.of("OPEN", "ACKNOWLEDGED", "ESCALATED").contains(a.getStatus())).count();
            totalOpenAlerts += openAlerts;

            List<MaintenanceOrder> devCompletedOrders = completedOrders.stream()
                    .filter(o -> d.getId().equals(o.getDeviceId()))
                    .toList();
            List<Integer> repairMins = devCompletedOrders.stream()
                    .map(MaintenanceOrder::getRepairMinutes)
                    .filter(Objects::nonNull)
                    .toList();
            int devDowntime = repairMins.stream().mapToInt(Integer::intValue).sum();
            // 当前处于故障/离线/维护状态：按最近一次进入该状态的时间计算窗口内进行中停机，
            // 不再使用固定 15 分钟的估算值
            devDowntime += (int) ongoingDowntimeMinutes(d, since, now);
            double mttr = repairMins.isEmpty() ? 0.0
                    : repairMins.stream().mapToInt(Integer::intValue).average().orElse(0.0);
            double availability = Math.max(0.0, Math.min(100.0,
                    ((totalWindowMinutes - devDowntime) / totalWindowMinutes) * 100.0));

            totalRepairMinutes += repairMins.stream().mapToInt(Integer::intValue).sum();
            repairedOrderCount += repairMins.size();
            sumAvailability += availability;

            ModelPrediction latestPred = predictionMapper.selectOne(new LambdaQueryWrapper<ModelPrediction>()
                    .eq(ModelPrediction::getDeviceId, d.getId())
                    .orderByDesc(ModelPrediction::getPredictedAt)
                    .last("LIMIT 1"));

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("deviceId", d.getId());
            item.put("deviceCode", d.getDeviceCode());
            item.put("deviceName", d.getDeviceName());
            item.put("deviceType", d.getDeviceType());
            item.put("onlineStatus", d.getOnlineStatus());
            item.put("alertCount", devAlerts.size());
            item.put("criticalAlertCount", criticalAlerts);
            item.put("openAlertCount", openAlerts);
            item.put("maintenanceCount", devOrders.size());
            item.put("downtimeMinutes", devDowntime);
            item.put("mttrMinutes", round2(mttr));
            item.put("availabilityRate", round2(availability));
            item.put("latestRiskScore", latestPred != null ? latestPred.getRiskScore() : BigDecimal.ZERO);
            item.put("latestRiskLevel", latestPred != null ? latestPred.getRiskLevel() : "LOW");
            deviceItems.add(item);
        }

        double avgAvailability = devices.isEmpty() ? 100.0 : sumAvailability / devices.size();
        double overallMttr = repairedOrderCount == 0 ? 0.0 : (double) totalRepairMinutes / repairedOrderCount;
        long onlineCount = devices.stream().filter(d -> "ONLINE".equals(d.getOnlineStatus())).count();
        long faultCount = devices.stream().filter(d -> "FAULT".equals(d.getOnlineStatus())).count();
        long maintenanceCount = devices.stream().filter(d -> "MAINTENANCE".equals(d.getOnlineStatus())).count();
        long offlineCount = devices.stream().filter(d -> "OFFLINE".equals(d.getOnlineStatus())).count();

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("windowDays", safeDays);
        summary.put("totalDevices", devices.size());
        summary.put("onlineDevices", onlineCount);
        summary.put("faultDevices", faultCount);
        summary.put("maintenanceDevices", maintenanceCount);
        summary.put("offlineDevices", offlineCount);
        summary.put("totalAlerts", alerts.size());
        summary.put("openAlerts", totalOpenAlerts);
        summary.put("totalOrders", orders.size());
        summary.put("completedOrders", completedOrders.size());
        summary.put("avgAvailabilityRate", round2(avgAvailability));
        summary.put("overallMttrMinutes", round2(overallMttr));

        Map<String, String> metricDefinitions = new LinkedHashMap<>();
        metricDefinitions.put("availabilityRate", "设备可用率 = (统计窗口总分钟数 - 累计维修停机及故障分钟数) / 统计窗口总分钟数 × 100%，结果限制在 0%~100%");
        metricDefinitions.put("mttrMinutes", "平均修复时间 MTTR = 统计窗口内已完工（COMPLETED/CLOSED）维修工单 repair_minutes 总和 / 已完工工单数（分钟）");
        metricDefinitions.put("downtimeMinutes", "停机时长 = 统计窗口内完工工单的维修耗时 + 当前处于故障/离线/维护状态设备从最近一次进入该状态起至当前、且落在窗口内的进行中停机时长（分钟）");
        metricDefinitions.put("riskScore", "预测风险分 = 滑动窗口 Z-Score 异常偏离(45%) + 线性趋势斜率(35%) + 阈值逼近度与24h告警频次(20%)");

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("summary", summary);
        response.put("devices", deviceItems);
        response.put("metricDefinitions", metricDefinitions);
        return response;
    }

    private long ongoingDowntimeMinutes(Device device, LocalDateTime since, LocalDateTime now) {
        String status = device.getOnlineStatus();
        if (!Set.of("FAULT", "OFFLINE", "MAINTENANCE").contains(status)) {
            return 0L;
        }
        DeviceStatusHistory last = statusHistoryMapper.selectOne(new LambdaQueryWrapper<DeviceStatusHistory>()
                .eq(DeviceStatusHistory::getDeviceId, device.getId())
                .eq(DeviceStatusHistory::getToStatus, status)
                .orderByDesc(DeviceStatusHistory::getOccurredAt)
                .orderByDesc(DeviceStatusHistory::getId)
                .last("LIMIT 1"));
        LocalDateTime statusSince = last != null && last.getOccurredAt() != null
                ? last.getOccurredAt()
                : device.getUpdatedAt();
        if (statusSince == null) {
            return 0L;
        }
        LocalDateTime effectiveStart = statusSince.isBefore(since) ? since : statusSince;
        if (effectiveStart.isAfter(now)) {
            return 0L;
        }
        return Math.max(0L, Duration.between(effectiveStart, now).toMinutes());
    }

    private double round2(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }
}
