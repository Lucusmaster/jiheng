-- =========================================================
-- 项目 3：工业物联网设备监控与预测性维护平台
-- 数据库初始化脚本（MySQL 8.0 / utf8mb4）
-- 设计说明：
--   1. 所有核心表含主键、唯一约束、查询索引与审计字段
--   2. 采用逻辑关联 + 索引策略，便于演进与批量写入性能
--   3. telemetry_record 通过 msg_id 唯一键保障数据库级幂等去重，
--      并建立 (device_id, metric_code, collected_at) 联合索引支撑区间查询
-- =========================================================

CREATE DATABASE IF NOT EXISTS iiot_pm
  DEFAULT CHARACTER SET utf8mb4
  DEFAULT COLLATE utf8mb4_0900_ai_ci;

USE iiot_pm;

-- ---------------------------------------------------------
-- 1. 权限与审计模块
-- ---------------------------------------------------------
CREATE TABLE IF NOT EXISTS sys_user (
  id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '用户ID',
  username       VARCHAR(64)  NOT NULL COMMENT '登录账号',
  password_hash  VARCHAR(128) NOT NULL COMMENT 'BCrypt密码哈希（演示账号由启动器按环境变量初始化）',
  real_name      VARCHAR(64)  NOT NULL COMMENT '姓名',
  email          VARCHAR(128) NULL     COMMENT '邮箱',
  phone          VARCHAR(32)  NULL     COMMENT '脱敏手机号',
  status         TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1启用 0停用',
  deleted        TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0否 1是',
  created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_user_username (username),
  KEY idx_sys_user_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统用户表';

CREATE TABLE IF NOT EXISTS sys_role (
  id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '角色ID',
  role_code      VARCHAR(32)  NOT NULL COMMENT '角色编码：ADMIN/ENGINEER/TECHNICIAN/SUPERVISOR',
  role_name      VARCHAR(64)  NOT NULL COMMENT '角色名称',
  description    VARCHAR(255) NULL     COMMENT '职责说明',
  created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_sys_role_code (role_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统角色表';

CREATE TABLE IF NOT EXISTS sys_user_role (
  id             BIGINT   NOT NULL AUTO_INCREMENT,
  user_id        BIGINT   NOT NULL COMMENT '用户ID',
  role_id        BIGINT   NOT NULL COMMENT '角色ID',
  created_at     DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user_role (user_id, role_id),
  KEY idx_user_role_role_id (role_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户角色关联表';

CREATE TABLE IF NOT EXISTS operation_log (
  id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '日志ID',
  user_id        BIGINT       NULL     COMMENT '操作人ID',
  username       VARCHAR(64)  NULL     COMMENT '操作人账号',
  module         VARCHAR(64)  NOT NULL COMMENT '业务模块',
  action         VARCHAR(64)  NOT NULL COMMENT '操作行为',
  http_method    VARCHAR(16)  NULL     COMMENT 'HTTP方法',
  request_uri    VARCHAR(255) NULL     COMMENT '请求路径',
  result_status  VARCHAR(16)  NOT NULL DEFAULT 'SUCCESS' COMMENT 'SUCCESS/FAIL',
  cost_ms        INT          NOT NULL DEFAULT 0 COMMENT '耗时(ms)',
  client_ip      VARCHAR(64)  NULL     COMMENT '客户端IP',
  detail         VARCHAR(512) NULL     COMMENT '摘要说明（已脱敏）',
  created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_oplog_user_time (user_id, created_at),
  KEY idx_oplog_module_time (module, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='关键操作审计日志表';

-- ---------------------------------------------------------
-- 2. 产线与设备资产模块
-- ---------------------------------------------------------
CREATE TABLE IF NOT EXISTS production_line (
  id             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '产线ID',
  line_code      VARCHAR(64)  NOT NULL COMMENT '产线唯一编码',
  line_name      VARCHAR(128) NOT NULL COMMENT '产线名称',
  workshop       VARCHAR(128) NOT NULL COMMENT '所属车间',
  manager_id     BIGINT       NULL     COMMENT '负责人ID',
  status         TINYINT      NOT NULL DEFAULT 1 COMMENT '1运行 0停线',
  deleted        TINYINT      NOT NULL DEFAULT 0,
  created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_production_line_code (line_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='产线表';

CREATE TABLE IF NOT EXISTS device (
  id                      BIGINT       NOT NULL AUTO_INCREMENT COMMENT '设备ID',
  device_code             VARCHAR(64)  NOT NULL COMMENT '设备唯一编码（MQTT标识）',
  device_name             VARCHAR(128) NOT NULL COMMENT '设备名称',
  model                   VARCHAR(64)  NOT NULL COMMENT '设备型号',
  device_type             VARCHAR(64)  NOT NULL COMMENT '设备类型：MOTOR/PUMP/CNC/COMPRESSOR等',
  line_id                 BIGINT       NOT NULL COMMENT '所属产线ID',
  location                VARCHAR(128) NOT NULL COMMENT '安装位置',
  maintenance_cycle_days  INT          NOT NULL DEFAULT 30 COMMENT '维护周期（天）',
  heartbeat_timeout_sec   INT          NOT NULL DEFAULT 30 COMMENT '离线判定超时（秒）',
  enabled                 TINYINT      NOT NULL DEFAULT 1 COMMENT '管理启停：1启用 0停用',
  online_status           VARCHAR(16)  NOT NULL DEFAULT 'OFFLINE' COMMENT 'ONLINE/OFFLINE/FAULT/MAINTENANCE',
  last_seen_at            DATETIME(3)  NULL     COMMENT '最后有效遥测采集时间',
  last_maintenance_at     DATETIME     NULL     COMMENT '上次维保时间',
  deleted                 TINYINT      NOT NULL DEFAULT 0,
  created_by              BIGINT       NULL,
  updated_by              BIGINT       NULL,
  created_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at              DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_device_code (device_code),
  KEY idx_device_line_status (line_id, online_status),
  KEY idx_device_last_seen (online_status, last_seen_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='工业设备档案表';

CREATE TABLE IF NOT EXISTS device_metric (
  id             BIGINT        NOT NULL AUTO_INCREMENT COMMENT '指标ID',
  device_id      BIGINT        NOT NULL COMMENT '设备ID',
  metric_code    VARCHAR(64)   NOT NULL COMMENT '指标编码：temperature/vibration/current/rpm',
  metric_name    VARCHAR(64)   NOT NULL COMMENT '指标中文名',
  unit           VARCHAR(32)   NOT NULL COMMENT '计量单位：℃/mm/s/A/rpm',
  min_valid      DECIMAL(14,4) NULL     COMMENT '物理有效下限（越界判无效数据）',
  max_valid      DECIMAL(14,4) NULL     COMMENT '物理有效上限（越界判无效数据）',
  normal_low     DECIMAL(14,4) NULL     COMMENT '正常运行下限',
  normal_high    DECIMAL(14,4) NULL     COMMENT '正常运行上限',
  sample_sec     INT           NOT NULL DEFAULT 5 COMMENT '建议采集周期（秒）',
  created_at     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_device_metric (device_id, metric_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='设备采集指标定义表';

CREATE TABLE IF NOT EXISTS device_status_history (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  device_id      BIGINT       NOT NULL COMMENT '设备ID',
  from_status    VARCHAR(16)  NOT NULL COMMENT '变更前状态',
  to_status      VARCHAR(16)  NOT NULL COMMENT '变更后状态',
  reason         VARCHAR(255) NOT NULL COMMENT '变更原因（如心跳超时/恢复上报/进入维修）',
  operator_id    BIGINT       NULL     COMMENT '操作人ID（系统触发为NULL）',
  occurred_at    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  KEY idx_dsh_device_time (device_id, occurred_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='设备状态历史表';

-- ---------------------------------------------------------
-- 3. 遥测数据接入模块
-- ---------------------------------------------------------
CREATE TABLE IF NOT EXISTS telemetry_record (
  id               BIGINT        NOT NULL AUTO_INCREMENT COMMENT '遥测记录ID',
  msg_id           VARCHAR(64)   NOT NULL COMMENT '消息全局唯一ID（幂等去重键）',
  device_id        BIGINT        NOT NULL COMMENT '设备ID',
  device_code      VARCHAR(64)   NOT NULL COMMENT '设备编码冗余',
  metric_code      VARCHAR(64)   NOT NULL COMMENT '指标编码',
  metric_value     DECIMAL(14,4) NOT NULL COMMENT '指标数值',
  unit             VARCHAR(32)   NOT NULL DEFAULT '' COMMENT '单位',
  collected_at     DATETIME(3)   NOT NULL COMMENT '设备采集时间（业务时间）',
  received_at      DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '平台接收时间',
  ingest_delay_ms  BIGINT        NOT NULL DEFAULT 0 COMMENT '采集到入库延迟（毫秒）',
  is_out_of_order  TINYINT       NOT NULL DEFAULT 0 COMMENT '是否乱序消息：0否 1是',
  quality_status   VARCHAR(16)   NOT NULL DEFAULT 'VALID' COMMENT 'VALID/INVALID/OUTLIER',
  raw_payload      JSON          NULL     COMMENT '原始MQTT报文',
  PRIMARY KEY (id),
  UNIQUE KEY uk_telemetry_msg_id (msg_id),
  KEY idx_telemetry_dev_metric_time (device_id, metric_code, collected_at),
  KEY idx_telemetry_collected_at (collected_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='设备遥测记录表';

-- ---------------------------------------------------------
-- 4. 告警规则与告警事件模块
-- ---------------------------------------------------------
CREATE TABLE IF NOT EXISTS alert_rule (
  id                  BIGINT        NOT NULL AUTO_INCREMENT COMMENT '规则ID',
  rule_name           VARCHAR(128)  NOT NULL COMMENT '规则名称',
  device_id           BIGINT        NULL     COMMENT '指定设备ID（NULL表示按设备类型生效）',
  device_type         VARCHAR(64)   NULL     COMMENT '适用设备类型',
  metric_code         VARCHAR(64)   NOT NULL COMMENT '监控指标编码',
  operator_type       VARCHAR(16)   NOT NULL COMMENT 'GT/GTE/LT/LTE/BETWEEN_OUT',
  threshold_value     DECIMAL(14,4) NOT NULL COMMENT '主阈值',
  threshold_secondary DECIMAL(14,4) NULL     COMMENT '副阈值（区间规则使用）',
  duration_seconds    INT           NOT NULL DEFAULT 0 COMMENT '持续时长防抖（秒，0表示不按时长）',
  consecutive_count   INT           NOT NULL DEFAULT 3 COMMENT '连续命中次数防抖',
  severity            VARCHAR(16)   NOT NULL DEFAULT 'WARNING' COMMENT 'INFO/WARNING/CRITICAL',
  escalate_after_min  INT           NOT NULL DEFAULT 30 COMMENT '未确认自动升级分钟数',
  enabled             TINYINT       NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
  deleted             TINYINT       NOT NULL DEFAULT 0,
  created_by          BIGINT        NULL,
  updated_by          BIGINT        NULL,
  created_at          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_rule_device_metric (device_id, metric_code, enabled),
  KEY idx_rule_type_metric (device_type, metric_code, enabled)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='告警规则表';

CREATE TABLE IF NOT EXISTS alert_event (
  id                  BIGINT        NOT NULL AUTO_INCREMENT COMMENT '告警事件ID',
  alert_no            VARCHAR(64)   NOT NULL COMMENT '告警编号',
  rule_id             BIGINT        NOT NULL COMMENT '命中规则ID',
  device_id           BIGINT        NOT NULL COMMENT '设备ID',
  metric_code         VARCHAR(64)   NOT NULL COMMENT '触发指标',
  trigger_value       DECIMAL(14,4) NOT NULL COMMENT '触发时数值',
  threshold_value     DECIMAL(14,4) NOT NULL COMMENT '当时规则阈值快照',
  severity            VARCHAR(16)   NOT NULL COMMENT 'INFO/WARNING/CRITICAL',
  status              VARCHAR(16)   NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/ACKNOWLEDGED/ESCALATED/RESOLVED/CLOSED',
  trigger_reason      VARCHAR(255)  NOT NULL COMMENT '触发依据（含防抖持续时间/次数）',
  triggered_at        DATETIME(3)   NOT NULL COMMENT '告警触发时间（基于采集时间）',
  alert_latency_ms    BIGINT        NOT NULL DEFAULT 0 COMMENT '端到端告警延迟（采集到告警生成ms）',
  acknowledged_by     BIGINT        NULL     COMMENT '确认人ID',
  acknowledged_at     DATETIME      NULL     COMMENT '确认时间',
  escalated_at        DATETIME      NULL     COMMENT '升级时间',
  resolved_at         DATETIME      NULL     COMMENT '恢复/关闭时间',
  close_remark        VARCHAR(255)  NULL     COMMENT '关闭备注',
  maintenance_order_id BIGINT       NULL     COMMENT '关联维修工单ID',
  created_at          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at          DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_alert_no (alert_no),
  KEY idx_alert_device_status (device_id, status, triggered_at),
  KEY idx_alert_rule_open (rule_id, device_id, status),
  KEY idx_alert_triggered_at (triggered_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='告警事件表';

-- ---------------------------------------------------------
-- 5. 维修工单与流转记录模块
-- ---------------------------------------------------------
CREATE TABLE IF NOT EXISTS maintenance_order (
  id               BIGINT       NOT NULL AUTO_INCREMENT COMMENT '工单ID',
  order_no         VARCHAR(64)  NOT NULL COMMENT '工单编号',
  alert_event_id   BIGINT       NULL     COMMENT '来源告警ID（可为空，支持预防性巡检工单）',
  device_id        BIGINT       NOT NULL COMMENT '设备ID',
  title            VARCHAR(128) NOT NULL COMMENT '工单标题',
  priority         VARCHAR(16)  NOT NULL DEFAULT 'MEDIUM' COMMENT 'LOW/MEDIUM/HIGH/URGENT',
  status           VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/ASSIGNED/IN_PROGRESS/COMPLETED/CLOSED/CANCELLED',
  assignee_id      BIGINT       NULL     COMMENT '指派维修人员ID',
  created_by       BIGINT       NOT NULL COMMENT '创建人ID',
  fault_reason     VARCHAR(512) NULL     COMMENT '故障根因',
  resolution_steps TEXT         NULL     COMMENT '维修处理步骤',
  spare_parts      VARCHAR(512) NULL     COMMENT '消耗备件清单',
  assigned_at      DATETIME     NULL     COMMENT '派单时间',
  started_at       DATETIME     NULL     COMMENT '开始维修时间',
  completed_at     DATETIME     NULL     COMMENT '完工时间',
  repair_minutes   INT          NULL     COMMENT '修复耗时（分钟，用于MTTR统计）',
  created_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_order_no (order_no),
  KEY idx_order_device_status (device_id, status),
  KEY idx_order_assignee_status (assignee_id, status),
  KEY idx_order_alert_id (alert_event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='设备维修工单表';

CREATE TABLE IF NOT EXISTS maintenance_history (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  order_id       BIGINT       NOT NULL COMMENT '工单ID',
  from_status    VARCHAR(16)  NOT NULL COMMENT '变更前状态',
  to_status      VARCHAR(16)  NOT NULL COMMENT '变更后状态',
  operator_id    BIGINT       NOT NULL COMMENT '操作人ID',
  remark         VARCHAR(512) NULL     COMMENT '处理记录/备注',
  created_at     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_mh_order_time (order_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='维修工单流转历史表';

-- ---------------------------------------------------------
-- 6. 预测性维护评估模块
-- ---------------------------------------------------------
CREATE TABLE IF NOT EXISTS model_prediction (
  id                   BIGINT       NOT NULL AUTO_INCREMENT COMMENT '预测记录ID',
  device_id            BIGINT       NOT NULL COMMENT '设备ID',
  algorithm_version    VARCHAR(64)  NOT NULL COMMENT '算法/模型版本，如 zscore-slope-v1.0',
  risk_score           DECIMAL(5,2) NOT NULL COMMENT '风险评分（0.00 ~ 100.00）',
  risk_level           VARCHAR(16)  NOT NULL COMMENT 'LOW/MEDIUM/HIGH',
  window_minutes       INT          NOT NULL DEFAULT 15 COMMENT '分析滑动时间窗口（分钟）',
  explainable_factors  JSON         NOT NULL COMMENT '可解释指标依据（Z-Score、斜率、贡献分等）',
  recommendation       VARCHAR(512) NOT NULL COMMENT '辅助维护建议（明确标明需人工复核）',
  review_status        VARCHAR(16)  NOT NULL DEFAULT 'UNREVIEWED' COMMENT 'UNREVIEWED/CONFIRMED/DISMISSED',
  reviewed_by          BIGINT       NULL     COMMENT '人工复核人ID',
  reviewed_at          DATETIME     NULL     COMMENT '复核时间',
  predicted_at         DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_pred_device_time (device_id, predicted_at),
  KEY idx_pred_risk_level (risk_level, predicted_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='设备预测性维护风险记录表';
