# 06 · 周更加固：工单 RBAC、WebSocket 鉴权与模拟器同步验收

> 周期：第 3 周（2026-12-16）
> 分支建议：`part/07-hardening`
> 关联：上周 Gemini 静态审查提出的 P0/P1 问题
> 测试：`mvn test` 19/19 通过（新增 4 个用例）

---

## 一、本期解决什么问题

上周审查指出项目在「跨模式一致性、工单细粒度 RBAC、模拟器时间轴、WebSocket 鉴权」四块存在实质缺陷。本期逐条核对源码后，确认并修复了其中 10 项，新增 4 个集成测试防止回归。

## 二、修复清单

| # | 问题 | 影响 | 修复 | 验证 |
|---|---|---|---|---|
| 1 | 工单状态流转只校验「是不是登录用户」，不校验目标状态 | 维修员可直接调接口派单、自行验收关闭，绕过「工程师复核」 | `MaintenanceOrderService` 新增 `assertTransitionRole()`：分派/取消/关闭仅 ADMIN·ENGINEER；处理中/完工要求 TECHNICIAN 且必须是工单归属人 | `test16`：维修员派单 403、关闭 403，工程师放行 |
| 2 | 工单取消后告警仍绑定原工单 | 告警被永久占用，再次转单固定 409 | 取消时调用 `AlertEventService.unbindMaintenanceOrder()`，用 `LambdaUpdateWrapper` 显式写 null | `test17`：取消后同一告警可再次转单 |
| 3 | 维修员完工（COMPLETED）就恢复设备 ONLINE | 设备提前显示正常，与告警未关闭状态脱节 | 把恢复在线移到「工程师验收关闭（CLOSED）」 | `test18`：完工后仍为 MAINTENANCE，关闭后 ONLINE |
| 4 | 故障注入使用未来时间戳（`now.plusSeconds`） | 接入延迟被截断为 0，实时流还会把当前数据误判为乱序 | 改为 `now.minusSeconds(...)`，保持 2 秒步进 | 场景回放与实时流不再互相污染 |
| 5 | H2 与 MySQL 种子的防抖时长不一致（0s vs 6s） | H2 能过、MySQL 可能不触发告警 | `data-h2.sql` 三个规则统一为 6s，测试用例时间跨度同步调整 | `test09` 仍通过 |
| 6 | Docker + MQTT 下场景回放拿不到真实入库结果 | 前端据实展示 `DUPLICATE/OUT_OF_ORDER/INVALID` 的承诺落空 | 场景接口新增 `sync` 参数，为 true 时绕过 MQTT 回调直接同步入库 | `test19`：同步回放拿到 ACCEPTED + DUPLICATE |
| 7 | `/ws/telemetry` 无需登录即可订阅 | 未登录用户可监听全车间遥测、告警、设备状态 | 新增 `JwtHandshakeInterceptor` 握手校验；前端连接时携带 `?token=` | 手测：无 token 握手失败，有效 token 正常 |
| 8 | 登录页硬编码默认口令 | Docker 改过 `.env` 后「一键填入」必 401 | 默认口令改由 `VITE_DEMO_INIT_PASSWORD` 注入，未配置时不预填密码并给出提示 | 手测登录流程 |
| 9 | Docker 模式无法从环境变量打开自动遥测流 | 新同学用 Docker 启动后工作台没有实时波形 | `application-docker.yml` 改为 `${IIOT_AUTO_STREAM_ON_BOOT:false}`，`.env.example` 补充说明 | 配置项可覆盖 |
| 10 | 放行了不存在的 `/api/auth/demo-accounts`；README 缺 Maven 前置、账号表与构建缓存说明 | 新同学按 README 跑不起来 | 删除无用放行；README 补充 Maven 3.9+、4 个演示账号表、`启动机衡.cmd` 只构建一次的行为说明 | 文档核对 |

### 设备与遥测模块专项（任子睿负责部分）

| # | 问题 | 修复 | 验证 |
|---|---|---|---|
| 11 | `RedisTelemetryStateStore.incrementDebounce()` 是 get→+1→set 的读改写，Redis 模式并发下会丢防抖计数 | 改为 Lua 脚本原子执行：`HINCRBY` 计数、`HSETNX` 记录首次命中时间、`PEXPIRE` 续期 | 集成测试走 H2 内存实现；Lua 返回结构与原 `DebounceState` 对齐 |
| 12 | MQTT 模式 `publishAndIngest()` 只返回 `PUBLISHED_MQTT`，模拟器拿不到真实入库结果 | 按 `msgId` 注册 `CompletableFuture`，订阅回调入库后回传结果；1.5 秒超时回退为 `PUBLISHED_MQTT` | `MqttBridgeServiceTest` 回环路径通过 |
| 13 | WebSocket 空闲会被 Nginx 默认 60s 断开 | 服务端每 30s 发送 `PingMessage` 保活，断开的 session 自动清理 | 调度器启动无副作用，集成测试通过 |
| 14 | 每条遥测都写一次 `device.last_seen_at`，高频下数据库写放大 | 按设备 5 秒节流持久化，内存对象仍实时更新；心跳阈值 30s 不受影响 | 19 个集成测试（含心跳离线）全部通过 |
| 15 | MQTT 畸形报文、WebSocket 握手鉴权无自动化覆盖 | 新增 `MqttBridgeServiceTest`（3 例）与 `JwtHandshakeInterceptorTest`（3 例） | 6 个单测通过 |

## 三、涉及文件

**后端**

- `backend/src/main/java/com/iiot/pm/modules/maintenance/service/MaintenanceOrderService.java`
- `backend/src/main/java/com/iiot/pm/modules/alert/service/AlertEventService.java`
- `backend/src/main/java/com/iiot/pm/modules/simulator/service/TelemetrySimulatorService.java`
- `backend/src/main/java/com/iiot/pm/modules/simulator/controller/SimulatorController.java`
- `backend/src/main/java/com/iiot/pm/config/WebSocketConfig.java`
- `backend/src/main/java/com/iiot/pm/config/JwtHandshakeInterceptor.java`（新增）
- `backend/src/main/java/com/iiot/pm/modules/auth/security/SecurityConfig.java`
- `backend/src/main/resources/application-docker.yml`
- `backend/src/main/resources/db/data-h2.sql`
- `backend/src/test/java/com/iiot/pm/IiotPlatformIntegrationTest.java`（+4 用例）
- `backend/src/main/java/com/iiot/pm/modules/telemetry/store/RedisTelemetryStateStore.java`（Lua 原子防抖）
- `backend/src/main/java/com/iiot/pm/modules/telemetry/service/MqttBridgeService.java`（发布结果关联）
- `backend/src/main/java/com/iiot/pm/config/TelemetryWebSocketHandler.java`（心跳保活）
- `backend/src/main/java/com/iiot/pm/modules/telemetry/service/TelemetryIngestionService.java`（last_seen 节流）
- `backend/src/test/java/com/iiot/pm/modules/telemetry/service/MqttBridgeServiceTest.java`（新增）
- `backend/src/test/java/com/iiot/pm/config/JwtHandshakeInterceptorTest.java`（新增）

**前端**

- `frontend/src/views/LoginView.vue`
- `frontend/src/views/DashboardView.vue`、`JihengWorkshopView.vue`（WS 带 token）
- `frontend/src/views/JihengWorkshopView.vue`（派单对象改为查询 TECHNICIAN 列表）
- `frontend/src/views/SimulatorView.vue`、`frontend/src/api/iiot.ts`（场景回放 sync）

**文档**

- `README.md`、`.env.example`

## 四、测试结果

```
Tests run: 25, Failures: 0, Errors: 0, Skipped: 0
BUILD SUCCESS
```

其中 19 个 MockMvc 端到端集成用例、6 个轻量单元用例（MQTT 编解码/回环 3 个、WebSocket 握手鉴权 3 个）。

新增用例：

1. `test16_transitionRoleGuardEnforcesMaintenanceRbac`
2. `test17_cancelOrderReleasesAlertForConvertAgain`
3. `test18_deviceRestoredOnlineOnlyAfterOrderClosed`
4. `test19_simulatorSyncScenarioReturnsRealEvidence`

## 五、遗留与下一步

1. WebSocket token 目前走 query string，可能进访问日志；后续可改为 `Sec-WebSocket-Protocol` 子协议传递。
2. Docker 模式下的 MQTT 同步回放只做了代码与单测验证，尚未在真实 EMQX 环境实测，需在答辩前跑一遍。
3. `JihengWorkshopView` 的派单对象已改为动态查询，但派单弹窗仍是「默认第一个维修员」，后续可加人员选择器。
4. 前端 `LoginView` 的构建期变量需要在 CI/打包脚本里注入 `VITE_DEMO_INIT_PASSWORD`，否则默认不预填。

## 六、周报可用文案（代码栏）

> 本周完成安全与闭环加固：为维修工单状态流转补上按目标状态的 RBAC 校验，修复取消工单后告警被永久占用、设备提前恢复在线两处状态残留；模拟器故障注入改用历史时间戳，并新增同步回放入参，保证 Docker + MQTT 模式下仍能拿到真实入库结果；WebSocket 增加 JWT 握手鉴权与 30 秒心跳保活，Redis 防抖计数改为 Lua 原子执行，遥测热路径的 last_seen 写入按 5 秒节流；测试从 15 个扩到 25 个（19 集成 + 6 单元），`mvn test` 全部通过。
