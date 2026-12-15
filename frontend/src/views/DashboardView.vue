<template>
  <div>
    <div class="page-header">
      <div>
        <h2 class="page-title">工业设备实时监控大屏</h2>
        <p class="page-subtitle">
          MQTT 遥测实时接入 · WebSocket 毫秒级推送 · 防抖告警与预测性健康态势
        </p>
      </div>
      <div style="display: flex; align-items: center; gap: 10px; flex-wrap: wrap">
        <el-tag :type="wsConnected ? 'success' : 'warning'" effect="light">
          <span class="pulse-dot" :class="wsConnected ? 'online' : 'maintenance'"></span>
          WebSocket {{ wsConnected ? '实时推送中' : '重连中' }}
        </el-tag>
        <el-select v-model="selectedDeviceId" style="width: 240px" @change="loadDeviceCharts">
          <el-option v-for="d in devices" :key="d.id" :label="`${d.deviceCode} · ${d.deviceName}`" :value="d.id" />
        </el-select>
        <el-button v-if="auth.hasAnyRole('ADMIN', 'ENGINEER')" type="danger" plain @click="injectFaultQuick">
          一键注入故障演示
        </el-button>
        <el-button @click="refreshAll">刷新数据</el-button>
      </div>
    </div>

    <!-- Top KPI Strip -->
    <div class="kpi-grid">
      <div class="kpi-card">
        <span class="kpi-label">设备在线率</span>
        <span class="kpi-value">{{ summary.onlineDevices ?? 0 }} / {{ summary.totalDevices ?? 0 }}</span>
        <span class="kpi-sub">故障 {{ summary.faultDevices ?? 0 }} · 维修 {{ summary.maintenanceDevices ?? 0 }} · 离线 {{ summary.offlineDevices ?? 0 }}</span>
      </div>
      <div class="kpi-card">
        <span class="kpi-label">活跃告警事件</span>
        <span class="kpi-value" :style="{ color: (summary.openAlerts ?? 0) > 0 ? '#ef4444' : '#10b981' }">
          {{ summary.openAlerts ?? 0 }}
        </span>
        <span class="kpi-sub">近 7 天累计告警 {{ summary.totalAlerts ?? 0 }} 条</span>
      </div>
      <div class="kpi-card">
        <span class="kpi-label">平均设备可用率</span>
        <span class="kpi-value" style="color: #0284c7">{{ summary.avgAvailabilityRate ?? 100 }}%</span>
        <span class="kpi-sub">平均修复时间 MTTR: {{ summary.overallMttrMinutes ?? 0 }} 分钟</span>
      </div>
      <div class="kpi-card">
        <span class="kpi-label">遥测接入与去重保护</span>
        <span class="kpi-value">{{ stats.acceptedCount ?? 0 }}</span>
        <span class="kpi-sub">
          去重 {{ stats.duplicateCount ?? 0 }} · 乱序 {{ stats.outOfOrderCount ?? 0 }} · 无效拦截 {{ stats.invalidCount ?? 0 }}
        </span>
      </div>
    </div>

    <!-- Selected Device Latest Metric Cards -->
    <div class="panel-card" style="margin-bottom: 16px">
      <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; flex-wrap: wrap; gap: 8px">
        <div style="display: flex; align-items: center; gap: 10px">
          <strong>当前监控设备：{{ currentDevice?.deviceName || '-' }}</strong>
          <span class="mono" style="color: #64748b; font-size: 13px">{{ currentDevice?.deviceCode }}</span>
          <el-tag :type="statusTagType(currentDevice?.onlineStatus)" size="small">
            {{ currentDevice?.onlineStatus || 'UNKNOWN' }}
          </el-tag>
        </div>
        <span style="font-size: 12px; color: #64748b">
          安装位置：{{ currentDevice?.location || '-' }} · 最近上报：{{ formatTime(currentDevice?.lastSeenAt) }}
        </span>
      </div>

      <div class="metric-strip">
        <div v-for="m in latestMetrics" :key="m.metricCode" class="metric-box">
          <div class="metric-head">
            <span>{{ m.metricName }} ({{ m.metricCode }})</span>
            <el-tag size="small" :type="isMetricExceeded(m) ? 'danger' : 'success'" effect="plain">
              {{ isMetricExceeded(m) ? '超正常上限' : '正常' }}
            </el-tag>
          </div>
          <div class="metric-val" :style="{ color: isMetricExceeded(m) ? '#ef4444' : '#0f172a' }">
            {{ m.value ?? '--' }} <small>{{ m.unit }}</small>
          </div>
          <div class="metric-foot">
            正常范围 {{ m.normalLow }}~{{ m.normalHigh }} {{ m.unit }} · 接入延迟 {{ m.ingestDelayMs ?? 0 }}ms
          </div>
        </div>
      </div>
    </div>

    <!-- Real-time ECharts Trends -->
    <div class="charts-grid">
      <div class="panel-card">
        <div class="chart-title">温度实时趋势 (temperature / ℃)</div>
        <div ref="tempChartRef" class="chart-box"></div>
      </div>
      <div class="panel-card">
        <div class="chart-title">振动速度实时趋势 (vibration / mm/s)</div>
        <div ref="vibChartRef" class="chart-box"></div>
      </div>
      <div class="panel-card">
        <div class="chart-title">运行电流实时趋势 (current / A)</div>
        <div ref="currChartRef" class="chart-box"></div>
      </div>
    </div>

    <!-- Recent Alerts + Device Status Overview -->
    <div class="bottom-grid">
      <div class="panel-card">
        <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 10px">
          <strong>最新告警动态</strong>
          <el-button link type="primary" @click="$router.push('/alerts')">查看全部</el-button>
        </div>
        <el-table :data="recentAlerts" size="small" stripe>
          <el-table-column prop="alertNo" label="告警编号" width="165" />
          <el-table-column prop="metricCode" label="指标" width="95" />
          <el-table-column prop="triggerValue" label="触发值" width="80" />
          <el-table-column label="级别" width="90">
            <template #default="{ row }">
              <el-tag :type="row.severity === 'CRITICAL' ? 'danger' : 'warning'" size="small">{{ row.severity }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="status" label="状态" width="110" />
          <el-table-column prop="triggerReason" label="触发依据" show-overflow-tooltip />
        </el-table>
      </div>

      <div class="panel-card">
        <div style="display: flex; justify-content: space-between; align-items: center; margin-bottom: 10px">
          <strong>产线设备在线态势</strong>
          <el-button link type="primary" @click="$router.push('/devices')">设备台账</el-button>
        </div>
        <el-table :data="devices" size="small" stripe @row-click="(row: any) => selectDevice(row.id)" style="cursor: pointer">
          <el-table-column prop="deviceCode" label="设备编码" width="130" />
          <el-table-column prop="deviceName" label="名称" show-overflow-tooltip />
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <span class="pulse-dot" :class="(row.onlineStatus || 'offline').toLowerCase()"></span>
              <span>{{ row.onlineStatus }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="location" label="位置" width="95" />
        </el-table>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import * as echarts from 'echarts'
import { ElMessage, ElNotification } from 'element-plus'
import { alertApi, deviceApi, reportApi, simulatorApi } from '../api/iiot'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const devices = ref<any[]>([])
const selectedDeviceId = ref<number>(5)
const latestMetrics = ref<any[]>([])
const recentAlerts = ref<any[]>([])
const summary = ref<any>({})
const stats = ref<any>({})
const wsConnected = ref(false)

const tempChartRef = ref<HTMLElement | null>(null)
const vibChartRef = ref<HTMLElement | null>(null)
const currChartRef = ref<HTMLElement | null>(null)

let tempChart: echarts.ECharts | null = null
let vibChart: echarts.ECharts | null = null
let currChart: echarts.ECharts | null = null
let ws: WebSocket | null = null
let pollTimer: number | null = null

const seriesData = ref<Record<string, { times: string[]; values: number[] }>>({
  temperature: { times: [], values: [] },
  vibration: { times: [], values: [] },
  current: { times: [], values: [] }
})

const currentDevice = computed(() => devices.value.find((d) => d.id === selectedDeviceId.value))

function formatTime(t?: string) {
  if (!t) return '--'
  return t.replace('T', ' ').slice(0, 19)
}

function shortTime(t?: string) {
  if (!t) return ''
  const s = t.replace('T', ' ')
  return s.length >= 19 ? s.slice(11, 19) : s
}

function statusTagType(status?: string) {
  if (status === 'ONLINE') return 'success'
  if (status === 'FAULT') return 'danger'
  if (status === 'MAINTENANCE') return 'warning'
  return 'info'
}

function isMetricExceeded(m: any) {
  return m.value != null && m.normalHigh != null && Number(m.value) > Number(m.normalHigh)
}

function renderChart(chart: echarts.ECharts | null, metric: string, color: string, unit: string) {
  if (!chart) return
  const d = seriesData.value[metric] || { times: [], values: [] }
  chart.setOption({
    grid: { left: 44, right: 16, top: 18, bottom: 26 },
    tooltip: { trigger: 'axis' },
    xAxis: { type: 'category', data: d.times, axisLabel: { fontSize: 10, color: '#64748b' } },
    yAxis: {
      type: 'value',
      name: unit,
      nameTextStyle: { fontSize: 10, color: '#64748b' },
      splitLine: { lineStyle: { color: '#f1f5f9' } }
    },
    series: [
      {
        type: 'line',
        smooth: true,
        showSymbol: false,
        data: d.values,
        lineStyle: { width: 2.5, color },
        areaStyle: {
          color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
            { offset: 0, color: color + '33' },
            { offset: 1, color: color + '02' }
          ])
        }
      }
    ]
  })
}

async function loadDeviceCharts() {
  if (!selectedDeviceId.value) return
  const [latestRes, tempRes, vibRes, currRes] = await Promise.all([
    deviceApi.latestMetrics(selectedDeviceId.value),
    deviceApi.telemetry(selectedDeviceId.value, { metricCode: 'temperature', limit: 40 }),
    deviceApi.telemetry(selectedDeviceId.value, { metricCode: 'vibration', limit: 40 }),
    deviceApi.telemetry(selectedDeviceId.value, { metricCode: 'current', limit: 40 })
  ])
  latestMetrics.value = latestRes.data
  seriesData.value.temperature = {
    times: tempRes.data.map((r: any) => shortTime(r.collectedAt)),
    values: tempRes.data.map((r: any) => Number(r.metricValue))
  }
  seriesData.value.vibration = {
    times: vibRes.data.map((r: any) => shortTime(r.collectedAt)),
    values: vibRes.data.map((r: any) => Number(r.metricValue))
  }
  seriesData.value.current = {
    times: currRes.data.map((r: any) => shortTime(r.collectedAt)),
    values: currRes.data.map((r: any) => Number(r.metricValue))
  }
  renderChart(tempChart, 'temperature', '#ef4444', '℃')
  renderChart(vibChart, 'vibration', '#f59e0b', 'mm/s')
  renderChart(currChart, 'current', '#0284c7', 'A')
}

async function refreshAll() {
  const [devRes, healthRes, alertRes, statsRes] = await Promise.all([
    deviceApi.page({ page: 1, size: 50 }),
    reportApi.deviceHealth(7),
    alertApi.pageAlerts({ page: 1, size: 6 }),
    deviceApi.stats()
  ])
  devices.value = devRes.data.records
  if (!devices.value.some((d) => d.id === selectedDeviceId.value) && devices.value.length > 0) {
    selectedDeviceId.value = devices.value[0].id
  }
  summary.value = healthRes.data.summary || {}
  recentAlerts.value = alertRes.data.records
  stats.value = statsRes.data
  await loadDeviceCharts()
}

function selectDevice(id: number) {
  selectedDeviceId.value = id
  loadDeviceCharts()
}

async function injectFaultQuick() {
  await simulatorApi.runScenario('FAULT_SPIKE', selectedDeviceId.value)
  ElMessage.warning('已向当前设备注入连续高温与高振动异常数据，请观察告警与曲线变化')
  await refreshAll()
}

function connectWs() {
  const token = localStorage.getItem('iiot_token') || ''
  if (!token) {
    wsConnected.value = false
    return
  }
  const proto = window.location.protocol === 'https:' ? 'wss' : 'ws'
  ws = new WebSocket(`${proto}://${window.location.host}/ws/telemetry?token=${encodeURIComponent(token)}`)
  ws.onopen = () => {
    wsConnected.value = true
  }
  ws.onclose = () => {
    wsConnected.value = false
  }
  ws.onmessage = (ev) => {
    try {
      const msg = JSON.parse(ev.data)
      if (msg.type === 'TELEMETRY') {
        const p = msg.payload
        stats.value.acceptedCount = (stats.value.acceptedCount || 0) + 1
        if (p.deviceId === selectedDeviceId.value) {
          const idx = latestMetrics.value.findIndex((m) => m.metricCode === p.metricCode)
          if (idx >= 0) {
            latestMetrics.value[idx] = { ...latestMetrics.value[idx], ...p }
          }
          const bucket = seriesData.value[p.metricCode]
          if (bucket) {
            bucket.times.push(shortTime(p.collectedAt))
            bucket.values.push(Number(p.value))
            if (bucket.times.length > 40) {
              bucket.times.shift()
              bucket.values.shift()
            }
            if (p.metricCode === 'temperature') renderChart(tempChart, 'temperature', '#ef4444', '℃')
            if (p.metricCode === 'vibration') renderChart(vibChart, 'vibration', '#f59e0b', 'mm/s')
            if (p.metricCode === 'current') renderChart(currChart, 'current', '#0284c7', 'A')
          }
        }
      } else if (msg.type === 'ALERT') {
        const a = msg.payload
        ElNotification({
          title: `新告警 [${a.severity}] ${a.deviceCode}`,
          message: a.triggerReason,
          type: a.severity === 'CRITICAL' ? 'error' : 'warning',
          duration: 4500
        })
        refreshAll()
      } else if (msg.type === 'DEVICE_STATUS') {
        refreshAll()
      }
    } catch {
      // ignore malformed frame
    }
  }
}

function handleResize() {
  tempChart?.resize()
  vibChart?.resize()
  currChart?.resize()
}

onMounted(async () => {
  if (tempChartRef.value) tempChart = echarts.init(tempChartRef.value)
  if (vibChartRef.value) vibChart = echarts.init(vibChartRef.value)
  if (currChartRef.value) currChart = echarts.init(currChartRef.value)
  window.addEventListener('resize', handleResize)
  await refreshAll()
  connectWs()
  pollTimer = window.setInterval(async () => {
    const s = await deviceApi.stats()
    stats.value = s.data
  }, 8000)
})

onUnmounted(() => {
  window.removeEventListener('resize', handleResize)
  ws?.close()
  if (pollTimer) clearInterval(pollTimer)
  tempChart?.dispose()
  vibChart?.dispose()
  currChart?.dispose()
})
</script>

<style scoped>
.metric-strip {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 12px;
}

.metric-box {
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  padding: 12px 14px;
  background: #f8fafc;
}

.metric-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
  color: #475569;
}

.metric-val {
  font-size: 28px;
  font-weight: 800;
  margin: 6px 0;
}

.metric-val small {
  font-size: 13px;
  font-weight: 500;
  color: #64748b;
}

.metric-foot {
  font-size: 11px;
  color: #64748b;
}

.charts-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(310px, 1fr));
  gap: 14px;
  margin-bottom: 16px;
}

.chart-title {
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 8px;
  color: #1e293b;
}

.chart-box {
  width: 100%;
  height: 220px;
}

.bottom-grid {
  display: grid;
  grid-template-columns: 1.4fr 1fr;
  gap: 14px;
}

@media (max-width: 1100px) {
  .bottom-grid {
    grid-template-columns: 1fr;
  }
}
</style>
