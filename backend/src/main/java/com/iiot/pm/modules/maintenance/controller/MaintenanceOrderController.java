package com.iiot.pm.modules.maintenance.controller;

import com.iiot.pm.common.api.PageResult;
import com.iiot.pm.common.api.Result;
import com.iiot.pm.modules.maintenance.entity.MaintenanceHistory;
import com.iiot.pm.modules.maintenance.entity.MaintenanceOrder;
import com.iiot.pm.modules.maintenance.service.MaintenanceOrderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/maintenance-orders")
@RequiredArgsConstructor
public class MaintenanceOrderController {

    private final MaintenanceOrderService maintenanceOrderService;

    @GetMapping
    public Result<PageResult<MaintenanceOrder>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Long deviceId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String priority,
            @RequestParam(required = false) Long assigneeId) {
        return Result.ok(maintenanceOrderService.pageOrders(page, size, deviceId, status, priority, assigneeId));
    }

    @GetMapping("/{id}")
    public Result<MaintenanceOrder> detail(@PathVariable Long id) {
        return Result.ok(maintenanceOrderService.getByIdOrThrow(id));
    }

    @GetMapping("/{id}/history")
    public Result<List<MaintenanceHistory>> history(@PathVariable Long id) {
        return Result.ok(maintenanceOrderService.listHistory(id));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER')")
    public Result<MaintenanceOrder> create(@Valid @RequestBody CreateOrderRequest req) {
        return Result.ok("维修工单创建成功", maintenanceOrderService.createOrder(
                req.getDeviceId(), req.getAlertEventId(), req.getTitle(),
                req.getPriority(), req.getAssigneeId(), req.getRemark()));
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER','TECHNICIAN')")
    public Result<MaintenanceOrder> updateStatus(@PathVariable Long id, @Valid @RequestBody StatusTransitionRequest req) {
        return Result.ok("工单状态更新成功", maintenanceOrderService.transitionStatus(
                id, req.getTargetStatus(), req.getAssigneeId(),
                req.getFaultReason(), req.getResolutionSteps(),
                req.getSpareParts(), req.getRemark()));
    }

    @Data
    public static class CreateOrderRequest {
        @NotNull(message = "设备ID不能为空")
        private Long deviceId;
        private Long alertEventId;
        @NotBlank(message = "工单标题不能为空")
        private String title;
        private String priority = "MEDIUM";
        private Long assigneeId;
        private String remark;
    }

    @Data
    public static class StatusTransitionRequest {
        @NotBlank(message = "目标状态不能为空")
        private String targetStatus;
        private Long assigneeId;
        private String faultReason;
        private String resolutionSteps;
        private String spareParts;
        private String remark;
    }
}
