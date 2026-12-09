<template>
  <div>
    <div class="page-header">
      <div>
        <h2 class="page-title">设备资产与指标管理</h2>
        <p class="page-subtitle">管理产线工业设备档案、维护周期、心跳超时策略与状态流转记录</p>
      </div>
      <el-button v-if="auth.hasAnyRole('ADMIN')" type="primary" @click="openCreate">注册新设备</el-button>
    </div>

    <div class="panel-card">
      <div style="display: flex; gap: 10px; margin-bottom: 14px; flex-wrap: wrap">
        <el-input v-model="query.keyword" placeholder="搜索编码 / 名称 / 位置" style="width: 220px" clearable @keyup.enter="loadData" />
        <el-select v-model="query.lineId" placeholder="所属产线" clearable style="width: 170px">
          <el-option v-for="l in lines" :key="l.id" :label="l.lineName" :value="l.id" />
        </el-select>
        <el-select v-model="query.status" placeholder="在线状态" clearable style="width: 140px">
          <el-option label="ONLINE" value="ONLINE" />
          <el-option label="FAULT" value="FAULT" />
          <el-option label="MAINTENANCE" value="MAINTENANCE" />
          <el-option label="OFFLINE" value="OFFLINE" />
        </el-select>
        <el-button type="primary" plain @click="loadData">查询</el-button>
      </div>

      <el-table :data="records" stripe v-loading="loading">
        <el-table-column prop="deviceCode" label="设备编码" width="145" />
        <el-table-column prop="deviceName" label="设备名称" min-width="160" />
        <el-table-column prop="deviceType" label="类型" width="110" />
        <el-table-column prop="model" label="型号" width="120" />
        <el-table-column prop="location" label="位置" width="110" />
        <el-table-column label="在线状态" width="125">
          <template #default="{ row }">
            <span class="pulse-dot" :class="(row.onlineStatus || 'offline').toLowerCase()"></span>
            <span>{{ row.onlineStatus }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="maintenanceCycleDays" label="维护周期(天)" width="110" />
        <el-table-column label="启停" width="85">
          <template #default="{ row }">
            <el-tag :type="row.enabled === 1 ? 'success' : 'info'" size="small">
              {{ row.enabled === 1 ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)">指标与状态史</el-button>
            <el-button v-if="auth.hasAnyRole('ADMIN')" link type="warning" @click="toggleEnable(row)">
              {{ row.enabled === 1 ? '停用' : '启用' }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>

      <div style="display: flex; justify-content: flex-end; margin-top: 14px">
        <el-pagination
          v-model:current-page="query.page"
          v-model:page-size="query.size"
          :total="total"
          layout="total, prev, pager, next"
          @current-change="loadData"
        />
      </div>
    </div>

    <!-- Register Device Dialog -->
    <el-dialog v-model="createVisible" title="注册工业设备" width="520px">
      <el-form :model="form" label-width="110px">
        <el-form-item label="设备编码"><el-input v-model="form.deviceCode" placeholder="如 DEV-CNC-003" /></el-form-item>
        <el-form-item label="设备名称"><el-input v-model="form.deviceName" placeholder="如 五轴数控加工中心 #3" /></el-form-item>
        <el-form-item label="设备型号"><el-input v-model="form.model" placeholder="如 DMG-5X-200" /></el-form-item>
        <el-form-item label="设备类型">
          <el-select v-model="form.deviceType" style="width: 100%">
            <el-option label="CNC" value="CNC" />
            <el-option label="MOTOR" value="MOTOR" />
            <el-option label="PUMP" value="PUMP" />
            <el-option label="COMPRESSOR" value="COMPRESSOR" />
          </el-select>
        </el-form-item>
        <el-form-item label="所属产线">
          <el-select v-model="form.lineId" style="width: 100%">
            <el-option v-for="l in lines" :key="l.id" :label="l.lineName" :value="l.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="安装位置"><el-input v-model="form.location" placeholder="如 A1-工位03" /></el-form-item>
        <el-form-item label="维护周期(天)"><el-input-number v-model="form.maintenanceCycleDays" :min="1" :max="365" /></el-form-item>
        <el-form-item label="离线超时(秒)"><el-input-number v-model="form.heartbeatTimeoutSec" :min="10" :max="600" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" @click="submitCreate">确认注册</el-button>
      </template>
    </el-dialog>

    <!-- Detail Drawer -->
    <el-drawer v-model="detailVisible" :title="`设备详情 · ${activeDevice?.deviceName || ''}`" size="560px">
      <h4 style="margin-top: 0">采集指标定义（物理有效区间 &amp; 正常范围）</h4>
      <el-table :data="deviceMetrics" size="small" border style="margin-bottom: 18px">
        <el-table-column prop="metricCode" label="编码" width="110" />
        <el-table-column prop="metricName" label="名称" width="95" />
        <el-table-column prop="unit" label="单位" width="65" />
        <el-table-column label="物理有效区间">
          <template #default="{ row }">{{ row.minValid }} ~ {{ row.maxValid }}</template>
        </el-table-column>
        <el-table-column label="正常范围">
          <template #default="{ row }">{{ row.normalLow }} ~ {{ row.normalHigh }}</template>
        </el-table-column>
      </el-table>

      <h4>设备状态变更历史 (device_status_history)</h4>
      <el-timeline v-if="statusHistory.length > 0">
        <el-timeline-item
          v-for="h in statusHistory"
          :key="h.id"
          :timestamp="(h.occurredAt || '').replace('T', ' ').slice(0, 19)"
          placement="top"
        >
          <strong>{{ h.fromStatus }} → {{ h.toStatus }}</strong>
          <div style="font-size: 12px; color: #64748b; margin-top: 2px">{{ h.reason }}</div>
        </el-timeline-item>
      </el-timeline>
      <el-empty v-else description="暂无状态变更记录" :image-size="60" />
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { deviceApi } from '../api/iiot'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const loading = ref(false)
const lines = ref<any[]>([])
const records = ref<any[]>([])
const total = ref(0)
const query = reactive({ page: 1, size: 10, keyword: '', lineId: undefined as number | undefined, status: '' })

const createVisible = ref(false)
const form = reactive({
  deviceCode: '',
  deviceName: '',
  model: '',
  deviceType: 'CNC',
  lineId: 1,
  location: '',
  maintenanceCycleDays: 30,
  heartbeatTimeoutSec: 30
})

const detailVisible = ref(false)
const activeDevice = ref<any>(null)
const deviceMetrics = ref<any[]>([])
const statusHistory = ref<any[]>([])

async function loadData() {
  loading.value = true
  try {
    const res = await deviceApi.page(query)
    records.value = res.data.records
    total.value = res.data.total
  } finally {
    loading.value = false
  }
}

function openCreate() {
  Object.assign(form, {
    deviceCode: '',
    deviceName: '',
    model: '',
    deviceType: 'CNC',
    lineId: lines.value[0]?.id || 1,
    location: '',
    maintenanceCycleDays: 30,
    heartbeatTimeoutSec: 30
  })
  createVisible.value = true
}

async function submitCreate() {
  await deviceApi.register(form)
  ElMessage.success('设备注册成功，已自动初始化温度/振动/电流默认指标')
  createVisible.value = false
  loadData()
}

async function toggleEnable(row: any) {
  await deviceApi.update(row.id, { enabled: row.enabled === 1 ? 0 : 1 })
  ElMessage.success('设备启停状态已更新')
  loadData()
}

async function openDetail(row: any) {
  activeDevice.value = row
  detailVisible.value = true
  const [mRes, hRes] = await Promise.all([deviceApi.metrics(row.id), deviceApi.statusHistory(row.id)])
  deviceMetrics.value = mRes.data
  statusHistory.value = hRes.data
}

onMounted(async () => {
  const lRes = await deviceApi.lines()
  lines.value = lRes.data
  loadData()
})
</script>
