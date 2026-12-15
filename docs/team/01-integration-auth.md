# 1 号 项目集成与权限

## 负责范围

登录、角色权限、审计、构建部署、共享 API 客户端和数据库初始化。

## 答辩代码入口

JwtAuthenticationFilter.doFilterInternal() / SecurityConfig.securityFilterChain()

## 提交到 GitHub

这份源码包对应机衡项目的一个模块分工，运行时依赖其他模块。组长先创建共享仓库，并初始化 README 作为公共起点。各成员可以使用自己的 GitHub 账号开分支。

1. 克隆共享仓库，从同一初始提交新建分支 `part/01-integration-auth`。
2. 将 ZIP 解压到仓库根目录，保持原目录层级。审核改动后提交实际负责的内容，再推送分支。
3. 向主分支发起 Pull Request。六份合并后，在仓库根目录按项目 README 启动和测试。

如果共享仓库已包含完整 v2.0 源码，解压相同文件不会产生源码差异。在对应分支提交本模块实际完成的修改或验收工作。

## 工作记录

### 2026-12-09 · 修复 Windows 一键启动

- 复现双击 `启动机衡.cmd` 后的命令解析错误，修正批处理的括号语法并保存为 CRLF。通过 Git 属性保留脚本原始字节，使从 GitHub 下载的源码包也能使用 Windows 换行。
- 前端首次安装按锁文件执行 `npm ci`。依赖安装、前端构建或后端打包失败时，启动脚本直接显示错误。
- 在 Windows 上重新生成后端 JAR 和前端静态文件，通过启动脚本验证后端健康状态为 `UP`，前端首页返回 HTTP 200。从源码首次启动需准备 Java、Node.js、npm 和 Maven。

### 2026-12-15 · 安全权限、操作审计、数据库初始化与部署一致性加固

- 新增公开接口 `GET /api/auth/login-config` 并在登录页自适应识别 `.env` 自定义 `DEMO_INIT_PASSWORD`，解决 Docker 改密后一键填入必 401 问题；支持通过 `IIOT_AUTO_STREAM_ON_BOOT` 控制 Docker 模式遥测流自启。
- 补齐维修工单状态流转的按目标状态与归属人细粒度 RBAC 校验，防止 `TECHNICIAN` 越权派单、取消、驳回、操作他人单或自行验收关闭；清理 `SecurityConfig` 废弃放行路径。
- 新增 `WebSocketAuthHandshakeInterceptor` 对 `/ws/telemetry` 强制执行 JWT 握手鉴权，同步前端建连携带令牌与 `frontend/nginx.conf` WebSocket 长连接超时及 `X-Forwarded-For` 透传配置。
- 修复登录审计日志操作人归属偏差，补齐客户端 IP 提取与失败登录/越权拦截独立事务审计留痕（`REQUIRES_NEW`），并增强前端审计日志结果与 IP 列展示。
- 统一 MySQL (`sql/02_seed_demo.sql`) 与 H2 (`data-h2.sql`) 默认告警规则防抖配置（`duration_seconds=2, consecutive_count=3`）；为 `启动机衡.cmd` 新增 `--rebuild` 参数并完善跨平台 `README.md`。
- 新增 `SecurityAndAuditIntegrationTest`（6 项安全与审计集成测试），全量 21 项后端集成测试通过。
