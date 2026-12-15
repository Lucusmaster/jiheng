<template>
  <div>
    <div class="page-header">
      <div>
        <h2 class="page-title">模拟设备回放与性能压测台</h2>
        <p class="page-subtitle">一键演示答辩必考验收项：故障触发告警、消息去重、乱序到达、无效数据拦截、设备离线与高并发吞吐压测</p>
      </div>
      <div style="display: flex; align-items: center; gap: 10px">
        <span style="font-size: 13px; color: #475569">后台实时模拟遥测流：</span>
        <el-switch v-model="streamRunning" active-text="运行中" inactive-text="已暂停" @change="toggleStream" />
      </div>
    </div>

    <!-- Scenario Runner -->
    <div class="panel-card" style="margin-bottom: 16px">
      <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 14px; flex-wrap: wrap; gap: 10px">
        <strong>选题专属验收场景一键回放</strong>
        <el-select v-model="targetDeviceId" style="width: 240px">
          <el-option v-for="d in devices" :key="d.id" :label="`${d.deviceCode} · ${d.deviceName}`" :value="d.id" />
        </el-select>
      </div>

      <div class="scenario-grid">
        <div v-for="sc in scenarios" :key="sc.code" class="scenario-card">
          <div class="sc-title">{{ sc.title }}</div>
          <p class="sc-desc">{{ sc.desc }}</p>
          <el-button :type="sc.btnType" size="small" :loading="runningCode === sc.code" @click="triggerScenario(sc.code)">
            立即回放演示
          </el-button>
        </div>
      </div>

      <div v-if="lastScenarioOutput" style="margin-top: 16px">
        <div style="font-size: 13px; font-weight: 600; margin-bottom: 6px">最新回放执行证据（JSON 响应）：</div>
        <pre class="json-box">{{ JSON.stringify(lastScenarioOutput, null, 2) }}</pre>
      </div>
    </div>

    <!-- Load Benchmark -->
    <div class="panel-card">
      <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 14px; flex-wrap: wrap; gap: 10px">
        <div>
          <strong>遥测接入并发负载压测（量化验证）</strong>
          <div style="font-size: 12px; color: #64748b; margin-top: 2px">
            测量每秒消息处理能力 (msg/s)、平均/P95 接入延迟与端到端告警延迟
          </div>
        </div>
        <div style="display: flex; align-items: center; gap: 10px; flex-wrap: wrap">
          <el-input-number v-model="benchForm.messageCount" :min="100" :max="2000" :step="100" size="small" />
          <span style="font-size: 12px; color: #64748b">条消息 / 并发线程</span>
          <el-input-number v-model="benchForm.concurrency" :min="1" :max="16" size="small" />
          <el-button type="primary" :loading="benchmarking" @click="runBenchmark">运行压测</el-button>
        </div>
      </div>

      <div v-if="benchResult" class="kpi-grid" style="margin-bottom: 0">
        <div class="kpi-card">
          <span class="kpi-label">入库吞吐量</span>
          <span class="kpi-value" style="color: #0284c7">{{ benchResult.throughputMsgPerSec }} msg/s</span>
          <span class="kpi-sub">总耗时 {{ benchResult.elapsedMs }} ms</span>
        </div>
        <div class="kpi-card">
          <span class="kpi-label">成功入库消息数</span>
          <span class="kpi-value" style="color: #10b981">{{ benchResult.acceptedMessages }} / {{ benchResult.totalMessages }}</span>
          <span class="kpi-sub">并发线程 {{ benchResult.concurrency }}</span>
          <span class="kpi-sub">重复 {{ benchResult.duplicateRejected }} · 拒收 {{ benchResult.rejectedMessages }} · 失败 {{ benchResult.failedMessages }} · 超时 {{ benchResult.timedOutMessages }}</span>
        </div>
        <div class="kpi-card">
          <span class="kpi-label">平均接入延迟</span>
          <span class="kpi-value">{{ formatLatency(benchResult.avgIngestDelayMs) }}</span>
          <span class="kpi-sub">P95 延迟 {{ formatLatency(benchResult.p95IngestDelayMs) }}</span>
        </div>
        <div class="kpi-card">
          <span class="kpi-label">端到端告警延迟</span>
          <span class="kpi-value">{{ formatLatency(benchResult.avgAlertLatencyMs) }}</span>
          <span class="kpi-sub">从采集时间到告警触发</span>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { deviceApi, simulatorApi } from '../api/iiot'

const devices = ref<any[]>([])
const targetDeviceId = ref<number>(5)
const streamRunning = ref(false)
const runningCode = ref('')
const lastScenarioOutput = ref<any>(null)

const benchmarking = ref(false)
const benchForm = reactive({ messageCount: 500, concurrency: 8 })
const benchResult = ref<any>(null)

const scenarios = [
  {
    code: 'FAULT_SPIKE',
    title: '1. 故障注入（触发防抖告警 + 预测评估）',
    desc: '连续推送 4 组高温与高振动数据，验证防抖达标后触发告警并刷新风险分。',
    btnType: 'danger' as const
  },
  {
    code: 'DUPLICATE_MSG',
    title: '2. 重复消息幂等去重演示',
    desc: '以完全相同的 msgId 投递两次，证明第 1 次 ACCEPTED，第 2 次 DUPLICATE 拦截。',
    btnType: 'warning' as const
  },
  {
    code: 'OUT_OF_ORDER',
    title: '3. 乱序到达（保留采集时间不覆写快照）',
    desc: '先发最新时间数据，再发 5 分钟前旧数据，证明按采集时间补录且不覆盖最新值。',
    btnType: 'primary' as const
  },
  {
    code: 'INVALID_DATA',
    title: '4. 无效超界数据拦截演示',
    desc: '发送 999.99℃ 异常脏数据，验证物理区间校验拦截且不误触发告警。',
    btnType: 'info' as const
  },
  {
    code: 'FORCE_OFFLINE',
    title: '5. 设备心跳超时离线检测',
    desc: '模拟设备超过 heartbeat_timeout_sec 未上报，验证状态转 OFFLINE 并留痕。',
    btnType: 'warning' as const
  },
  {
    code: 'NORMAL_BURST',
    title: '6. 正常遥测恢复上线',
    desc: '推送一组正常范围内的温度/振动/电流报文，使离线设备自动恢复 ONLINE。',
    btnType: 'success' as const
  },
  {
    code: 'RECOVERY_COOLING',
    title: '7. 维修后降温恢复序列（<70℃）',
    desc: '回放维修后轴承降温至 61.5℃ 的真实遥测序列，供工程师复核关闭工单。',
    btnType: 'success' as const
  }
]

async function toggleStream(val: any) {
  const res = await simulatorApi.toggleStream(Boolean(val))
  streamRunning.value = res.data.streamRunning
  ElMessage.success(streamRunning.value ? '已开启实时模拟遥测流' : '已暂停实时模拟遥测流')
}

async function triggerScenario(code: string) {
  runningCode.value = code
  try {
    const res = await simulatorApi.runScenario(code, targetDeviceId.value)
    lastScenarioOutput.value = res.data
    ElMessage.success(`场景 [${code}] 回放执行完成`)
  } finally {
    runningCode.value = ''
  }
}

function formatLatency(ms: number | null | undefined) {
  return ms == null ? '无样本' : `${ms} ms`
}

async function runBenchmark() {
  benchmarking.value = true
  benchResult.value = null
  try {
    const res = await simulatorApi.benchmark(benchForm.messageCount, benchForm.concurrency)
    benchResult.value = res.data
    if (res.data.timedOutMessages || res.data.failedMessages) {
      ElMessage.warning("压测存在超时或失败，请查看结果明细")
    } else {
      ElMessage.success(`压测完成：入库吞吐量 ${res.data.throughputMsgPerSec} msg/s`)
    }
  } finally {
    benchmarking.value = false
  }
}

onMounted(async () => {
  const [dRes, sRes] = await Promise.all([deviceApi.page({ page: 1, size: 50 }), simulatorApi.status()])
  devices.value = dRes.data.records
  streamRunning.value = sRes.data.streamRunning
})
</script>

<style scoped>
.scenario-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(270px, 1fr));
  gap: 12px;
}

.scenario-card {
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 14px;
  background: #f8fafc;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 8px;
}

.sc-title {
  font-size: 14px;
  font-weight: 700;
  color: #0f172a;
}

.sc-desc {
  margin: 0;
  font-size: 12px;
  color: #64748b;
  line-height: 1.5;
  flex: 1;
}

.json-box {
  background: #0f172a;
  color: #e2e8f0;
  padding: 14px;
  border-radius: 10px;
  font-size: 12px;
  max-height: 280px;
  overflow: auto;
  margin: 0;
}
</style>
