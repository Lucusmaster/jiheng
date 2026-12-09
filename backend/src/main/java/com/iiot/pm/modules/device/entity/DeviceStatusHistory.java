package com.iiot.pm.modules.device.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("device_status_history")
public class DeviceStatusHistory {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long deviceId;
    private String fromStatus;
    private String toStatus;
    private String reason;
    private Long operatorId;
    private LocalDateTime occurredAt;
}
