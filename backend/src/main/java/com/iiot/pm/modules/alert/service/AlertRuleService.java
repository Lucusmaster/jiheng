package com.iiot.pm.modules.alert.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.iiot.pm.common.api.PageResult;
import com.iiot.pm.common.exception.BusinessException;
import com.iiot.pm.modules.alert.entity.AlertRule;
import com.iiot.pm.modules.alert.mapper.AlertRuleMapper;
import com.iiot.pm.modules.auth.security.SecurityUtils;
import com.iiot.pm.modules.auth.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class AlertRuleService {

    private static final Set<String> ALLOWED_OPS = Set.of("GT", "GTE", "LT", "LTE", "BETWEEN_OUT");
    private static final Set<String> ALLOWED_SEVERITIES = Set.of("INFO", "WARNING", "CRITICAL");

    private final AlertRuleMapper alertRuleMapper;
    private final AuditLogService auditLogService;

    public PageResult<AlertRule> pageRules(int page, int size, String metricCode, String severity, Integer enabled) {
        LambdaQueryWrapper<AlertRule> qw = new LambdaQueryWrapper<AlertRule>()
                .eq(StringUtils.hasText(metricCode), AlertRule::getMetricCode, metricCode)
                .eq(StringUtils.hasText(severity), AlertRule::getSeverity, severity)
                .eq(enabled != null, AlertRule::getEnabled, enabled)
                .orderByDesc(AlertRule::getId);
        return PageResult.of(alertRuleMapper.selectPage(new Page<>(page, size), qw));
    }

    public AlertRule createRule(AlertRule rule) {
        String op = rule.getOperatorType() == null ? "GT" : rule.getOperatorType().toUpperCase();
        if (!ALLOWED_OPS.contains(op)) {
            throw new BusinessException("不支持的比较运算符: " + op);
        }
        String severity = rule.getSeverity() == null ? "WARNING" : rule.getSeverity().toUpperCase();
        if (!ALLOWED_SEVERITIES.contains(severity)) {
            throw new BusinessException("不支持的告警级别: " + severity);
        }
        if ("BETWEEN_OUT".equals(op)) {
            if (rule.getThresholdSecondary() == null) {
                throw new BusinessException("区间外告警(BETWEEN_OUT)必须填写次阈值 thresholdSecondary");
            }
            if (rule.getThresholdSecondary().compareTo(rule.getThresholdValue()) <= 0) {
                throw new BusinessException("区间外告警的次阈值(上限)必须大于主阈值(下限)");
            }
        } else {
            // 非区间外运算符不使用次阈值，避免前端切换运算符后残留脏数据
            rule.setThresholdSecondary(null);
        }
        rule.setOperatorType(op);
        rule.setSeverity(severity);
        if (rule.getDurationSeconds() == null || rule.getDurationSeconds() < 0) rule.setDurationSeconds(0);
        if (rule.getConsecutiveCount() == null || rule.getConsecutiveCount() < 1) rule.setConsecutiveCount(1);
        if (rule.getEscalateAfterMin() == null || rule.getEscalateAfterMin() < 1) rule.setEscalateAfterMin(30);
        if (rule.getEnabled() == null) rule.setEnabled(1);
        rule.setCreatedBy(SecurityUtils.getCurrentUserId());
        rule.setUpdatedBy(SecurityUtils.getCurrentUserId());
        rule.setCreatedAt(LocalDateTime.now());
        rule.setUpdatedAt(LocalDateTime.now());
        alertRuleMapper.insert(rule);
        auditLogService.record("ALERT_RULE", "CREATE", "POST", "/api/alert-rules", "创建告警规则: " + rule.getRuleName());
        return rule;
    }

    public AlertRule toggleRule(Long id, Integer enabled) {
        AlertRule rule = alertRuleMapper.selectById(id);
        if (rule == null) {
            throw new BusinessException(404, "告警规则不存在");
        }
        rule.setEnabled(enabled != null && enabled == 1 ? 1 : 0);
        rule.setUpdatedBy(SecurityUtils.getCurrentUserId());
        rule.setUpdatedAt(LocalDateTime.now());
        alertRuleMapper.updateById(rule);
        auditLogService.record("ALERT_RULE", "TOGGLE", "PATCH", "/api/alert-rules/" + id, "切换规则启停: " + rule.getRuleName() + " -> " + rule.getEnabled());
        return rule;
    }

    public void deleteRule(Long id) {
        AlertRule rule = alertRuleMapper.selectById(id);
        if (rule == null) {
            throw new BusinessException(404, "告警规则不存在");
        }
        alertRuleMapper.deleteById(id);
        auditLogService.record("ALERT_RULE", "DELETE", "DELETE", "/api/alert-rules/" + id, "删除告警规则: " + rule.getRuleName());
    }

    public List<AlertRule> findMatchingEnabledRules(Long deviceId, String deviceType, String metricCode) {
        return alertRuleMapper.selectList(new LambdaQueryWrapper<AlertRule>()
                .eq(AlertRule::getEnabled, 1)
                .eq(AlertRule::getMetricCode, metricCode)
                .and(w -> w.eq(AlertRule::getDeviceId, deviceId)
                        .or(w2 -> w2.isNull(AlertRule::getDeviceId).eq(AlertRule::getDeviceType, deviceType))
                        .or(w3 -> w3.isNull(AlertRule::getDeviceId).isNull(AlertRule::getDeviceType))));
    }
}
