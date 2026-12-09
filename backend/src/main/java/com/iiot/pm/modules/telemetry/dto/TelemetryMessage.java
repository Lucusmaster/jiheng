package com.iiot.pm.modules.telemetry.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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
public class TelemetryMessage {
    @NotBlank(message = "消息唯一标识 msgId 不能为空")
    private String msgId;
    @NotBlank(message = "设备编码 deviceCode 不能为空")
    private String deviceCode;
    @NotBlank(message = "指标编码 metricCode 不能为空")
    private String metricCode;
    @NotNull(message = "指标数值 value 不能为空")
    private BigDecimal value;
    private String unit;
    @NotNull(message = "采集时间 collectedAt 不能为空")
    private LocalDateTime collectedAt;
}
