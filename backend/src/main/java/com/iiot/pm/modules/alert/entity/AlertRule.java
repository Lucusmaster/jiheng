package com.iiot.pm.modules.alert.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("alert_rule")
public class AlertRule {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String ruleName;
    private Long deviceId;
    private String deviceType;
    private String metricCode;
    private String operatorType; // GT, GTE, LT, LTE, BETWEEN_OUT
    private BigDecimal thresholdValue;
    private BigDecimal thresholdSecondary;
    private Integer durationSeconds;
    private Integer consecutiveCount;
    private String severity; // INFO, WARNING, CRITICAL
    private Integer escalateAfterMin;
    private Integer enabled;
    @TableLogic
    private Integer deleted;
    private Long createdBy;
    private Long updatedBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
