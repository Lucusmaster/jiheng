package com.iiot.pm.modules.alert.controller;

import com.iiot.pm.common.api.PageResult;
import com.iiot.pm.common.api.Result;
import com.iiot.pm.modules.alert.entity.AlertRule;
import com.iiot.pm.modules.alert.service.AlertRuleService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

@RestController
@RequestMapping("/api/alert-rules")
@RequiredArgsConstructor
public class AlertRuleController {

    private final AlertRuleService alertRuleService;

    @GetMapping
    public Result<PageResult<AlertRule>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String metricCode,
            @RequestParam(required = false) String severity,
            @RequestParam(required = false) Integer enabled) {
        return Result.ok(alertRuleService.pageRules(page, size, metricCode, severity, enabled));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER')")
    public Result<AlertRule> create(@Valid @RequestBody AlertRuleCreateRequest req) {
        AlertRule rule = new AlertRule();
        rule.setRuleName(req.getRuleName().trim());
        rule.setDeviceId(req.getDeviceId());
        rule.setDeviceType(req.getDeviceType());
        rule.setMetricCode(req.getMetricCode().trim());
        rule.setOperatorType(req.getOperatorType());
        rule.setThresholdValue(req.getThresholdValue());
        rule.setThresholdSecondary(req.getThresholdSecondary());
        rule.setDurationSeconds(req.getDurationSeconds());
        rule.setConsecutiveCount(req.getConsecutiveCount());
        rule.setSeverity(req.getSeverity());
        rule.setEscalateAfterMin(req.getEscalateAfterMin());
        rule.setEnabled(req.getEnabled());
        return Result.ok("告警规则创建成功", alertRuleService.createRule(rule));
    }

    @PatchMapping("/{id}/toggle")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER')")
    public Result<AlertRule> toggle(@PathVariable Long id, @RequestParam Integer enabled) {
        return Result.ok(alertRuleService.toggleRule(id, enabled));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','ENGINEER')")
    public Result<Void> delete(@PathVariable Long id) {
        alertRuleService.deleteRule(id);
        return Result.ok();
    }

    @Data
    public static class AlertRuleCreateRequest {
        @NotBlank(message = "规则名称不能为空")
        private String ruleName;
        private Long deviceId;
        private String deviceType;
        @NotBlank(message = "指标编码不能为空")
        private String metricCode;
        @NotBlank(message = "操作符不能为空")
        private String operatorType = "GT";
        @NotNull(message = "阈值不能为空")
        private BigDecimal thresholdValue;
        private BigDecimal thresholdSecondary;
        private Integer durationSeconds = 0;
        private Integer consecutiveCount = 3;
        private String severity = "WARNING";
        private Integer escalateAfterMin = 30;
        private Integer enabled = 1;
    }
}
