# 6 号 模拟器与测试

## 负责范围

故障场景、接入压测、模拟器页面和后端集成测试。

## 答辩代码入口

TelemetrySimulatorService.runBenchmark() / IiotPlatformIntegrationTest.test06_outOfOrderTelemetryPreservesLatestSnapshot()

## 提交到 GitHub

这份源码包对应机衡项目的一个模块分工，运行时依赖其他模块。组长先创建共享仓库，并初始化 README 作为公共起点。各成员可以使用自己的 GitHub 账号开分支。

1. 克隆共享仓库，从同一初始提交新建分支 `part/06-simulator-testing`。
2. 将 ZIP 解压到仓库根目录，保持原目录层级。审核改动后提交实际负责的内容，再推送分支。
3. 向主分支发起 Pull Request。六份合并后，在仓库根目录按项目 README 启动和测试。

如果共享仓库已包含完整 v2.0 源码，解压相同文件不会产生源码差异。在对应分支提交本模块实际完成的修改或验收工作。
