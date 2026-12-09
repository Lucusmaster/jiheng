package com.iiot.pm.modules.alert.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("alert_event")
public class AlertEvent {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String alertNo;
    private Long ruleId;
    private Long deviceId;
    private String metricCode;
    private BigDecimal triggerValue;
    private BigDecimal thresholdValue;
    private String severity;
    private String status; // OPEN, ACKNOWLEDGED, ESCALATED, RESOLVED, CLOSED
    private String triggerReason;
    private LocalDateTime triggeredAt;
    private Long alertLatencyMs;
    private Long acknowledgedBy;
    private LocalDateTime acknowledgedAt;
    private LocalDateTime escalatedAt;
    private LocalDateTime resolvedAt;
    private String closeRemark;
    private Long maintenanceOrderId;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
