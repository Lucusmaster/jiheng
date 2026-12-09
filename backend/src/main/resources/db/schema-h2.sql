-- H2 (MySQL Compatibility Mode) Schema matching sql/01_init.sql

CREATE TABLE IF NOT EXISTS sys_user (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  username       VARCHAR(64)  NOT NULL,
  password_hash  VARCHAR(128) NOT NULL,
  real_name      VARCHAR(64)  NOT NULL,
  email          VARCHAR(128) NULL,
  phone          VARCHAR(32)  NULL,
  status         TINYINT      NOT NULL DEFAULT 1,
  deleted        TINYINT      NOT NULL DEFAULT 0,
  created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_sys_user_username UNIQUE (username)
);

CREATE TABLE IF NOT EXISTS sys_role (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  role_code      VARCHAR(32)  NOT NULL,
  role_name      VARCHAR(64)  NOT NULL,
  description    VARCHAR(255) NULL,
  created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_sys_role_code UNIQUE (role_code)
);

CREATE TABLE IF NOT EXISTS sys_user_role (
  id             BIGINT    NOT NULL AUTO_INCREMENT,
  user_id        BIGINT    NOT NULL,
  role_id        BIGINT    NOT NULL,
  created_at     TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_user_role UNIQUE (user_id, role_id)
);

CREATE TABLE IF NOT EXISTS operation_log (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  user_id        BIGINT       NULL,
  username       VARCHAR(64)  NULL,
  module         VARCHAR(64)  NOT NULL,
  action         VARCHAR(64)  NOT NULL,
  http_method    VARCHAR(16)  NULL,
  request_uri    VARCHAR(255) NULL,
  result_status  VARCHAR(16)  NOT NULL DEFAULT 'SUCCESS',
  cost_ms        INT          NOT NULL DEFAULT 0,
  client_ip      VARCHAR(64)  NULL,
  detail         VARCHAR(512) NULL,
  created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS production_line (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  line_code      VARCHAR(64)  NOT NULL,
  line_name      VARCHAR(128) NOT NULL,
  workshop       VARCHAR(128) NOT NULL,
  manager_id     BIGINT       NULL,
  status         TINYINT      NOT NULL DEFAULT 1,
  deleted        TINYINT      NOT NULL DEFAULT 0,
  created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_production_line_code UNIQUE (line_code)
);

CREATE TABLE IF NOT EXISTS device (
  id                      BIGINT       NOT NULL AUTO_INCREMENT,
  device_code             VARCHAR(64)  NOT NULL,
  device_name             VARCHAR(128) NOT NULL,
  model                   VARCHAR(64)  NOT NULL,
  device_type             VARCHAR(64)  NOT NULL,
  line_id                 BIGINT       NOT NULL,
  location                VARCHAR(128) NOT NULL,
  maintenance_cycle_days  INT          NOT NULL DEFAULT 30,
  heartbeat_timeout_sec   INT          NOT NULL DEFAULT 30,
  enabled                 TINYINT      NOT NULL DEFAULT 1,
  online_status           VARCHAR(16)  NOT NULL DEFAULT 'OFFLINE',
  last_seen_at            TIMESTAMP(3) NULL,
  last_maintenance_at     TIMESTAMP    NULL,
  deleted                 TINYINT      NOT NULL DEFAULT 0,
  created_by              BIGINT       NULL,
  updated_by              BIGINT       NULL,
  created_at              TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at              TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_device_code UNIQUE (device_code)
);

CREATE TABLE IF NOT EXISTS device_metric (
  id             BIGINT        NOT NULL AUTO_INCREMENT,
  device_id      BIGINT        NOT NULL,
  metric_code    VARCHAR(64)   NOT NULL,
  metric_name    VARCHAR(64)   NOT NULL,
  unit           VARCHAR(32)   NOT NULL,
  min_valid      DECIMAL(14,4) NULL,
  max_valid      DECIMAL(14,4) NULL,
  normal_low     DECIMAL(14,4) NULL,
  normal_high    DECIMAL(14,4) NULL,
  sample_sec     INT           NOT NULL DEFAULT 5,
  created_at     TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at     TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_device_metric UNIQUE (device_id, metric_code)
);

CREATE TABLE IF NOT EXISTS device_status_history (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  device_id      BIGINT       NOT NULL,
  from_status    VARCHAR(16)  NOT NULL,
  to_status      VARCHAR(16)  NOT NULL,
  reason         VARCHAR(255) NOT NULL,
  operator_id    BIGINT       NULL,
  occurred_at    TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS telemetry_record (
  id               BIGINT        NOT NULL AUTO_INCREMENT,
  msg_id           VARCHAR(64)   NOT NULL,
  device_id        BIGINT        NOT NULL,
  device_code      VARCHAR(64)   NOT NULL,
  metric_code      VARCHAR(64)   NOT NULL,
  metric_value     DECIMAL(14,4) NOT NULL,
  unit             VARCHAR(32)   NOT NULL DEFAULT '',
  collected_at     TIMESTAMP(3)  NOT NULL,
  received_at      TIMESTAMP(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP,
  ingest_delay_ms  BIGINT        NOT NULL DEFAULT 0,
  is_out_of_order  TINYINT       NOT NULL DEFAULT 0,
  quality_status   VARCHAR(16)   NOT NULL DEFAULT 'VALID',
  raw_payload      TEXT          NULL,
  PRIMARY KEY (id),
  CONSTRAINT uk_telemetry_msg_id UNIQUE (msg_id)
);
CREATE INDEX IF NOT EXISTS idx_telemetry_dev_metric_time ON telemetry_record (device_id, metric_code, collected_at);

CREATE TABLE IF NOT EXISTS alert_rule (
  id                  BIGINT        NOT NULL AUTO_INCREMENT,
  rule_name           VARCHAR(128)  NOT NULL,
  device_id           BIGINT        NULL,
  device_type         VARCHAR(64)   NULL,
  metric_code         VARCHAR(64)   NOT NULL,
  operator_type       VARCHAR(16)   NOT NULL,
  threshold_value     DECIMAL(14,4) NOT NULL,
  threshold_secondary DECIMAL(14,4) NULL,
  duration_seconds    INT           NOT NULL DEFAULT 0,
  consecutive_count   INT           NOT NULL DEFAULT 3,
  severity            VARCHAR(16)   NOT NULL DEFAULT 'WARNING',
  escalate_after_min  INT           NOT NULL DEFAULT 30,
  enabled             TINYINT       NOT NULL DEFAULT 1,
  deleted             TINYINT       NOT NULL DEFAULT 0,
  created_by          BIGINT        NULL,
  updated_by          BIGINT        NULL,
  created_at          TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at          TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS alert_event (
  id                   BIGINT        NOT NULL AUTO_INCREMENT,
  alert_no             VARCHAR(64)   NOT NULL,
  rule_id              BIGINT        NOT NULL,
  device_id            BIGINT        NOT NULL,
  metric_code          VARCHAR(64)   NOT NULL,
  trigger_value        DECIMAL(14,4) NOT NULL,
  threshold_value      DECIMAL(14,4) NOT NULL,
  severity             VARCHAR(16)   NOT NULL,
  status               VARCHAR(16)   NOT NULL DEFAULT 'OPEN',
  trigger_reason       VARCHAR(255)  NOT NULL,
  triggered_at         TIMESTAMP(3)  NOT NULL,
  alert_latency_ms     BIGINT        NOT NULL DEFAULT 0,
  acknowledged_by      BIGINT        NULL,
  acknowledged_at      TIMESTAMP     NULL,
  escalated_at         TIMESTAMP     NULL,
  resolved_at          TIMESTAMP     NULL,
  close_remark         VARCHAR(255)  NULL,
  maintenance_order_id BIGINT        NULL,
  created_at           TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at           TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_alert_no UNIQUE (alert_no)
);

CREATE TABLE IF NOT EXISTS maintenance_order (
  id               BIGINT       NOT NULL AUTO_INCREMENT,
  order_no         VARCHAR(64)  NOT NULL,
  alert_event_id   BIGINT       NULL,
  device_id        BIGINT       NOT NULL,
  title            VARCHAR(128) NOT NULL,
  priority         VARCHAR(16)  NOT NULL DEFAULT 'MEDIUM',
  status           VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
  assignee_id      BIGINT       NULL,
  created_by       BIGINT       NOT NULL,
  fault_reason     VARCHAR(512) NULL,
  resolution_steps TEXT         NULL,
  spare_parts      VARCHAR(512) NULL,
  assigned_at      TIMESTAMP    NULL,
  started_at       TIMESTAMP    NULL,
  completed_at     TIMESTAMP    NULL,
  repair_minutes   INT          NULL,
  created_at       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at       TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_order_no UNIQUE (order_no)
);

CREATE TABLE IF NOT EXISTS maintenance_history (
  id             BIGINT       NOT NULL AUTO_INCREMENT,
  order_id       BIGINT       NOT NULL,
  from_status    VARCHAR(16)  NOT NULL,
  to_status      VARCHAR(16)  NOT NULL,
  operator_id    BIGINT       NOT NULL,
  remark         VARCHAR(512) NULL,
  created_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS model_prediction (
  id                   BIGINT       NOT NULL AUTO_INCREMENT,
  device_id            BIGINT       NOT NULL,
  algorithm_version    VARCHAR(64)  NOT NULL,
  risk_score           DECIMAL(5,2) NOT NULL,
  risk_level           VARCHAR(16)  NOT NULL,
  window_minutes       INT          NOT NULL DEFAULT 15,
  explainable_factors  TEXT         NOT NULL,
  recommendation       VARCHAR(512) NOT NULL,
  review_status        VARCHAR(16)  NOT NULL DEFAULT 'UNREVIEWED',
  reviewed_by          BIGINT       NULL,
  reviewed_at          TIMESTAMP    NULL,
  predicted_at         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);
