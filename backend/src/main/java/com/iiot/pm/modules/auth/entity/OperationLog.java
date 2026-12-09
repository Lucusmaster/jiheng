package com.iiot.pm.modules.auth.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("operation_log")
public class OperationLog {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String username;
    private String module;
    private String action;
    private String httpMethod;
    private String requestUri;
    private String resultStatus;
    private Integer costMs;
    private String clientIp;
    private String detail;
    private LocalDateTime createdAt;
}
