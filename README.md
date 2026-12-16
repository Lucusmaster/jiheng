# 机衡 · 工业物联网设备监控与预测性维护平台（v2.0 融合版）

> Spring Boot 3.x Capstone 实战项目（选题 3：Industrial IoT Monitoring & Predictive Maintenance）

以「装配一厂 · 输送车间（`M-01` ~ `M-08` 六台核心输送电机）」为业务主线，融合 **「机衡」工业蓝图视觉工作台（产线现场 / 波形诊断 / 维修交接）** 与 **完整 Spring Boot 3.5 + MyBatis-Plus + JWT RBAC + MQTT/WebSocket + 独立对照评测后端**，实现 100% 真数据驱动、可端到端验收的工程原型。

---

## 一、v2.0 核心融合亮点

1. **「机衡」工业蓝图工作台真实接通后端（零假数据 iframe）**：
   * 暖白工程图纸 + 群青等距车间 SVG（`M-01`、`M-02`、`M-03`、`M-06`、`M-07`、`M-08`），任何电机触发真实告警时自动亮起朱红过热波纹、轨道靶环与告警标注。
   * 支持 **实时 WebSocket 跟随** 与 **真实数据库 `telemetry_record` 历史序列回放/拖动取样**。
   * 维修交接页直接调用真实后端接口与 RBAC 鉴权（告警确认派单 → 维修员接单与填报根因/步骤/备件 → 工程师复核关闭），完整留痕至 `maintenance_history` 与 `operation_log`。
2. **可复现的创新对照评测（固定阈值 vs 趋势风险分）**：
   * 后端接口 `POST /api/predictions/benchmark-eval` 使用固定随机种子独立生成 9 段标注序列（正常波动、短时尖峰、缓慢劣化、突发异常），对比 **固定温度阈值法（≥75℃ 持续20s）** 与 **机衡趋势风险评分法（滑窗斜率 + 振动偏离）**，量化输出检出率、漏报数、每小时误报率及**中位预警提前量增益（秒）**。
3. **四大可靠性边界全链路可演示**：
   * `msgId` 幂等去重、乱序到达保留 `collected_at` 且不覆写最新快照、物理有效区间拦截无效数据、心跳超时自动离线判定。
4. **跨机器可移植的一键启动**：
   * 修复 `vite.config.ts` 的 `preview.proxy` 与 [启动机衡.cmd](启动机衡.cmd)，无任何本机绝对路径硬编码，同时支持 `demo` 零依赖模式与 `docker-compose.yml`（MySQL 8 + Redis 7 + EMQX 5.8）容器模式。

---

## 二、环境要求与快速启动方式

### 环境前置要求

| 启动方式 | 所需环境 | 说明 |
| :--- | :--- | :--- |
| 方式 A / B（本地 `demo` 零 Docker 模式） | **JDK 17+**、**Maven 3.9+**、**Node.js 18+** | 使用内置 H2（MySQL 兼容模式）+ 内存状态存储，开箱即用 |
| 方式 C（Docker Compose 全栈模式） | **Docker Desktop / Docker Engine + Compose v2** | 自动编排 MySQL 8 + Redis 7 + EMQX 5.8 + 前后端容器 |

### 方式 A：Windows 一键启动（推荐答辩 / 体验）
确保已安装 **JDK 17+**、**Maven 3.9+** 与 **Node.js 18+** 并配置 `PATH`，直接双击根目录的 `启动机衡.cmd`（自动检测并启动后端 `8080` 与前端 `5173`，就绪后自动打开浏览器）。

> **缓存产物提醒**：`启动机衡.cmd` 默认复用已构建的 `backend/target/iiot-pm-backend-1.0.0.jar` 与 `frontend/dist/`。**修改源码后**请在终端运行 `启动机衡.cmd --rebuild` 强制重新打包，或改用下方方式 B 热重载开发。

### 方式 B：命令行本地开发模式（默认 `demo` profile，跨平台通用）

**Windows (PowerShell) / macOS / Linux（需开启两个终端分别启动前后端）：**
```bash
# 终端 1：启动后端（端口 8080，自动初始化 M-01 ~ M-08 演示库与实时遥测流）
cd backend
mvn spring-boot:run

# 终端 2：启动前端（端口 5173）
cd frontend
npm ci
npm run dev
```

### 方式 C：完整容器化部署（MySQL 8 + Redis 7 + EMQX 5.8 + 前后端）

**Windows PowerShell：**
```powershell
Copy-Item .env.example .env
# 编辑 .env，替换本地数据库、Redis、EMQX、JWT 与演示账号口令后启动全部 5 个容器：
docker compose --profile full up -d --build
```

**macOS / Linux：**
```bash
cp .env.example .env
# 编辑 .env，替换本地口令后启动全部 5 个容器：
docker compose --profile full up -d --build
```

> **Docker 模式重要说明**：
> 1. **账号初始化口令**：`.env` 中的 `DEMO_INIT_PASSWORD` 在 `docker` 模式首次初始化数据库（`ALLOW_DEMO_INIT=true`）时同样生效。若您修改了该口令，登录页会自动识别并仅一键填入用户名，请手动输入 `.env` 中自定义的 `DEMO_INIT_PASSWORD`。
> 2. **实时遥测流开关**：Docker 模式默认开启 `IIOT_AUTO_STREAM_ON_BOOT=true`（启动后自动生成历史波形并开启实时流）；如需静默启动，可在 `.env` 中将其设为 `false`，再于「模拟回放与压测」页面手动开启。

* 前端监控平台：`http://127.0.0.1:5173`
* 后端 Swagger 文档：`http://127.0.0.1:8080/swagger-ui.html`
* EMQX 控制台（Docker 模式）：`http://127.0.0.1:18083`

---

## 三、内置演示账号与 4 分钟答辩演示剧本

演示账号统一使用环境变量 `DEMO_INIT_PASSWORD` 首次初始化（本地 `demo` 模式默认 `IiotDemo@2026`，登录页支持一键填入；若在 `.env` 自定义了口令则需手动输入）：

| 用户名 | 角色编码 | 角色名称 | 核心权限范围 |
| :--- | :--- | :--- | :--- |
| `admin` | `ADMIN` | 平台管理员 | 设备注册/编辑、规则管理、工单全流程、操作审计日志 |
| `engineer` | `ENGINEER` | 设备工程师 | 告警规则维护、告警确认/转单、工单派单/复核关闭、预测评测、模拟器压测 |
| `technician` | `TECHNICIAN` | 维修人员 | 仅对指派给本人的工单执行接单（`IN_PROGRESS`）与完工填报（`COMPLETED`），禁止越权派单/关闭/取消 |
| `supervisor` | `SUPERVISOR` | 生产主管 | 只读查看车间监控、设备健康/MTTR 报表与操作审计日志 |

| 时间 | 演示步骤 | 页面与操作 | 评委核对证据 |
| :--- | :--- | :--- | :--- |
| `0:00-0:50` | 车间态势与实时采集 | `engineer` 登录进入 **机衡·产线蓝图**，点击 `M-07`，观察温度/振动/电流实时跳动 | WebSocket 推送、真实 `collected_at` 与接入延迟 |
| `0:50-1:40` | 过热告警与波形证据 | 点击「注入过热故障（真实入库）」，看 `M-07` 亮起朱红热环；切到 **B·波形诊断** 拖动曲线并看风险依据 | `T-04` 规则防抖触发、真实告警编号、Z-Score/斜率分解 |
| `1:40-2:40` | 跨角色权限与工单闭环 | 在 **C·维修交接** 确认告警并派单 → 切 `technician` 接单并填写根因/步骤/备件完工 → 注入降温后切 `engineer` 复核关闭 | RBAC 角色隔离、状态机校验、完整 `maintenance_history` 与 MTTR |
| `2:40-3:20` | 边界场景验证 | 进入 **模拟回放与压测**，依次演示重复消息去重、乱序不覆写快照、无效数据拦截、离线检测与并发吞吐压测 | `DUPLICATE` / `OUT_OF_ORDER` / `INVALID` JSON 证据与 `msg/s` 指标 |
| `3:20-4:00` | 创新对照与主管报表 | 进入 **预测与对照评测**，展示固定种子复跑的「固定阈值 vs 趋势风险分」提前量对比与设备可用率/MTTR 报表 | 中位提前量增益、0 误报结果与透明统计口径 |

---

## 四、自动化测试

```bash
cd backend
mvn test
```

内置 **100 个** JUnit 5 自动化测试用例（7 个测试类，执行 `mvn test` 全部通过）：
* **15 项业务主链路集成测试**（[IiotPlatformIntegrationTest.java](backend/src/test/java/com/iiot/pm/IiotPlatformIntegrationTest.java)）：覆盖登录认证、角色越权 401/403 拦截、设备注册防重、遥测入库、重复消息幂等、乱序不覆写快照、越界值拦截、心跳离线检测、`M-07` 防抖防风暴、告警转单、工单非法跳变拦截与全流转、可解释预测复核、健康报表、并发压测以及独立样本对照评测可复现性。
* **6 项安全权限与操作审计集成测试**（[SecurityAndAuditIntegrationTest.java](backend/src/test/java/com/iiot/pm/SecurityAndAuditIntegrationTest.java)）：覆盖 `/api/auth/login-config` 无密配置探测、伪造/篡改 JWT 401 拒绝、WebSocket 握手 JWT 鉴权拦截、维修工单按目标状态与归属人的细粒度 RBAC 隔离、4 角色接口访问矩阵，以及登录成功/失败与越权拦截审计留痕（含真实操作人、客户端 IP 与事务独立提交验证）。
* **65 项告警与工单闭环集成测试**（[AlertMaintenanceFlowIntegrationTest.java](backend/src/test/java/com/iiot/pm/AlertMaintenanceFlowIntegrationTest.java)）及 **2 项 Redis 防抖原子性单元测试**（[RedisTelemetryStateStoreTest.java](backend/src/test/java/com/iiot/pm/modules/telemetry/store/RedisTelemetryStateStoreTest.java)）：覆盖 `BETWEEN_OUT` 规则校验、防抖持续时长与重置、告警确认/升级/关闭并发原子性、工单取消解绑重派、返工清零、Redis Lua + Hash 原子计数与异常降级。
* **6 项预测与报表独立集成测试**（[PredictionReportIntegrationTest.java](backend/src/test/java/com/iiot/pm/PredictionReportIntegrationTest.java)）：使用独立 H2 内存库并自建测试数据，覆盖窗口内最近 120 条采样、可解释因子分解、预测接口角色矩阵、复核校验、对照评测可复现性以及健康报表 MTTR、可用率与进行中停机计算。
* **3 项模拟器压测单元测试**（[TelemetrySimulatorBenchmarkTest.java](backend/src/test/java/com/iiot/pm/modules/simulator/service/TelemetrySimulatorBenchmarkTest.java)）：覆盖并发压测吞吐、结果确认与失败路径统计。
* **3 项 MQTT 桥接单元测试**（[MqttBridgeServiceTest.java](backend/src/test/java/com/iiot/pm/modules/telemetry/service/MqttBridgeServiceTest.java)）：覆盖畸形 JSON 容错、有效报文委托入库及本地回环链路。

### 预测与报表口径

* **风险评分取样**：每个指标按 `collected_at` 倒序取统计窗口内最近 120 条遥测，再按时间正序参与 Z-Score、线性趋势斜率与阈值逼近度计算，避免窗口数据量超过 120 时只评估最早一段。
* **MTTR 与停机**：MTTR 仅统计窗口内已完工（`COMPLETED`/`CLOSED`）工单的 `repair_minutes`；进行中停机按设备最近一次进入 `FAULT`/`OFFLINE`/`MAINTENANCE` 的状态历史时间计算并裁剪到统计窗口，不再使用固定估算值。
* **对照评测**：固定随机种子生成 9 段标注序列，同一 `seed` 重复调用逐段结果一致；`fixedTempThreshold`、`riskScoreThreshold` 可作为请求参数调整并在结果中回显。
* **前端**：预测与报表页支持切换 1/7/30 天统计窗口；对照评测中无法比较提前量的行显示为“无法比较”，不再误标为“无误报”。

---

## 五、团队分工与每周迭代进度

### 1. 六人职责与分支分工

| 编号 | 成员 | 角色与负责模块 | 对应分支 | 答辩核心代码入口 | 分工说明文档 |
| :---: | :--- | :--- | :--- | :--- | :--- |
| 1 | **陈智超**（组长） | 项目集成、登录与角色权限（JWT/RBAC）、操作审计、数据库初始化、Docker/脚本部署 | `part/01-integration-auth` | `SecurityConfig` / `JwtAuthenticationFilter` / `WebSocketAuthHandshakeInterceptor` / `AuditLogService` | [01-integration-auth.md](docs/team/01-integration-auth.md) |
| 2 | **任子睿** | 设备档案、MQTT 接入、遥测入库、幂等/乱序/越界校验、心跳离线检测、WebSocket 推送 | `part/02-device-telemetry` / `part/07-hardening-v2` | `TelemetryIngestionService.ingest()` / `MqttBridgeService` | [02-device-telemetry.md](docs/team/02-device-telemetry.md) |
| 3 | **吴方圆** | 告警规则与防抖引擎、告警确认/升级/转单、维修工单状态机与流转历史 | `part/03-alerts-maintenance` | `AlertEngineService.evaluate()` / `MaintenanceOrderService.transitionStatus()` | [03-alerts-maintenance.md](docs/team/03-alerts-maintenance.md) |
| 4 | **杨昊天** | 设备风险评分、固定阈值 vs 趋势评分对照评测、设备健康/可用率/MTTR 报表 | `part/04-prediction-reports` / `part/04-prediction-reports-optimization` | `PredictiveMaintenanceService.evaluateDevice()` / `PredictiveBenchmarkService.runIndependentEvaluation()` | [04-prediction-reports.md](docs/team/04-prediction-reports.md) |
| 5 | **姚杰缤** | 「机衡」工业蓝图车间工作台、监控大屏、实时波形监控、历史回放与维修交接界面 | `part/05-workshop-ui` | `JihengWorkshopView.vue` (`loadSelectedDeviceDetails` / `connectWs`) | [05-workshop-ui.md](docs/team/05-workshop-ui.md) |
| 6 | **左玄明** | 电机故障与冷却模拟器、遥测接入并发压测、后端自动化集成测试用例 | `part/06-simulator-testing` | `TelemetrySimulatorService.runBenchmark()` / `IiotPlatformIntegrationTest` | [06-simulator-testing.md](docs/team/06-simulator-testing.md) |

---

### 2. 每周迭代记录

#### 第 1 周（2026-12-09 · v2.0 融合版基线交付，已通过第一周教师审核）
* **陈智超（1 号）**：确定选题与六人分工、搭建 GitHub 仓库与六分支协作流程；完成项目主架构集成、JWT 登录与 4 角色 RBAC、操作审计、MySQL/H2 双模式初始化与 Docker Compose 编排；合并全部 6 个模块分支至 `main`，修复 `启动机衡.cmd` 批处理语法与 CRLF 格式（`e720ed0`）并补充 MIT 协议（`1eeda79`）。
* **任子睿（2 号）**：实现产线与设备档案管理、MQTT JSON 接入、遥测入库（`msgId` 幂等去重、乱序保留 `collected_at` 不覆写快照、物理区间越界拦截）、心跳离线检测与 WebSocket 实时广播（`434fff7`）。
* **吴方圆（3 号）**：实现告警规则引擎、连续命中/持续时长防抖、告警确认/超时升级/一键转单、维修工单状态机与流转历史，完成 `AlertsView.vue` 与 `MaintenanceView.vue` 页面（`1870269`）。
* **杨昊天（4 号）**：实现滑窗斜率 + 振动偏离风险评分、可解释因子与人工复核机制、固定随机种子独立样本对照评测接口以及设备健康/可用率/MTTR 报表页面（`c414baa`）。
* **姚杰缤（5 号）**：完成「机衡」等距 SVG 车间蓝图工作台（`M-01`~`M-08` 实时态势、过热热环、真实历史波形拖动回放、维修交接面板）及总览大屏界面（`b799de1` / `84a0a5c`）。
* **左玄明（6 号）**：实现实时遥测流与 6 类故障/边界模拟场景、高并发接入压测模块，编写 15 项端到端 MockMvc 集成测试并全部通过（`f4c5b6a`）。

#### 第 2 周（2026-12-15 ~ 2026-12-16 · 深度代码审查问题修复、安全与并发加固，全组 6 人均已合入 `main`）

| 成员 | 本周状态 | 分支 / Commit | 本周核心工作内容 |
| :--- | :---: | :--- | :--- |
| **陈智超** | **已合并至 `main`** | `part/01-integration-auth` (`4655308` / `5a9770f`) | 新增 `/api/auth/login-config` 解决 Docker 改 `.env` 口令后登录页一键填入 401 问题；支持 `IIOT_AUTO_STREAM_ON_BOOT` 控制 Docker 自动遥测流；加固工单按目标状态与归属人的细粒度 RBAC 校验；新增 `WebSocketAuthHandshakeInterceptor` 强制校验 `/ws/telemetry` JWT 并调整 Nginx WS 3600s 超时；修复登录审计归属并补齐客户端 IP、登录失败及越权拦截独立事务留痕；统一 MySQL/H2 种子防抖配置；为 `启动机衡.cmd` 增加 `--rebuild`；新增 6 项安全审计集成测试；完成 6 人分支主干统合、`AlertsView` WS 鉴权适配与模拟器时间戳修正。 |
| **任子睿** | **已合并至 `main`** | `part/07-hardening-v2` (`0d8d70e`) | 遥测热路径 `last_seen_at` 按设备 5s 节流写库降低高频写放大；`MqttBridgeService` 按 `msgId` 关联 `CompletableFuture` 同步等待订阅回调回传真实入库结果；`TelemetryWebSocketHandler` 增加 30s 定时 `PingMessage` 保活；新增 3 项 `MqttBridgeServiceTest` 单元测试。 |
| **吴方圆** | **已合并至 `main`** | `part/03-alerts-maintenance` (`ac971ec`) + `tmp/alert-module-review-extras` (`64a3e73`) | 补齐 `BETWEEN_OUT` 规则校验与告警触发/抑制后的防抖重置；将告警确认/关闭与告警-工单绑定改为条件更新保证并发原子性；实现工单取消自动解绑告警、返工清理上次完工数据；在 `AlertsView.vue` 新增 WebSocket 实时刷新与 `BETWEEN_OUT` 表单，在 `MaintenanceView.vue` 补齐取消与驳回返工操作；完成 Lua + Hash Redis 防抖原子化并新增 65 项集成测试与 2 项 Redis 单元测试。 |
| **杨昊天** | **已合并至 `main`** | `part/04-prediction-reports-optimization` (`8195ad2`) | 修复预测评估滑窗取样由最早 120 条改为最新 120 条遥测记录；按统计窗口内完工工单计算 MTTR 并基于状态历史计算进行中停机时长；前端报表支持切换 1/7/30 天窗口并修正空提前量文案；新增 6 项独立 `PredictionReportIntegrationTest` 集成测试。 |
| **姚杰缤** | **已合并至 `main`** | `part/05-workshop-ui` (`dfc0d6d`) | 将「机衡」车间工作台派单硬编码 `assigneeId: 3` 改造为通过接口动态加载维修员列表与选择派单，并完成与携带 JWT 的 WebSocket 连接联调整合。 |
| **左玄明** | **已合并至 `main`** | `part/06-simulator-testing` (`18dd405`) | 改进模拟器并发压测结果确认与失败路径统计、`SimulatorView.vue` 压测明细展示，扩展基础集成测试边界校验并新增 3 项 `TelemetrySimulatorBenchmarkTest` 单元测试。 |

---

### 3. 当前项目总体进度

- [x] **阶段一（第 1 周）**：六大模块功能开发、前后端联调、15 项基础集成测试、Docker 全栈编排与 Windows 一键启动（已合入 `main` 并通过第一周审核）
- [x] **阶段二（第 2 周 · 全员审查加固与主干统合）**：6 位成员全部完成第二周专项修复并合并至 `main`，统一补齐全前端 WebSocket JWT 鉴权与模拟器历史时间戳，后端 **100 / 100 自动化测试全部通过**
- [ ] **阶段三（答辩前实测验收）**：在具备 Node.js 与 Docker 的环境执行 `cd frontend && npm run build` 与 `docker compose --profile full up -d --build` 完成端到端演练与答辩彩排
