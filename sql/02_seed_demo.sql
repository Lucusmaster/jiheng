-- =========================================================
-- 项目 3「机衡」：演示初始化数据（装配一厂 · 输送车间 M-01 ~ M-08）
-- 说明：
--   sys_user.password_hash 写入占位符 __INIT_FROM_ENV__，
--   Spring Boot 启动时由 DemoAccountInitializer 读取 .env 中的
--   DEMO_INIT_PASSWORD 进行 BCrypt 加密回填，避免代码仓库泄露口令。
-- =========================================================

USE iiot_pm;

-- 1. 角色初始化（4种标准角色）
INSERT IGNORE INTO sys_role (id, role_code, role_name, description) VALUES
  (1, 'ADMIN',      '平台管理员', '设备、产线、用户、采集规则和权限管理'),
  (2, 'ENGINEER',   '设备工程师', '查看设备状态、分析趋势、维护告警规则与预测复核'),
  (3, 'TECHNICIAN', '维修人员',   '接收维修工单、填写维修过程、备件与完工结果'),
  (4, 'SUPERVISOR', '生产主管',   '查看设备可用率、停机时长、MTTR和告警统计报表');

-- 2. 演示用户初始化（对应 4 种角色，便于登录认证与越权测试）
INSERT IGNORE INTO sys_user (id, username, password_hash, real_name, email, phone, status) VALUES
  (1, 'admin',      '__INIT_FROM_ENV__', '张明（管理员）',   'admin@demo.local',      '138****0001', 1),
  (2, 'engineer',   '__INIT_FROM_ENV__', '李华（工程师）',   'engineer@demo.local',   '138****0002', 1),
  (3, 'technician', '__INIT_FROM_ENV__', '王强（维修员）',   'tech@demo.local',       '138****0003', 1),
  (4, 'supervisor', '__INIT_FROM_ENV__', '赵敏（生产主管）', 'supervisor@demo.local', '138****0004', 1);

INSERT IGNORE INTO sys_user_role (user_id, role_id) VALUES
  (1, 1), (2, 2), (3, 3), (4, 4);

-- 3. 装配一厂 · 输送车间产线
INSERT IGNORE INTO production_line (id, line_code, line_name, workshop, manager_id, status) VALUES
  (1, 'LINE-C1', '输送主线 A（北侧）', '装配一厂 / 输送车间', 4, 1),
  (2, 'LINE-C2', '输送主线 B（南侧）', '装配一厂 / 输送车间', 4, 1);

-- 4. 输送车间 6 台核心电机（与「机衡」等距蓝图 1:1 映射）
INSERT IGNORE INTO device (
  id, device_code, device_name, model, device_type, line_id, location,
  maintenance_cycle_days, heartbeat_timeout_sec, enabled, online_status
) VALUES
  (1, 'M-01', 'M-01 输送电机', 'SIEM-1LE0-110', 'MOTOR', 1, '输送一线 · 工位01', 45, 30, 1, 'ONLINE'),
  (2, 'M-02', 'M-02 输送电机', 'SIEM-1LE0-110', 'MOTOR', 1, '输送一线 · 工位02', 45, 30, 1, 'ONLINE'),
  (3, 'M-03', 'M-03 输送电机', 'SIEM-1LE0-110', 'MOTOR', 1, '输送一线 · 工位03', 45, 30, 1, 'ONLINE'),
  (4, 'M-06', 'M-06 输送电机', 'SIEM-1LE0-132', 'MOTOR', 2, '输送二线 · 工位06', 45, 30, 1, 'ONLINE'),
  (5, 'M-07', 'M-07 输送电机', 'SIEM-1LE0-132', 'MOTOR', 2, '输送二线 · 工位07', 30, 30, 1, 'ONLINE'),
  (6, 'M-08', 'M-08 输送电机', 'SIEM-1LE0-132', 'MOTOR', 2, '输送二线 · 工位08', 45, 30, 1, 'ONLINE');

-- 5. 设备采集指标定义（轴承温度、振动速度、运行电流）
INSERT IGNORE INTO device_metric (
  device_id, metric_code, metric_name, unit, min_valid, max_valid, normal_low, normal_high, sample_sec
) VALUES
  (1, 'temperature', '轴承温度', '℃',    -20.0000, 180.0000, 45.0000, 70.0000, 2),
  (1, 'vibration',   '振动速度', 'mm/s',   0.0000,  50.0000,  0.5000,  4.2000, 2),
  (1, 'current',     '运行电流', 'A',      0.0000, 150.0000, 12.0000, 35.0000, 2),

  (2, 'temperature', '轴承温度', '℃',    -20.0000, 180.0000, 45.0000, 70.0000, 2),
  (2, 'vibration',   '振动速度', 'mm/s',   0.0000,  50.0000,  0.5000,  4.2000, 2),
  (2, 'current',     '运行电流', 'A',      0.0000, 150.0000, 12.0000, 35.0000, 2),

  (3, 'temperature', '轴承温度', '℃',    -20.0000, 180.0000, 45.0000, 70.0000, 2),
  (3, 'vibration',   '振动速度', 'mm/s',   0.0000,  50.0000,  0.5000,  4.2000, 2),
  (3, 'current',     '运行电流', 'A',      0.0000, 150.0000, 12.0000, 35.0000, 2),

  (4, 'temperature', '轴承温度', '℃',    -20.0000, 180.0000, 45.0000, 70.0000, 2),
  (4, 'vibration',   '振动速度', 'mm/s',   0.0000,  50.0000,  0.5000,  4.2000, 2),
  (4, 'current',     '运行电流', 'A',      0.0000, 150.0000, 12.0000, 35.0000, 2),

  (5, 'temperature', '轴承温度', '℃',    -20.0000, 180.0000, 45.0000, 70.0000, 2),
  (5, 'vibration',   '振动速度', 'mm/s',   0.0000,  50.0000,  0.5000,  4.2000, 2),
  (5, 'current',     '运行电流', 'A',      0.0000, 150.0000, 12.0000, 35.0000, 2),

  (6, 'temperature', '轴承温度', '℃',    -20.0000, 180.0000, 45.0000, 70.0000, 2),
  (6, 'vibration',   '振动速度', 'mm/s',   0.0000,  50.0000,  0.5000,  4.2000, 2),
  (6, 'current',     '运行电流', 'A',      0.0000, 150.0000, 12.0000, 35.0000, 2);

-- 6. 默认告警规则（与 data-h2.sql 保持一致：持续 2s 且连续命中 3 次触发防抖告警）
INSERT IGNORE INTO alert_rule (
  id, rule_name, device_id, device_type, metric_code, operator_type,
  threshold_value, duration_seconds, consecutive_count, severity, escalate_after_min, enabled, created_by
) VALUES
  (1, 'T-04 输送电机轴承持续高温告警', NULL, 'MOTOR', 'temperature', 'GTE', 75.0000, 2, 3, 'CRITICAL', 15, 1, 2),
  (2, 'V-02 输送电机轴承振动超限预警', NULL, 'MOTOR', 'vibration',   'GT',   4.8000, 2, 3, 'WARNING',  30, 1, 2),
  (3, 'C-01 输送电机过流保护告警',     NULL, 'MOTOR', 'current',     'GT',  42.0000, 2, 3, 'CRITICAL', 10, 1, 2);
