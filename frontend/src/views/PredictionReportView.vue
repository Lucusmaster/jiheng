<template>
  <div>
    <div class="page-header">
      <div>
        <h2 class="page-title">预测性维护、独立对照评测与设备健康报表</h2>
        <p class="page-subtitle">滑动窗口 Z-Score + 趋势斜率可解释评分 · 固定阈值 vs 趋势模型对照实验 · 可用率 / MTTR 报表</p>
      </div>
      <div style="display: flex; gap: 10px; flex-wrap: wrap">
        <el-button v-if="auth.hasAnyRole('ADMIN', 'ENGINEER')" type="primary" :loading="evaluating" @click="runEvaluateAll">
          全量重新评估风险
        </el-button>
        <el-button @click="loadAll">刷新报表</el-button>
      </div>
    </div>

    <el-alert
      type="warning"
      :closable="false"
      show-icon
      style="margin-bottom: 16px"
      title="辅助决策声明：预测性维护风险评分基于滑动窗口统计异常与趋势劣化计算，仅作预防性维护辅助参考，需由设备工程师复核确认，不直接替代确定性故障诊断。"
    />

    <!-- NEW: Independent Benchmark Comparison (Baseline Fixed Threshold vs Trend Risk Score) -->
    <div class="panel-card" style="margin-bottom: 16px">
      <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; flex-wrap: wrap; gap: 10px">
        <div>
          <strong>独立样本对照评测：固定温度阈值（基准） vs 机衡趋势风险评分（创新）</strong>
          <div style="font-size: 12px; color: #64748b; margin-top: 2px">
            固定随机种子独立生成 9 段标注序列（正常波动 / 短时尖峰 / 缓慢劣化 / 突发异常），冻结规则同口径复跑验证
          </div>
        </div>
        <div style="display: flex; align-items: center; gap: 8px; flex-wrap: wrap">
          <span style="font-size: 12px; color: #64748b">种子:</span>
          <el-input-number v-model="benchSeed" :controls="false" size="small" style="width: 110px" />
          <el-button type="primary" plain :loading="benchLoading" @click="runComparisonEval">复跑对照评测</el-button>
        </div>
      </div>

      <div v-if="benchEval">
        <div class="kpi-grid" style="margin-bottom: 14px">
          <div class="kpi-card">
            <span class="kpi-label">基准 · 固定阈值法检出率</span>
            <span class="kpi-value">{{ benchEval.baseline.detected }} / {{ benchEval.baseline.totalFaults }} ({{ benchEval.baseline.detectionRate }}%)</span>
            <span class="kpi-sub">漏报 {{ benchEval.baseline.missed }} · 误报 {{ benchEval.baseline.falsePositivesPerHour }} 次/小时</span>
          </div>
          <div class="kpi-card">
            <span class="kpi-label">创新 · 趋势风险法检出率</span>
            <span class="kpi-value" style="color: #10b981">{{ benchEval.trendModel.detected }} / {{ benchEval.trendModel.totalFaults }} ({{ benchEval.trendModel.detectionRate }}%)</span>
            <span class="kpi-sub">漏报 {{ benchEval.trendModel.missed }} · 误报 {{ benchEval.trendModel.falsePositivesPerHour }} 次/小时</span>
          </div>
          <div class="kpi-card">
            <span class="kpi-label">中位预警提前量增益</span>
            <span class="kpi-value" style="color: #0284c7">+{{ benchEval.trendModel.medianLeadGainOverBaselineSec }} 秒</span>
            <span class="kpi-sub">趋势法相对 75℃ 固定阈值提前发现故障</span>
          </div>
          <div class="kpi-card">
            <span class="kpi-label">独立评测总样本量</span>
            <span class="kpi-value">{{ benchEval.totalSamples }} 点</span>
            <span class="kpi-sub">随机种子 #{{ benchEval.seed }} · 结果完全可复现</span>
          </div>
        </div>

        <div class="report-grid" style="margin-bottom: 12px">
          <div>
            <div style="font-size: 13px; font-weight: 600; margin-bottom: 6px">典型缓慢劣化段（SEG-D01）温度与风险分对照曲线</div>
            <div ref="benchChartRef" style="width: 100%; height: 240px"></div>
          </div>
          <div>
            <div style="font-size: 13px; font-weight: 600; margin-bottom: 6px">9 段独立序列逐段评测结果</div>
            <el-table :data="benchEval.segments" size="small" border max-height="240">
              <el-table-column prop="segmentId" label="序列" width="80" />
              <el-table-column prop="label" label="场景" min-width="140" show-overflow-tooltip />
              <el-table-column prop="baselineTriggerSec" label="阈值触发(s)" width="90" />
              <el-table-column prop="trendTriggerSec" label="趋势触发(s)" width="90" />
              <el-table-column label="提前量" width="85">
                <template #default="{ row }">
                  <el-tag v-if="row.leadGainSec != null" :type="row.leadGainSec > 0 ? 'success' : 'info'" size="small">
                    {{ row.leadGainSec > 0 ? `+${row.leadGainSec}s` : `${row.leadGainSec}s` }}
                  </el-tag>
                  <span v-else style="color: #94a3b8">无法比较</span>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </div>
      </div>
    </div>

    <!-- Predictive Maintenance Live Records -->
    <div class="panel-card" style="margin-bottom: 16px">
      <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px">
        <strong>实时预测性维护风险评估记录 (model_prediction)</strong>
      </div>
      <el-table :data="predictions" stripe size="small">
        <el-table-column prop="deviceId" label="设备ID" width="75" />
        <el-table-column prop="algorithmVersion" label="算法版本" width="210" />
        <el-table-column label="风险评分" width="110">
          <template #default="{ row }">
            <strong :style="{ color: riskColor(row.riskLevel) }">{{ row.riskScore }} / 100</strong>
          </template>
        </el-table-column>
        <el-table-column label="风险等级" width="100">
          <template #default="{ row }">
            <el-tag :type="row.riskLevel === 'HIGH' ? 'danger' : row.riskLevel === 'MEDIUM' ? 'warning' : 'success'" size="small">
              {{ row.riskLevel }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="reviewStatus" label="人工复核" width="115" />
        <el-table-column prop="recommendation" label="辅助维护建议" min-width="260" show-overflow-tooltip />
        <el-table-column label="操作" width="215" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="inspectFactors(row)">可解释依据</el-button>
            <template v-if="auth.hasAnyRole('ADMIN', 'ENGINEER') && row.reviewStatus === 'UNREVIEWED'">
              <el-button link type="success" @click="review(row, 'CONFIRMED')">确认</el-button>
              <el-button link type="info" @click="review(row, 'DISMISSED')">误报</el-button>
            </template>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- Health Report Chart + Table -->
    <div class="report-grid">
      <div class="panel-card">
        <strong style="display: block; margin-bottom: 10px">各电机可用率 (%) 与累计告警对比</strong>
        <div ref="healthChartRef" style="width: 100%; height: 280px"></div>
      </div>

      <div class="panel-card">
        <strong style="display: block; margin-bottom: 10px">报表统计口径说明</strong>
        <div v-for="(desc, key) in metricDefinitions" :key="key" class="def-item">
          <span class="mono def-key">{{ key }}</span>
          <p class="def-desc">{{ desc }}</p>
        </div>
      </div>
    </div>

    <div class="panel-card" style="margin-top: 16px">
      <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 10px; flex-wrap: wrap; gap: 10px">
        <strong>输送车间设备健康明细报表（近 {{ reportWindowDays }} 天）</strong>
        <div style="display: flex; align-items: center; gap: 8px">
          <span style="font-size: 12px; color: #64748b">统计窗口：</span>
          <el-select v-model="reportWindowDays" size="small" style="width: 110px" @change="loadAll">
            <el-option :value="1" label="近 1 天" />
            <el-option :value="7" label="近 7 天" />
            <el-option :value="30" label="近 30 天" />
          </el-select>
        </div>
      </div>
      <el-table :data="healthDevices" stripe>
        <el-table-column prop="deviceCode" label="设备编码" width="120" />
        <el-table-column prop="deviceName" label="设备名称" min-width="150" />
        <el-table-column prop="onlineStatus" label="当前状态" width="115" />
        <el-table-column prop="alertCount" label="告警数" width="85" />
        <el-table-column prop="criticalAlertCount" label="严重告警" width="90" />
        <el-table-column prop="maintenanceCount" label="维修单数" width="90" />
        <el-table-column prop="downtimeMinutes" label="停机时长(分)" width="115" />
        <el-table-column prop="mttrMinutes" label="MTTR(分)" width="100" />
        <el-table-column label="设备可用率" width="120">
          <template #default="{ row }">
            <strong style="color: #0284c7">{{ row.availabilityRate }}%</strong>
          </template>
        </el-table-column>
        <el-table-column label="最新风险分" width="115">
          <template #default="{ row }">{{ row.latestRiskScore }} ({{ row.latestRiskLevel }})</template>
        </el-table-column>
      </el-table>
    </div>

    <!-- Explainable Factors Modal -->
    <el-dialog v-model="factorVisible" title="预测性维护可解释指标分解" width="680px">
      <div v-if="parsedFactor">
        <el-alert :title="parsedFactor.disclaimer" type="info" :closable="false" style="margin-bottom: 14px" />
        <div class="score-pills" v-if="parsedFactor.scoreBreakdown">
          <div class="pill">Z-Score 异常偏离贡献：<strong>{{ parsedFactor.scoreBreakdown.zScoreDeviation }}</strong> / 45</div>
          <div class="pill">线性趋势劣化贡献：<strong>{{ parsedFactor.scoreBreakdown.trendSlope }}</strong> / 35</div>
          <div class="pill">阈值逼近与24h告警贡献：<strong>{{ parsedFactor.scoreBreakdown.proximityAndAlerts }}</strong> / 20</div>
        </div>
        <el-table :data="parsedFactor.metricFactors || []" size="small" border style="margin-top: 12px">
          <el-table-column prop="metricName" label="指标" width="95" />
          <el-table-column prop="latestValue" label="最新值" width="80" />
          <el-table-column prop="windowMean" label="窗均值" width="80" />
          <el-table-column prop="zScore" label="Z-Score" width="85" />
          <el-table-column prop="trendSlope" label="趋势斜率" width="95" />
          <el-table-column prop="normalRange" label="正常范围" width="120" />
          <el-table-column prop="status" label="状态" />
        </el-table>
      </div>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { nextTick, onMounted, onUnmounted, ref } from 'vue'
import * as echarts from 'echarts'
import { ElMessage } from 'element-plus'
import { predictionApi, reportApi } from '../api/iiot'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const evaluating = ref(false)
const benchLoading = ref(false)
const benchSeed = ref(20260401)
const benchEval = ref<any>(null)

const predictions = ref<any[]>([])
const healthDevices = ref<any[]>([])
const metricDefinitions = ref<Record<string, string>>({})
const reportWindowDays = ref(7)

const factorVisible = ref(false)
const parsedFactor = ref<any>(null)

const healthChartRef = ref<HTMLElement | null>(null)
const benchChartRef = ref<HTMLElement | null>(null)
let healthChart: echarts.ECharts | null = null
let benchChart: echarts.ECharts | null = null

function riskColor(level: string) {
  if (level === 'HIGH') return '#ef4444'
  if (level === 'MEDIUM') return '#f59e0b'
  return '#10b981'
}

function renderHealthChart() {
  if (!healthChart) return
  const names = healthDevices.value.map((d) => d.deviceCode)
  const avail = healthDevices.value.map((d) => d.availabilityRate)
  const alerts = healthDevices.value.map((d) => d.alertCount)
  healthChart.setOption({
    tooltip: { trigger: 'axis' },
    legend: { data: ['可用率(%)', '告警次数'], bottom: 0 },
    grid: { left: 48, right: 44, top: 24, bottom: 38 },
    xAxis: { type: 'category', data: names, axisLabel: { fontSize: 11 } },
    yAxis: [
      { type: 'value', name: '%', min: 0, max: 100 },
      { type: 'value', name: '次', minInterval: 1 }
    ],
    series: [
      { name: '可用率(%)', type: 'bar', data: avail, barMaxWidth: 28, itemStyle: { color: '#0284c7', borderRadius: [4, 4, 0, 0] } },
      { name: '告警次数', type: 'line', yAxisIndex: 1, data: alerts, lineStyle: { width: 2.5, color: '#ef4444' }, itemStyle: { color: '#ef4444' } }
    ]
  })
}

function renderBenchChart() {
  if (!benchChartRef.value || !benchEval.value) return
  if (!benchChart) benchChart = echarts.init(benchChartRef.value)
  const curve = benchEval.value.showcaseCurve || []
  benchChart.setOption({
    tooltip: { trigger: 'axis' },
    legend: { data: ['轴承温度(℃)', '趋势风险分'], bottom: 0 },
    grid: { left: 45, right: 45, top: 20, bottom: 35 },
    xAxis: { type: 'category', data: curve.map((c: any) => `${c.sec}s`), axisLabel: { fontSize: 10 } },
    yAxis: [
      { type: 'value', name: '℃', min: 50, max: 90 },
      { type: 'value', name: '分', min: 0, max: 100 }
    ],
    series: [
      {
        name: '轴承温度(℃)',
        type: 'line',
        smooth: true,
        showSymbol: false,
        data: curve.map((c: any) => c.temperature),
        lineStyle: { width: 2, color: '#ef4444' },
        markLine: { silent: true, data: [{ yAxis: 75, name: '75℃ 固定阈值' }], lineStyle: { color: '#ef4444', type: 'dashed' } }
      },
      {
        name: '趋势风险分',
        type: 'line',
        yAxisIndex: 1,
        smooth: true,
        showSymbol: false,
        data: curve.map((c: any) => c.riskScore),
        lineStyle: { width: 2.5, color: '#184cb0' },
        markLine: { silent: true, data: [{ yAxis: 58, name: '58分 风险预警' }], lineStyle: { color: '#184cb0', type: 'dashed' } }
      }
    ]
  })
}

async function runComparisonEval() {
  benchLoading.value = true
  try {
    const res = await predictionApi.benchmarkEval(benchSeed.value, 75.0, 58.0)
    benchEval.value = res.data
    await nextTick()
    renderBenchChart()
  } finally {
    benchLoading.value = false
  }
}

async function loadAll() {
  const [pRes, rRes] = await Promise.all([predictionApi.list(), reportApi.deviceHealth(reportWindowDays.value)])
  predictions.value = pRes.data
  healthDevices.value = rRes.data.devices || []
  metricDefinitions.value = rRes.data.metricDefinitions || {}
  renderHealthChart()
}

async function runEvaluateAll() {
  evaluating.value = true
  try {
    await predictionApi.evaluateAll(15)
    ElMessage.success('全量设备预测性风险评估已完成')
    await loadAll()
  } finally {
    evaluating.value = false
  }
}

async function review(row: any, status: string) {
  await predictionApi.review(row.id, status)
  ElMessage.success('人工复核意见已记录')
  await loadAll()
}

function inspectFactors(row: any) {
  try {
    parsedFactor.value = JSON.parse(row.explainableFactors || '{}')
  } catch {
    parsedFactor.value = {}
  }
  factorVisible.value = true
}

function handleResize() {
  healthChart?.resize()
  benchChart?.resize()
}

onMounted(async () => {
  if (healthChartRef.value) healthChart = echarts.init(healthChartRef.value)
  window.addEventListener('resize', handleResize)
  await Promise.all([loadAll(), runComparisonEval()])
})

onUnmounted(() => {
  window.removeEventListener('resize', handleResize)
  healthChart?.dispose()
  benchChart?.dispose()
})
</script>

<style scoped>
.report-grid {
  display: grid;
  grid-template-columns: 1.25fr 1fr;
  gap: 14px;
}

@media (max-width: 1000px) {
  .report-grid {
    grid-template-columns: 1fr;
  }
}

.def-item {
  padding: 8px 0;
  border-bottom: 1px dashed #e2e8f0;
}

.def-item:last-child {
  border-bottom: none;
}

.def-key {
  font-size: 12px;
  font-weight: 700;
  color: #0369a1;
}

.def-desc {
  margin: 4px 0 0;
  font-size: 12px;
  color: #475569;
  line-height: 1.5;
}

.score-pills {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
}

.pill {
  flex: 1;
  min-width: 180px;
  background: #f8fafc;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  padding: 10px 12px;
  font-size: 13px;
}
</style>
