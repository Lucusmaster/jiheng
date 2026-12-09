package com.iiot.pm.modules.device.controller;

import com.iiot.pm.common.api.PageResult;
import com.iiot.pm.common.api.Result;
import com.iiot.pm.modules.device.entity.Device;
import com.iiot.pm.modules.device.entity.DeviceMetric;
import com.iiot.pm.modules.device.entity.DeviceStatusHistory;
import com.iiot.pm.modules.device.entity.ProductionLine;
import com.iiot.pm.modules.device.service.DeviceService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class DeviceController {

    private final DeviceService deviceService;

    @GetMapping("/production-lines")
    public Result<List<ProductionLine>> listLines() {
        return Result.ok(deviceService.listLines());
    }

    @GetMapping("/devices")
    public Result<PageResult<Device>> pageDevices(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long lineId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String deviceType,
            @RequestParam(defaultValue = "id") String sortBy,
            @RequestParam(defaultValue = "asc") String sortDir) {
        return Result.ok(deviceService.pageDevices(page, size, keyword, lineId, status, deviceType, sortBy, sortDir));
    }

    @GetMapping("/devices/{id}")
    public Result<Device> detail(@PathVariable Long id) {
        return Result.ok(deviceService.getByIdOrThrow(id));
    }

    @PostMapping("/devices")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Device> register(@Valid @RequestBody DeviceCreateRequest req) {
        Device device = new Device();
        device.setDeviceCode(req.getDeviceCode().trim());
        device.setDeviceName(req.getDeviceName().trim());
        device.setModel(req.getModel().trim());
        device.setDeviceType(req.getDeviceType().trim());
        device.setLineId(req.getLineId());
        device.setLocation(req.getLocation().trim());
        device.setMaintenanceCycleDays(req.getMaintenanceCycleDays());
        device.setHeartbeatTimeoutSec(req.getHeartbeatTimeoutSec());
        device.setEnabled(req.getEnabled());
        return Result.ok("设备注册成功", deviceService.registerDevice(device));
    }

    @PutMapping("/devices/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public Result<Device> update(@PathVariable Long id, @RequestBody Device patch) {
        return Result.ok("设备更新成功", deviceService.updateDevice(id, patch));
    }

    @GetMapping("/devices/{id}/metrics")
    public Result<List<DeviceMetric>> metrics(@PathVariable Long id) {
        deviceService.getByIdOrThrow(id);
        return Result.ok(deviceService.listMetrics(id));
    }

    @GetMapping("/devices/{id}/status-history")
    public Result<List<DeviceStatusHistory>> statusHistory(@PathVariable Long id) {
        deviceService.getByIdOrThrow(id);
        return Result.ok(deviceService.listStatusHistory(id));
    }

    @Data
    public static class DeviceCreateRequest {
        @NotBlank(message = "设备编码不能为空")
        private String deviceCode;
        @NotBlank(message = "设备名称不能为空")
        private String deviceName;
        @NotBlank(message = "设备型号不能为空")
        private String model;
        @NotBlank(message = "设备类型不能为空")
        private String deviceType;
        @NotNull(message = "所属产线不能为空")
        private Long lineId;
        @NotBlank(message = "安装位置不能为空")
        private String location;
        private Integer maintenanceCycleDays = 30;
        private Integer heartbeatTimeoutSec = 30;
        private Integer enabled = 1;
    }
}
