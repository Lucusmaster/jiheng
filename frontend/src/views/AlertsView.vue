<template>
  <div>
    <div class="page-header">
      <div>
        <h2 class="page-title">告警中心与防抖规则配置</h2>
        <p class="page-subtitle">支持阈值+连续命中/持续时长防抖、防告警风暴、告警确认、升级与一键转维修工单</p>
      </div>
      <div style="display: flex; align-items: center; gap: 12px">
        <el-tag :type="wsConnected ? 'success' : 'info'" effect="plain" size="small">
          {{ wsConnected ? 'WebSocket 实时同步' : '实时推送重连中' }}
        </el-tag>
        <el-button v-if="auth.hasAnyRole('ADMIN', 'ENGINEER')" type="primary" @click="ruleVisible = true">
          新建告警规则
        </el-button>
      </div>
    </div>

    <div class="panel-card">
      <el-tabs v-model="activeTab">
        <el-tab-pane label="告警事件列表" name="events">
          <div style="display: flex; gap: 10px; margin-bottom: 12px; flex-wrap: wrap">
            <el-select v-model="alertQuery.status" placeholder="告警状态" clearable style="width: 150px">
              <el-option label="OPEN" value="OPEN" />
              <el-option label="ACKNOWLEDGED" value="ACKNOWLEDGED" />
              <el-option label="ESCALATED" value="ESCALATED" />
              <el-option label="CLOSED" value="CLOSED" />
            </el-select>
            <el-select v-model="alertQuery.severity" placeholder="告警级别" clearable style="width: 140px">
              <el-option label="CRITICAL" value="CRITICAL" />
              <el-option label="WARNING" value="WARNING" />
              <el-option label="INFO" value="INFO" />
            </el-select>
            <el-button type="primary" plain @click="loadAlerts">筛选</el-button>
          </div>

          <el-table :data="alerts" stripe v-loading="loading">
            <el-table-column prop="alertNo" label="告警编号" width="180" />
            <el-table-column prop="deviceId" label="设备ID" width="75" />
            <el-table-column prop="metricCode" label="指标" width="105" />
            <el-table-column label="触发值 / 阈值" width="130">
              <template #default="{ row }">{{ row.triggerValue }} / {{ row.thresholdValue }}</template>
            </el-table-column>
            <el-table-column label="级别" width="100">
              <template #default="{ row }">
                <el-tag :type="row.severity === 'CRITICAL' ? 'danger' : row.severity === 'WARNING' ? 'warning' : 'info'" size="small">
                  {{ row.severity }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="status" label="状态" width="120" />
            <el-table-column prop="alertLatencyMs" label="延迟(ms)" width="90" />
            <el-table-column prop="triggerReason" label="触发依据" min-width="210" show-overflow-tooltip />
            <el-table-column label="操作" width="215" fixed="right" v-if="auth.hasAnyRole('ADMIN', 'ENGINEER')">
              <template #default="{ row }">
                <el-button v-if="row.status === 'OPEN' || row.status === 'ESCALATED'" link type="primary" @click="ackAlert(row)">
                  确认
                </el-button>
                <el-button v-if="!row.maintenanceOrderId && row.status !== 'CLOSED'" link type="warning" @click="openConvert(row)">
                  转维修工单
                </el-button>
                <el-tag v-else-if="row.maintenanceOrderId" size="small" type="success" style="margin-right: 6px">已转单</el-tag>
                <el-button v-if="row.status !== 'CLOSED'" link type="danger" @click="closeAlert(row)">关闭</el-button>
              </template>
            </el-table-column>
          </el-table>

          <div style="display: flex; justify-content: flex-end; margin-top: 12px">
            <el-pagination
              v-model:current-page="alertQuery.page"
              v-model:page-size="alertQuery.size"
              :total="alertTotal"
              layout="total, prev, pager, next"
              @current-change="loadAlerts"
            />
          </div>
        </el-tab-pane>

        <el-tab-pane label="告警规则管理" name="rules">
          <el-table :data="rules" stripe>
            <el-table-column prop="ruleName" label="规则名称" min-width="170" />
            <el-table-column prop="deviceType" label="适用类型" width="110" />
            <el-table-column prop="metricCode" label="指标" width="105" />
            <el-table-column label="触发条件" width="160">
              <template #default="{ row }">
                <template v-if="row.operatorType === 'BETWEEN_OUT'">
                  {{ row.thresholdValue }} ~ {{ row.thresholdSecondary }} 区间外
                </template>
                <template v-else>{{ row.operatorType }} {{ row.thresholdValue }}</template>
              </template>
            </el-table-column>
            <el-table-column label="防抖策略" width="160">
              <template #default="{ row }">连续 {{ row.consecutiveCount }} 次 / {{ row.durationSeconds }}s</template>
            </el-table-column>
            <el-table-column prop="severity" label="级别" width="100" />
            <el-table-column prop="escalateAfterMin" label="升级(分)" width="90" />
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-switch
                  :model-value="row.enabled === 1"
                  :disabled="!auth.hasAnyRole('ADMIN', 'ENGINEER')"
                  @change="(val: any) => toggleRule(row, val ? 1 : 0)"
                />
              </template>
            </el-table-column>
            <el-table-column label="操作" width="90" v-if="auth.hasAnyRole('ADMIN', 'ENGINEER')">
              <template #default="{ row }">
                <el-button link type="danger" @click="deleteRule(row)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- Create Rule Dialog -->
    <el-dialog v-model="ruleVisible" title="创建告警防抖规则" width="500px">
      <el-form :model="ruleForm" label-width="115px">
        <el-form-item label="规则名称"><el-input v-model="ruleForm.ruleName" /></el-form-item>
        <el-form-item label="适用设备类型">
          <el-select v-model="ruleForm.deviceType" clearable placeholder="留空表示全设备类型" style="width: 100%">
            <el-option label="CNC" value="CNC" />
            <el-option label="MOTOR" value="MOTOR" />
            <el-option label="PUMP" value="PUMP" />
            <el-option label="COMPRESSOR" value="COMPRESSOR" />
          </el-select>
        </el-form-item>
        <el-form-item label="监控指标">
          <el-select v-model="ruleForm.metricCode" style="width: 100%">
            <el-option label="温度 (temperature)" value="temperature" />
            <el-option label="振动 (vibration)" value="vibration" />
            <el-option label="电流 (current)" value="current" />
          </el-select>
        </el-form-item>
        <el-form-item label="比较条件">
          <el-select v-model="ruleForm.operatorType" style="width: 100%">
            <el-option label="大于 (GT)" value="GT" />
            <el-option label="大于等于 (GTE)" value="GTE" />
            <el-option label="小于 (LT)" value="LT" />
            <el-option label="小于等于 (LTE)" value="LTE" />
            <el-option label="区间外 (BETWEEN_OUT)" value="BETWEEN_OUT" />
          </el-select>
        </el-form-item>
        <el-form-item :label="ruleForm.operatorType === 'BETWEEN_OUT' ? '区间下限' : '主阈值'">
          <el-input-number v-model="ruleForm.thresholdValue" :precision="2" />
        </el-form-item>
        <el-form-item v-if="ruleForm.operatorType === 'BETWEEN_OUT'" label="区间上限">
          <el-input-number v-model="ruleForm.thresholdSecondary" :precision="2" />
        </el-form-item>
        <div v-if="ruleForm.operatorType === 'BETWEEN_OUT'" class="form-hint">
          数值低于下限或高于上限时判定为越限（区间内为正常）
        </div>
        <el-form-item label="连续命中防抖"><el-input-number v-model="ruleForm.consecutiveCount" :min="1" :max="20" /></el-form-item>
        <el-form-item label="持续秒数防抖"><el-input-number v-model="ruleForm.durationSeconds" :min="0" :max="600" /></el-form-item>
        <el-form-item label="告警级别">
          <el-select v-model="ruleForm.severity" style="width: 100%">
            <el-option label="CRITICAL" value="CRITICAL" />
            <el-option label="WARNING" value="WARNING" />
            <el-option label="INFO" value="INFO" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="ruleVisible = false">取消</el-button>
        <el-button type="primary" @click="submitRule">保存规则</el-button>
      </template>
    </el-dialog>

    <!-- Convert to Maintenance Order Dialog -->
    <el-dialog v-model="convertVisible" title="告警转维修工单" width="460px">
      <el-form :model="convertForm" label-width="100px">
        <el-form-item label="来源告警"><span>{{ convertTarget?.alertNo }}</span></el-form-item>
        <el-form-item label="分派维修员">
          <el-select v-model="convertForm.assigneeId" clearable placeholder="可先留空待派单" style="width: 100%">
            <el-option v-for="u in technicians" :key="u.id" :label="u.realName" :value="u.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="派单备注">
          <el-input v-model="convertForm.remark" type="textarea" rows="3" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="convertVisible = false">取消</el-button>
        <el-button type="primary" @click="submitConvert">确认转单</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { alertApi, authApi } from '../api/iiot'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const activeTab = ref('events')
const loading = ref(false)
const wsConnected = ref(false)
const alerts = ref<any[]>([])
const alertTotal = ref(0)
const rules = ref<any[]>([])
const technicians = ref<any[]>([])

const alertQuery = reactive({ page: 1, size: 10, status: '', severity: '' })
const ruleVisible = ref(false)
const ruleForm = reactive({
  ruleName: '',
  deviceType: 'CNC',
  metricCode: 'temperature',
  operatorType: 'GT',
  thresholdValue: 82,
  thresholdSecondary: undefined as number | undefined,
  consecutiveCount: 3,
  durationSeconds: 0,
  severity: 'CRITICAL'
})

const convertVisible = ref(false)
const convertTarget = ref<any>(null)
const convertForm = reactive({ assigneeId: undefined as number | undefined, remark: '' })

async function loadAlerts() {
  loading.value = true
  try {
    const res = await alertApi.pageAlerts(alertQuery)
    alerts.value = res.data.records
    alertTotal.value = res.data.total
  } finally {
    loading.value = false
  }
}

async function loadRules() {
  const res = await alertApi.pageRules({ page: 1, size: 50 })
  rules.value = res.data.records
}

async function ackAlert(row: any) {
  await alertApi.acknowledge(row.id, '工程师已现场核实确认')
  ElMessage.success('告警已确认')
  loadAlerts()
}

async function closeAlert(row: any) {
  await alertApi.close(row.id, '异常解除关闭告警')
  ElMessage.success('告警已关闭')
  loadAlerts()
}

function openConvert(row: any) {
  convertTarget.value = row
  convertForm.assigneeId = technicians.value[0]?.id
  convertForm.remark = `由告警 ${row.alertNo} 自动转单处理`
  convertVisible.value = true
}

async function submitConvert() {
  await alertApi.convertToOrder(convertTarget.value.id, convertForm)
  ElMessage.success('已成功转为维修工单')
  convertVisible.value = false
  loadAlerts()
}

async function submitRule() {
  if (!ruleForm.ruleName.trim()) {
    ElMessage.warning('请填写规则名称')
    return
  }
  if (ruleForm.operatorType === 'BETWEEN_OUT') {
    if (ruleForm.thresholdSecondary == null) {
      ElMessage.warning('区间外告警必须填写区间上限（次阈值）')
      return
    }
    if (ruleForm.thresholdSecondary <= ruleForm.thresholdValue) {
      ElMessage.warning('区间上限必须大于区间下限（主阈值）')
      return
    }
  }
  const payload = {
    ...ruleForm,
    ruleName: ruleForm.ruleName.trim(),
    thresholdSecondary: ruleForm.operatorType === 'BETWEEN_OUT' ? ruleForm.thresholdSecondary : undefined
  }
  await alertApi.createRule(payload)
  ElMessage.success('告警规则创建成功')
  ruleVisible.value = false
  loadRules()
}

async function toggleRule(row: any, enabled: number) {
  await alertApi.toggleRule(row.id, enabled)
  ElMessage.success('规则状态已更新')
  loadRules()
}

async function deleteRule(row: any) {
  await alertApi.deleteRule(row.id)
  ElMessage.success('规则已删除')
  loadRules()
}

// ---- WebSocket 实时告警刷新（断线自动重连 + 节流刷新列表） ----
let ws: WebSocket | null = null
let wsReconnectTimer: number | null = null
let refreshTimer: number | null = null
let unmounted = false

function scheduleReconnect() {
  if (unmounted || wsReconnectTimer !== null) return
  wsReconnectTimer = window.setTimeout(() => {
    wsReconnectTimer = null
    connectWs()
  }, 3000)
}

function scheduleAlertRefresh() {
  if (refreshTimer !== null) return
  refreshTimer = window.setTimeout(async () => {
    refreshTimer = null
    try {
      await loadAlerts()
    } catch {
      // 实时刷新失败不打断页面，稍后由其他事件或手动筛选恢复
    }
  }, 600)
}

function connectWs() {
  if (unmounted) return
  const token = localStorage.getItem('iiot_token') || ''
  if (!token) {
    wsConnected.value = false
    return
  }
  const proto = window.location.protocol === 'https:' ? 'wss' : 'ws'
  try {
    ws = new WebSocket(`${proto}://${window.location.host}/ws/telemetry?token=${encodeURIComponent(token)}`)
  } catch {
    scheduleReconnect()
    return
  }
  ws.onopen = () => {
    wsConnected.value = true
  }
  ws.onclose = () => {
    wsConnected.value = false
    ws = null
    scheduleReconnect()
  }
  ws.onerror = () => {
    ws?.close()
  }
  ws.onmessage = (ev) => {
    try {
      const msg = JSON.parse(ev.data)
      // 新告警产生或告警超时升级时，后端广播 ALERT 事件，自动刷新当前列表
      if (msg.type === 'ALERT') {
        scheduleAlertRefresh()
      }
    } catch {
      // 忽略无法解析的推送帧
    }
  }
}

onMounted(async () => {
  connectWs()
  await Promise.all([loadAlerts(), loadRules()])
  if (auth.hasAnyRole('ADMIN', 'ENGINEER', 'SUPERVISOR')) {
    const uRes = await authApi.listUsers('TECHNICIAN')
    technicians.value = uRes.data
  }
})

onUnmounted(() => {
  unmounted = true
  if (wsReconnectTimer !== null) window.clearTimeout(wsReconnectTimer)
  if (refreshTimer !== null) window.clearTimeout(refreshTimer)
  if (ws) {
    ws.onclose = null
    ws.close()
    ws = null
  }
})
</script>

<style scoped>
.form-hint {
  margin: -8px 0 14px 115px;
  font-size: 12px;
  color: #94a3b8;
  line-height: 1.5;
}
</style>
