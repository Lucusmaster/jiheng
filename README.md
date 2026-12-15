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

## 二、快速启动方式

### 方式 A：Windows 一键启动（推荐答辩 / 体验）
确保已安装 **JDK 17+、Maven 3.9+、Node.js 18+**（本项目未内置 Maven Wrapper），直接双击根目录的 `启动机衡.cmd`（会自动检测并启动后端 `8080` 与前端 `5173`，就绪后自动打开浏览器）。

> 注意：脚本仅在 `backend\target\*.jar`、`frontend\dist\index.html` 不存在时才构建。**修改源码后再次双击会直接运行旧产物**，请先删除这两个目录，或改用方式 B 热重载开发。

### 方式 B：命令行本地开发模式（默认 `demo` profile，零 Docker 依赖）
```powershell
# 1. 启动后端（端口 8080，自动初始化 M-01 ~ M-08 演示库与实时遥测流）
cd backend
mvn spring-boot:run

# 2. 启动前端（端口 5173）
cd frontend
npm install
npm run dev
```

### 方式 C：完整容器化部署（MySQL 8 + Redis 7 + EMQX 5.8 + 前后端）
```powershell
Copy-Item .env.example .env
# 修改 .env 中本地口令后一键启动全部 5 个容器：
docker compose --profile full up -d --build
```

* **登录密码**：Docker 模式首次初始化会使用 `.env` 里的 `DEMO_INIT_PASSWORD`，与本地 `demo` 模式的默认口令不同。登录页不再预填密码，可直接手动输入；如需继续一键填入，给前端注入 `VITE_DEMO_INIT_PASSWORD` 后重新构建。
* **实时遥测流**：Docker 模式默认关闭开机自动流（`IIOT_AUTO_STREAM_ON_BOOT=false`），可在「模拟回放与压测」页手动开启，或启动时设置 `IIOT_AUTO_STREAM_ON_BOOT=true`。

* 前端监控平台：`http://127.0.0.1:5173`
* 后端 Swagger 文档：`http://127.0.0.1:8080/swagger-ui.html`
* EMQX 控制台（Docker 模式）：`http://127.0.0.1:18083`

---

## 三、4 分钟答辩演示剧本（与代码 100% 对应）

演示账号统一使用 `.env` 中 `DEMO_INIT_PASSWORD` 初始化（本地 `demo` 模式默认 `IiotDemo@2026`，登录页支持一键填入）：

| 账号 | 角色 | 典型职责 |
| :--- | :--- | :--- |
| `admin` | 平台管理员 | 设备注册、全量管理 |
| `engineer` | 设备工程师 | 告警规则、预测评估、工单派单与验收关闭 |
| `technician` | 维修人员 | 接单、填报根因/步骤/备件并完工 |
| `supervisor` | 生产主管 | 健康报表、只读统计 |

| 时间 | 演示步骤 | 页面与操作 | 评委核对证据 |
| :--- | :--- | :--- | :--- |
| `0:00-0:50` | 车间态势与实时采集 | `engineer` 登录进入 **机衡·产线蓝图**，点击 `M-07`，观察温度/振动/电流实时跳动 | WebSocket 推送、真实 `collected_at` 与接入延迟 |
| `0:50-1:40` | 过热告警与波形证据 | 点击「注入过热故障（真实入库）」，看 `M-07` 亮起朱红热环；切到 **B·波形诊断** 拖动曲线并看风险依据 | `T-04` 规则防抖触发、真实告警编号、Z-Score/斜率分解 |
| `1:40-2:40` | 跨角色权限与工单闭环 | 在 **C·维修交接** 确认告警并派单 → 切 `technician` 接单并填写根因/步骤/备件完工 → 注入降温后切 `engineer` 复核关闭 | RBAC 角色隔离、状态机校验、完整 `maintenance_history` 与 MTTR |
| `2:40-3:20` | 边界场景验证 | 进入 **模拟回放与压测**，依次演示重复消息去重、乱序不覆写快照、无效数据拦截、离线检测与并发吞吐压测 | `DUPLICATE` / `OUT_OF_ORDER` / `INVALID` JSON 证据与 `msg/s` 指标 |
| `3:20-4:00` | 创新对照与主管报表 | 进入 **预测与对照评测**，展示固定种子复跑的「固定阈值 vs 趋势风险分」提前量对比与设备可用率/MTTR 报表 | 中位提前量增益、0 误报结果与透明统计口径 |

---

## 四、自动化测试

```powershell
cd backend
mvn test
```

内置 **25 个** 自动化测试用例：19 个 JUnit 5 + MockMvc 端到端集成用例（[IiotPlatformIntegrationTest.java](backend/src/test/java/com/iiot/pm/IiotPlatformIntegrationTest.java)）与 6 个轻量单元用例（MQTT 编解码/回环、WebSocket 握手鉴权），覆盖登录认证、4 角色越权 401/403 拦截、设备注册防重、遥测入库、重复消息幂等、乱序不覆写快照、越界值拦截、心跳离线检测、`M-07` 防抖防风暴、告警转单、工单非法跳变拦截与全流转、**工单目标状态的细粒度 RBAC 校验**、**取消工单释放告警后可重新转单**、**设备仅在验收关闭后恢复在线**、可解释预测复核、健康报表、并发压测以及独立样本对照评测可复现性。

## 五、开源许可证

本项目的原创代码采用 [MIT 许可证](LICENSE)。第三方组件适用各自的许可证。
