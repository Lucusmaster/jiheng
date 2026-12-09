package com.iiot.pm.modules.device.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
@TableName("device_metric")
public class DeviceMetric {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long deviceId;
    private String metricCode;
    private String metricName;
    private String unit;
    private BigDecimal minValid;
    private BigDecimal maxValid;
    private BigDecimal normalLow;
    private BigDecimal normalHigh;
    private Integer sampleSec;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
