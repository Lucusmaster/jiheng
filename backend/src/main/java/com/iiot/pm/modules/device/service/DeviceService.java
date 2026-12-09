package com.iiot.pm.modules.device.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.iiot.pm.common.api.PageResult;
import com.iiot.pm.common.exception.BusinessException;
import com.iiot.pm.config.TelemetryWebSocketHandler;
import com.iiot.pm.modules.auth.security.SecurityUtils;
import com.iiot.pm.modules.auth.service.AuditLogService;
import com.iiot.pm.modules.device.entity.Device;
import com.iiot.pm.modules.device.entity.DeviceMetric;
import com.iiot.pm.modules.device.entity.DeviceStatusHistory;
import com.iiot.pm.modules.device.entity.ProductionLine;
import com.iiot.pm.modules.device.mapper.DeviceMapper;
import com.iiot.pm.modules.device.mapper.DeviceMetricMapper;
import com.iiot.pm.modules.device.mapper.DeviceStatusHistoryMapper;
import com.iiot.pm.modules.device.mapper.ProductionLineMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class DeviceService {

    private final DeviceMapper deviceMapper;
    private final DeviceMetricMapper deviceMetricMapper;
    private final DeviceStatusHistoryMapper statusHistoryMapper;
    private final ProductionLineMapper productionLineMapper;
    private final AuditLogService auditLogService;
    private final TelemetryWebSocketHandler webSocketHandler;

    public List<ProductionLine> listLines() {
        return productionLineMapper.selectList(new LambdaQueryWrapper<ProductionLine>().orderByAsc(ProductionLine::getId));
    }

    public PageResult<Device> pageDevices(int page, int size, String keyword, Long lineId, String status, String deviceType, String sortBy, String sortDir) {
        LambdaQueryWrapper<Device> qw = new LambdaQueryWrapper<Device>()
                .and(StringUtils.hasText(keyword), w -> w
                        .like(Device::getDeviceCode, keyword)
                        .or().like(Device::getDeviceName, keyword)
                        .or().like(Device::getLocation, keyword))
                .eq(lineId != null, Device::getLineId, lineId)
                .eq(StringUtils.hasText(status), Device::getOnlineStatus, status)
                .eq(StringUtils.hasText(deviceType), Device::getDeviceType, deviceType);

        boolean asc = "asc".equalsIgnoreCase(sortDir);
        if ("lastSeenAt".equalsIgnoreCase(sortBy)) {
            qw.orderBy(true, asc, Device::getLastSeenAt);
        } else if ("deviceCode".equalsIgnoreCase(sortBy)) {
            qw.orderBy(true, asc, Device::getDeviceCode);
        } else {
            qw.orderBy(true, asc, Device::getId);
        }
        return PageResult.of(deviceMapper.selectPage(new Page<>(page, size), qw));
    }

    public List<Device> listAllDevices() {
        return deviceMapper.selectList(new LambdaQueryWrapper<Device>().orderByAsc(Device::getId));
    }

    public Device getByIdOrThrow(Long id) {
        Device device = deviceMapper.selectById(id);
        if (device == null) {
            throw new BusinessException(404, "设备不存在: id=" + id);
        }
        return device;
    }

    public Device getByCode(String deviceCode) {
        return deviceMapper.selectOne(new LambdaQueryWrapper<Device>().eq(Device::getDeviceCode, deviceCode));
    }

    @Transactional
    public Device registerDevice(Device device) {
        if (getByCode(device.getDeviceCode()) != null) {
            throw new BusinessException(409, "设备编码已存在: " + device.getDeviceCode());
        }
        if (device.getMaintenanceCycleDays() == null) {
            device.setMaintenanceCycleDays(30);
        }
        if (device.getHeartbeatTimeoutSec() == null) {
            device.setHeartbeatTimeoutSec(30);
        }
        device.setEnabled(device.getEnabled() == null ? 1 : device.getEnabled());
        device.setOnlineStatus("OFFLINE");
        device.setCreatedBy(SecurityUtils.getCurrentUserId());
        device.setUpdatedBy(SecurityUtils.getCurrentUserId());
        device.setCreatedAt(LocalDateTime.now());
        device.setUpdatedAt(LocalDateTime.now());
        deviceMapper.insert(device);

        // Create default industrial metrics (temperature, vibration, current) for newly registered device
        insertDefaultMetric(device.getId(), "temperature", "运行温度", "℃", -20, 200, 30, 75);
        insertDefaultMetric(device.getId(), "vibration", "振动速度", "mm/s", 0, 50, 0.3, 4.5);
        insertDefaultMetric(device.getId(), "current", "运行电流", "A", 0, 200, 10, 50);

        recordStatusChange(device.getId(), "NONE", "OFFLINE", "设备注册初始化", SecurityUtils.getCurrentUserId());
        auditLogService.record("DEVICE", "REGISTER", "POST", "/api/devices", "注册设备: " + device.getDeviceCode());
        return device;
    }

    @Transactional
    public Device updateDevice(Long id, Device patch) {
        Device existing = getByIdOrThrow(id);
        if (StringUtils.hasText(patch.getDeviceName())) existing.setDeviceName(patch.getDeviceName());
        if (StringUtils.hasText(patch.getModel())) existing.setModel(patch.getModel());
        if (StringUtils.hasText(patch.getDeviceType())) existing.setDeviceType(patch.getDeviceType());
        if (patch.getLineId() != null) existing.setLineId(patch.getLineId());
        if (StringUtils.hasText(patch.getLocation())) existing.setLocation(patch.getLocation());
        if (patch.getMaintenanceCycleDays() != null) existing.setMaintenanceCycleDays(patch.getMaintenanceCycleDays());
        if (patch.getHeartbeatTimeoutSec() != null) existing.setHeartbeatTimeoutSec(patch.getHeartbeatTimeoutSec());
        if (patch.getEnabled() != null) existing.setEnabled(patch.getEnabled());
        existing.setUpdatedBy(SecurityUtils.getCurrentUserId());
        existing.setUpdatedAt(LocalDateTime.now());
        deviceMapper.updateById(existing);
        auditLogService.record("DEVICE", "UPDATE", "PUT", "/api/devices/" + id, "更新设备配置: " + existing.getDeviceCode());
        return existing;
    }

    @Transactional
    public void updateOnlineStatus(Device device, String newStatus, String reason, Long operatorId) {
        String oldStatus = device.getOnlineStatus();
        if (newStatus.equals(oldStatus)) {
            return;
        }
        device.setOnlineStatus(newStatus);
        device.setUpdatedAt(LocalDateTime.now());
        deviceMapper.updateById(device);
        recordStatusChange(device.getId(), oldStatus, newStatus, reason, operatorId);
        webSocketHandler.broadcast("DEVICE_STATUS", Map.of(
                "deviceId", device.getId(),
                "deviceCode", device.getDeviceCode(),
                "fromStatus", oldStatus,
                "toStatus", newStatus,
                "reason", reason
        ));
    }

    public List<DeviceMetric> listMetrics(Long deviceId) {
        return deviceMetricMapper.selectList(new LambdaQueryWrapper<DeviceMetric>()
                .eq(DeviceMetric::getDeviceId, deviceId)
                .orderByAsc(DeviceMetric::getId));
    }

    public DeviceMetric findMetric(Long deviceId, String metricCode) {
        return deviceMetricMapper.selectOne(new LambdaQueryWrapper<DeviceMetric>()
                .eq(DeviceMetric::getDeviceId, deviceId)
                .eq(DeviceMetric::getMetricCode, metricCode));
    }

    public List<DeviceStatusHistory> listStatusHistory(Long deviceId) {
        return statusHistoryMapper.selectList(new LambdaQueryWrapper<DeviceStatusHistory>()
                .eq(DeviceStatusHistory::getDeviceId, deviceId)
                .orderByDesc(DeviceStatusHistory::getOccurredAt)
                .last("LIMIT 50"));
    }

    private void recordStatusChange(Long deviceId, String fromStatus, String toStatus, String reason, Long operatorId) {
        DeviceStatusHistory history = new DeviceStatusHistory();
        history.setDeviceId(deviceId);
        history.setFromStatus(fromStatus);
        history.setToStatus(toStatus);
        history.setReason(reason);
        history.setOperatorId(operatorId);
        history.setOccurredAt(LocalDateTime.now());
        statusHistoryMapper.insert(history);
    }

    private void insertDefaultMetric(Long deviceId, String code, String name, String unit,
                                     double minValid, double maxValid, double normalLow, double normalHigh) {
        DeviceMetric metric = new DeviceMetric();
        metric.setDeviceId(deviceId);
        metric.setMetricCode(code);
        metric.setMetricName(name);
        metric.setUnit(unit);
        metric.setMinValid(BigDecimal.valueOf(minValid));
        metric.setMaxValid(BigDecimal.valueOf(maxValid));
        metric.setNormalLow(BigDecimal.valueOf(normalLow));
        metric.setNormalHigh(BigDecimal.valueOf(normalHigh));
        metric.setSampleSec(2);
        metric.setCreatedAt(LocalDateTime.now());
        metric.setUpdatedAt(LocalDateTime.now());
        deviceMetricMapper.insert(metric);
    }
}
