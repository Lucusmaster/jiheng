# 4 号 预测与报表

## 负责范围

设备风险分、预测评测、设备健康报表和相关页面。

## 答辩代码入口

PredictiveMaintenanceService.evaluateDevice() / PredictiveBenchmarkService.runIndependentEvaluation()

## 提交到 GitHub

这份源码包对应机衡项目的一个模块分工，运行时依赖其他模块。组长先创建共享仓库，并初始化 README 作为公共起点。各成员可以使用自己的 GitHub 账号开分支。

1. 克隆共享仓库，从同一初始提交新建分支 `part/04-prediction-reports`。
2. 将 ZIP 解压到仓库根目录，保持原目录层级。审核改动后提交实际负责的内容，再推送分支。
3. 向主分支发起 Pull Request。六份合并后，在仓库根目录按项目 README 启动和测试。

如果共享仓库已包含完整 v2.0 源码，解压相同文件不会产生源码差异。在对应分支提交本模块实际完成的修改或验收工作。

## 本次优化记录（预测与报表模块）

* 修复 `PredictiveMaintenanceService` 窗口取样：由“按时间升序取 120 条”改为“按 `collected_at` 倒序取最近 120 条后再反转”，避免窗口数据超过 120 条时风险评分基于最早一批样本。
* 修正 `ReportService` 统计口径：MTTR 仅统计窗口内已完工（`COMPLETED`/`CLOSED`）工单；进行中停机按设备最近一次进入 `FAULT`/`OFFLINE`/`MAINTENANCE` 的状态历史时间计算，并裁剪到统计窗口，替换固定 15 分钟估算。
* 预测与报表页支持 1/7/30 天统计窗口切换；修复对照评测“提前量”列空值被误标为“无误报”的文案。
* 新增 `PredictionReportIntegrationTest`（6 项，独立 H2 库、自建数据、无 `@Order` 依赖），覆盖最近窗口取样、可解释因子、角色权限矩阵、复核校验、对照评测可复现性、MTTR/可用率与停机计算；项目集成测试总数由 15 项增加到 21 项。

验证命令：

```powershell
cd backend
mvn test
cd ..\frontend
npm ci
npm run build
```
