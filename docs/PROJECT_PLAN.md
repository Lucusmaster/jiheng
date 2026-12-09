# 项目 3：工业物联网设备监控与预测性维护平台 — 组队开局方案（3 周冲高分版）

> 本文档严格对齐 `SpringBoot实践项目需求文档(1).docx` 的评分标准、统一工程质量要求与项目 3 专属验收项，用于团队 Day 1 直接分工启动。

---

## 1. 整体技术架构

遵循文档技术基线，并做 **3 周防踩坑减法**（用 MySQL 8 联合索引 + Redis 快照替代独立时序库；用可解释统计模型替代重型跨语言 AI 服务）：

```mermaid
flowchart LR
    SIM["模拟设备发生器<br/>正常/故障/乱序/重复/离线"] -->|MQTT JSON| EMQX["EMQX 5.8<br/>MQTT Broker"]
    EMQX -->|Spring Integration MQTT| ING["遥测接入服务<br/>校验/去重/乱序判定"]
    ING --> REDIS["Redis 7<br/>最新指标/msgId去重<br/>防抖计数/心跳TTL"]
    ING --> MYSQL["MySQL 8<br/>遥测/设备/告警/工单/预测"]
    ING --> ALERT["告警引擎<br/>阈值+持续时长防抖+升级"]
    ING --> PRED["预测性维护引擎<br/>滑窗Z-Score+趋势斜率"]
    ALERT --> WS["WebSocket 推送<br/>实时读数/告警/在线状态"]
    PRED --> MYSQL
    WS --> FE["Vue 3 + TS + Element Plus + ECharts<br/>实时监控大屏 / 告警工单 / 压测模拟器"]
    FE -->|REST API + JWT| API["Spring Boot 3.x REST Controller"]
    API --> MYSQL
    API --> REDIS
```

### 技术栈清单
* **后端**：Java 17、Spring Boot 3.2+、Maven、MyBatis-Plus、Spring Security + JWT、Spring Integration MQTT（Eclipse Paho）、Spring WebSocket（STOMP/原生 WS）、Spring Data Redis、Springdoc OpenAPI（Swagger）。
* **数据库与中间件**：MySQL 8.0、Redis 7、EMQX 5.8（均已由 [docker-compose.yml](../docker-compose.yml) 编排）。
* **前端**：Vue 3、TypeScript、Vite、Pinia、Element Plus、ECharts。
* **测试与验证**：JUnit 5、Spring Boot Test、Testcontainers/H2 或独立测试库、压测工具脚本（测量 msg/s 与端到端告警延迟）。

---

## 2. 团队分工方案（按 3 人或 4 人组队）

> 建议采用 **接口契约先行**（第 2 天锁死 API 和 DB Schema），之后前后端并行，通过 Git `main` + `dev` + `feature/*` 分支协作。

| 角色 / 分工 | 核心负责模块 | 关键交付与加分项 |
| :--- | :--- | :--- |
| **成员 A：后端架构与数据接入（组长）** | 脚手架、JWT + 4 角色 RBAC、设备/产线/指标管理、**MQTT 接入 + 去重/乱序/离线检测**、WebSocket 推送、Docker Compose | 保障主干不卡壳；负责 **负载测试（吞吐量 msg/s + 端到端告警延迟）** |
| **成员 B：告警引擎、工单与预测分析** | **告警规则与防抖引擎**、告警升级定时任务、**维修工单闭环与状态机**、**预测性维护算法（Z-Score+斜率可解释评分）**、设备健康报表（MTTR/可用率） | 负责核心业务测试与边界自动化测试（至少 10+ JUnit 用例） |
| **成员 C：前端工程与可视化大屏** | Vue 3 框架、RBAC 动态菜单、**实时监控大屏（ECharts 动态曲线 + 状态灯）**、设备/告警/工单管理页、**演示模拟器控制台**（一键触发故障/重复/乱序/离线） | 直接决定答辩第一印象，确保全流程可在页面端到端演示 |
| **成员 D（若 4 人队）：测试、模拟压测与文档** | 独立模拟设备 CLI/回放器、Apifox 自动化测试集、越权测试报告、ER 图/架构图/流程图、README 从空环境验收、答辩 PPT 与演示脚本 | 若为 3 人队，由 A/B/C 在第 3 周共同分担 |

---

## 3. 核心业务规则与高分技术设计

### 3.1 MQTT 遥测报文契约
* Topic 规范：`iiot/devices/{deviceCode}/telemetry`
* 车间核心设备：`M-01`、`M-02`、`M-03`（输送主线 A）与 `M-06`、`M-07`、`M-08`（输送主线 B），其中 `M-07` 作为答辩核心故障演练电机。
* Payload 示例（满足文档 5 个必填要素）：
```json
{
  "msgId": "550e8400-e29b-41d4-a716-446655440000",
  "deviceCode": "M-07",
  "metricCode": "temperature",
  "value": 81.3,
  "unit": "℃",
  "collectedAt": "2026-11-25T14:07:20.350"
}
```

### 3.2 四大可靠性边界处理（验收必考）
1. **消息幂等去重**：
   * 第一道防线：Redis `SET iiot:dedup:{msgId} 1 EX 3600 NX`，已存在则直接丢弃并计入 `duplicate_count` 指标。
   * 第二道防线：`telemetry_record.msg_id` 唯一索引兜底。
2. **乱序消息与业务时间**：
   * 绝不用服务器当前时间覆盖 `collectedAt`；同时记录 `collected_at` 与 `received_at`，计算 `ingest_delay_ms = received_at - collected_at`。
   * Redis 维护 `iiot:latest:{deviceId}:{metricCode}` 中的最新 `collectedAt`；若新消息 `collectedAt < latestCollectedAt`，仍按 `collectedAt` 落库供历史曲线补全，同时标记 `is_out_of_order = 1`，**不覆盖最新读数快照**。
3. **无效数据过滤**：
   * 校验设备是否已注册且启用、数值是否非空且在 `device_metric` 的 `[min_valid, max_valid]` 范围内；非法数据写入 `quality_status = INVALID`（或拦截计数），不触发误告警。
4. **设备离线判定**：
   * 每收到有效遥测刷新 `device.last_seen_at` 与 Redis 心跳 Key（TTL = `heartbeat_timeout_sec`）。
   * 定时任务每 10 秒扫描在线设备，超时未上报则切换 `ONLINE -> OFFLINE`，写入 `device_status_history`，并通过 WebSocket 推送前端变灰/标红。

### 3.3 告警防抖与状态机
* **防抖逻辑**：Redis 记录 `iiot:debounce:{ruleId}:{deviceId}`（首次超阈值时间 `firstHitAt` + 连续命中次数 `hitCount`）。仅当 **连续命中 >= `consecutive_count` 且 持续时长 >= `duration_seconds`**，且该规则下尚无未关闭的 `OPEN/ACKNOWLEDGED/ESCALATED` 告警时，才生成新告警。恢复正常数值则清零防抖状态。
* **告警状态机**：
  `OPEN` → `ACKNOWLEDGED`（工程师确认）→ `RESOLVED` / `CLOSED`；
  若 `OPEN` 超过 `escalate_after_min` 未确认，定时任务自动转为 `ESCALATED`（告警升级）。
* **维修工单状态机**：
  `PENDING`（告警一键转工单或手动创建）→ `ASSIGNED`（分派维修员）→ `IN_PROGRESS`（开始维修，可选置设备为 `MAINTENANCE`）→ `COMPLETED`（填写根因/步骤/备件，自动计算 `repair_minutes`）→ `CLOSED`（工程师/管理员验收关闭）；支持 `PENDING/ASSIGNED -> CANCELLED`。每次流转强制写 `maintenance_history`。

### 3.4 可解释预测性维护评分算法（纯 Java 实现）
每 1 分钟（或页面手动点击“立即评估”）对设备最近 15 分钟的 `temperature / vibration / current` 遥测窗口计算：
1. **异常偏离分（0~45 分）**：计算窗口内近期值相对正常基线或滚动均值的 Z-Score（$|z| > 3$ 给高分）。
2. **恶化趋势分（0~35 分）**：最小二乘法计算窗口内数值斜率，持续单调上升加分。
3. **阈值逼近/告警频次分（0~20 分）**：接近告警阈值比例 + 近 24 小时历史告警次数。
4. 合成总分 `risk_score (0~100)`，映射 `LOW (<40) / MEDIUM (40~70) / HIGH (>=70)`，并将各指标的 Z-Score、斜率、贡献分存入 `explainable_factors` JSON，前端用雷达图/条形图直观展示，同时标明“辅助建议，需工程师人工复核”。

---

## 4. 后端模块结构建议

```text
backend/
└── src/main/java/com/iiot/pm/
    ├── common/          # Result<T>、PageResult<T>、ErrorCode、GlobalExceptionHandler、AuditLog注解
    ├── config/          # SecurityConfig、MyBatisPlusConfig、RedisConfig、MqttConfig、WebSocketConfig
    ├── modules/
    │   ├── auth/        # JWT 登录、RBAC 鉴权、DemoAccountInitializer
    │   ├── device/      # 产线、设备档案、指标定义、设备状态历史、离线巡检任务
    │   ├── telemetry/   # MQTT 消费、校验/去重/乱序处理、最新指标快照、历史区间查询
    │   ├── alert/       # 告警规则 CRUD、防抖判定引擎、告警确认/升级/关闭
    │   ├── maintenance/ # 维修工单 CRUD、告警转工单、状态机与流转历史
    │   ├── prediction/  # 滑动窗口异常检测（Z-Score+斜率）、风险记录、人工复核
    │   ├── report/      # 设备健康报表（可用率、停机时长、MTTR、告警统计）
    │   └── simulator/   # 后端内置模拟回放器 & 压测接口（一键触发正常/故障/重复/乱序/离线）
    └── IiotPmApplication.java
```

---

## 5. 核心 REST API 清单（含文档必选 8 个接口）

| 方法 | 路径 | 用途 | 允许角色 |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/auth/login` | 登录获取 JWT 与角色 | 公开 |
| `POST` | `/api/devices` | **注册设备**（文档必选） | `ADMIN` |
| `GET` | `/api/devices` | 分页/筛选/排序查询设备 | 全角色 |
| `GET` | `/api/devices/{id}/latest-metrics` | **获取设备最新指标**（文档必选） | 全角色 |
| `GET` | `/api/devices/{id}/telemetry` | **按时间查询遥测数据**（文档必选） | 全角色 |
| `POST` | `/api/alert-rules` | **创建告警规则**（文档必选） | `ADMIN`, `ENGINEER` |
| `GET` | `/api/alerts` | **分页查询告警**（文档必选） | 全角色 |
| `POST` | `/api/alerts/{id}/acknowledge` | **确认告警**（文档必选） | `ADMIN`, `ENGINEER` |
| `POST` | `/api/alerts/{id}/convert-order` | 告警一键转维修工单 | `ADMIN`, `ENGINEER` |
| `POST` | `/api/maintenance-orders` | **创建维修工单**（文档必选） | `ADMIN`, `ENGINEER` |
| `PATCH` | `/api/maintenance-orders/{id}/status` | 工单分派/开始/完工/关闭 | 按状态校验角色 |
| `POST` | `/api/predictions/{deviceId}/evaluate` | 触发设备预测性维护评分 | `ADMIN`, `ENGINEER` |
| `GET` | `/api/reports/device-health` | **设备健康报表**（文档必选） | `ADMIN`, `ENGINEER`, `SUPERVISOR` |
| `POST` | `/api/simulator/scenario` | 触发演示场景（正常/高温故障/重复/乱序/离线） | `ADMIN`, `ENGINEER` |
| `POST` | `/api/simulator/benchmark` | 执行吞吐量与端到端告警延迟压测 | `ADMIN`, `ENGINEER` |

---

## 6. 3 周执行里程碑（严格卡点）

### 第 1 周（Day 1 ~ Day 7）：环境跑通 + 核心闭环 MVP
* **Day 1-2**：团队拉起 Docker Compose（MySQL + Redis + EMQX），确认 `01_init.sql` / `02_seed_demo.sql` 成功建表；初始化 Spring Boot 3 与 Vue 3 骨架，锁定 OpenAPI 契约。
* **Day 3-5**：完成 JWT 登录、4 角色 RBAC、产线/设备/指标 CRUD；打通 **模拟发 MQTT → EMQX → 后端消费落库 → Redis 最新值**。
* **Day 6-7**：完成告警规则 CRUD、基础告警触发、维修工单创建与状态流转；前端跑通登录、设备列表与告警列表。
* **周末检查点**：能演示“模拟发数 → 落库 → 产生告警 → 转工单 → 完工”。

### 第 2 周（Day 8 ~ Day 14）：进阶技术点 + 实时大屏 + 边界完善
* **Day 8-10**：补齐四大可靠性机制（`msgId` 去重、乱序不覆盖快照、离线定时检测、持续时长防抖与升级）；接入 **WebSocket 实时推送**。
* **Day 11-12**：实现 **可解释预测性维护算法**、设备健康报表（MTTR / 停机时长 / 可用率）。
* **Day 13-14**：前端完成 **实时监控大屏（ECharts 动态折线 + 健康度雷达 + 告警滚动）** 与 **演示模拟器控制台**（一键注入故障/重复/乱序/离线）。
* **周末检查点**：全功能冻结，所有页面与业务闭环联调完毕。

### 第 3 周（Day 15 ~ Day 21）：自动化测试 + 量化压测 + 交付验收
* **Day 15-17**：编写 **12~15 个 JUnit 5 自动化测试用例**（覆盖：4 角色越权拦截、重复消息幂等、乱序消息不覆写最新值、无效越界值过滤、防抖未满不触发/达标触发、工单非法状态跳变拦截、预测风险分可解释性、MTTR 统计口径）。
* **Day 18**：执行 **负载测试**（如并发推送 5000 条遥测），记录 **每秒消息处理能力（msg/s）、P50/P95 接入延迟、端到端告警延迟（ms）**，截图并写入测试报告。
* **Day 19-20**：补齐后端/前端 Dockerfile，验证 **空环境 `docker compose up` 一键启动**；整理 ER 图、架构图、流程图、数据字典、API 文档与操作手册。
* **Day 21**：彩排 5~8 分钟答辩演示脚本（确保“故障注入 → 告警 → 工单 → 预测 → 边界演示”零失误）。

---

## 7. 本地基础设施一键启动步骤

```powershell
# 1. 复制环境变量模板（本地按需修改口令）
Copy-Item .env.example .env

# 2. 启动 MySQL 8 + Redis 7 + EMQX 5.8（首次启动会自动导入 sql/ 下的建表与演示数据）
docker compose up -d

# 3. 检查 3 个服务均为 healthy
docker compose ps
```

* EMQX 控制台：`http://localhost:18083`（账号见 `.env` 中的 `EMQX_DASHBOARD_USER` / `EMQX_DASHBOARD_PASSWORD`）
* MySQL 端口：`localhost:3306`（库名 `iiot_pm`）
* Redis 端口：`localhost:6379`
