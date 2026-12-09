package com.iiot.pm.modules.telemetry.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("telemetry_record")
public class TelemetryRecord {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String msgId;
    private Long deviceId;
    private String deviceCode;
    private String metricCode;
    private BigDecimal metricValue;
    private String unit;
    private LocalDateTime collectedAt;
    private LocalDateTime receivedAt;
    private Long ingestDelayMs;
    private Integer isOutOfOrder;
    private String qualityStatus;
    private String rawPayload;
}
