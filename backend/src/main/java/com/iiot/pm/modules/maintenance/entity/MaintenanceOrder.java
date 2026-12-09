package com.iiot.pm.modules.maintenance.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("maintenance_order")
public class MaintenanceOrder {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String orderNo;
    private Long alertEventId;
    private Long deviceId;
    private String title;
    private String priority; // LOW, MEDIUM, HIGH, URGENT
    private String status;   // PENDING, ASSIGNED, IN_PROGRESS, COMPLETED, CLOSED, CANCELLED
    private Long assigneeId;
    private Long createdBy;
    private String faultReason;
    private String resolutionSteps;
    private String spareParts;
    private LocalDateTime assignedAt;
    private LocalDateTime startedAt;
    private LocalDateTime completedAt;
    private Integer repairMinutes;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
