package com.iiot.pm.modules.telemetry.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LatestMetricVO {
    private Long deviceId;
    private String deviceCode;
    private String metricCode;
    private String metricName;
    private BigDecimal value;
    private String unit;
    private LocalDateTime collectedAt;
    private LocalDateTime receivedAt;
    private Long ingestDelayMs;
    private BigDecimal normalLow;
    private BigDecimal normalHigh;
}
