package com.iiot.pm.modules.device.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("device")
public class Device {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String deviceCode;
    private String deviceName;
    private String model;
    private String deviceType;
    private Long lineId;
    private String location;
    private Integer maintenanceCycleDays;
    private Integer heartbeatTimeoutSec;
    private Integer enabled;
    private String onlineStatus;
    private LocalDateTime lastSeenAt;
    private LocalDateTime lastMaintenanceAt;
    @TableLogic
    private Integer deleted;
    private Long createdBy;
    private Long updatedBy;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
