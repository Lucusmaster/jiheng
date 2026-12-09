package com.iiot.pm.modules.alert.controller;

import com.iiot.pm.common.api.PageResult;
import com.iiot.pm.common.api.Result;
import com.iiot.pm.modules.alert.entity.AlertEvent;
import com.iiot.pm.modules.alert.service.AlertEventService;
import com.iiot.pm.modules.maintenance.entity.MaintenanceOrder;
import com.iiot.pm.modules.maintenance.service.MaintenanceOrderService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/alerts")
@RequiredArgsConstructor
public class AlertEventController {

    private final AlertEventService alertEventService;
    private final MaintenanceOrderService maintenanceOrderService;

    @GetMapping
    public Result<PageResult<AlertEvent>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) Long deviceId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String severity,
            @RequestParam(required = false) String metricCode,
            @RequestParam(defaultValue = "desc") String sortDir) {
        return Result.ok(alertEventService.pageAlerts(page, size, deviceId, status, severity, metricCode, sortDir));
    }

    @PostMapping("/{id}/acknowledge")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER')")
    public Result<AlertEvent> acknowledge(@PathVariable Long id, @RequestBody(required = false) RemarkBody body) {
        return Result.ok("告警已确认", alertEventService.acknowledge(id, body != null ? body.getRemark() : null));
    }

    @PostMapping("/{id}/close")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER')")
    public Result<AlertEvent> close(@PathVariable Long id, @RequestBody(required = false) RemarkBody body) {
        return Result.ok("告警已关闭", alertEventService.close(id, body != null ? body.getRemark() : null));
    }

    @PostMapping("/{id}/convert-order")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER')")
    public Result<MaintenanceOrder> convertToOrder(@PathVariable Long id, @RequestBody(required = false) ConvertOrderBody body) {
        Long assigneeId = body != null ? body.getAssigneeId() : null;
        String remark = body != null ? body.getRemark() : null;
        return Result.ok("已成功转为维修工单", maintenanceOrderService.convertFromAlert(id, assigneeId, remark));
    }

    @Data
    public static class RemarkBody {
        private String remark;
    }

    @Data
    public static class ConvertOrderBody {
        private Long assigneeId;
        private String remark;
    }
}
