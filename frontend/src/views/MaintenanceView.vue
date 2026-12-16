<template>
  <div>
    <div class="page-header">
      <div>
        <h2 class="page-title">维修工单闭环管理</h2>
        <p class="page-subtitle">严格状态机：PENDING → ASSIGNED → IN_PROGRESS → COMPLETED → CLOSED，自动计算 MTTR</p>
      </div>
      <el-button v-if="auth.hasAnyRole('ADMIN', 'ENGINEER')" type="primary" @click="createVisible = true">
        创建维修工单
      </el-button>
    </div>

    <div class="panel-card">
      <div style="display: flex; gap: 10px; margin-bottom: 14px; flex-wrap: wrap">
        <el-select v-model="query.status" placeholder="工单状态" clearable style="width: 150px">
          <el-option label="PENDING" value="PENDING" />
          <el-option label="ASSIGNED" value="ASSIGNED" />
          <el-option label="IN_PROGRESS" value="IN_PROGRESS" />
          <el-option label="COMPLETED" value="COMPLETED" />
          <el-option label="CLOSED" value="CLOSED" />
          <el-option label="CANCELLED" value="CANCELLED" />
        </el-select>
        <el-select v-model="query.priority" placeholder="优先级" clearable style="width: 130px">
          <el-option label="URGENT" value="URGENT" />
          <el-option label="HIGH" value="HIGH" />
          <el-option label="MEDIUM" value="MEDIUM" />
          <el-option label="LOW" value="LOW" />
        </el-select>
        <el-button type="primary" plain @click="loadData">查询</el-button>
      </div>

      <el-table :data="records" stripe v-loading="loading">
        <el-table-column prop="orderNo" label="工单编号" width="180" />
        <el-table-column prop="title" label="工单标题" min-width="200" show-overflow-tooltip />
        <el-table-column prop="deviceId" label="设备ID" width="75" />
        <el-table-column label="优先级" width="95">
          <template #default="{ row }">
            <el-tag :type="priorityType(row.priority)" size="small">{{ row.priority }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" effect="light" size="small">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="repairMinutes" label="修复耗时(分)" width="110" />
        <el-table-column prop="spareParts" label="备件记录" width="150" show-overflow-tooltip />
        <el-table-column label="操作" width="280" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.status === 'PENDING' && auth.hasAnyRole('ADMIN', 'ENGINEER')" link type="primary" @click="openAssign(row)">
              派单
            </el-button>
            <el-button v-if="row.status === 'ASSIGNED' && auth.hasAnyRole('ADMIN', 'ENGINEER', 'TECHNICIAN')" link type="warning" @click="startRepair(row)">
              开始维修
            </el-button>
            <el-button v-if="row.status === 'IN_PROGRESS' && auth.hasAnyRole('ADMIN', 'ENGINEER', 'TECHNICIAN')" link type="success" @click="openComplete(row)">
              填写完工
            </el-button>
            <el-button v-if="row.status === 'COMPLETED' && auth.hasAnyRole('ADMIN', 'ENGINEER')" link type="primary" @click="closeOrder(row)">
              验收关闭
            </el-button>
            <el-button v-if="row.status === 'COMPLETED' && auth.hasAnyRole('ADMIN', 'ENGINEER')" link type="warning" @click="reworkOrder(row)">
              退回返工
            </el-button>
            <el-button
              v-if="(row.status === 'PENDING' || row.status === 'ASSIGNED') && auth.hasAnyRole('ADMIN', 'ENGINEER')"
              link
              type="danger"
              @click="cancelOrder(row)"
            >
              取消
            </el-button>
            <el-button link type="info" @click="openHistory(row)">流转史</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div style="display: flex; justify-content: flex-end; margin-top: 12px">
        <el-pagination
          v-model:current-page="query.page"
          v-model:page-size="query.size"
          :total="total"
          layout="total, prev, pager, next"
          @current-change="loadData"
        />
      </div>
    </div>

    <!-- Create Order -->
    <el-dialog v-model="createVisible" title="创建维修工单" width="480px">
      <el-form :model="createForm" label-width="95px">
        <el-form-item label="目标设备">
          <el-select v-model="createForm.deviceId" style="width: 100%">
            <el-option v-for="d in devices" :key="d.id" :label="`${d.deviceCode} · ${d.deviceName}`" :value="d.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="工单标题"><el-input v-model="createForm.title" placeholder="如 主轴轴承预防性点检" /></el-form-item>
        <el-form-item label="优先级">
          <el-select v-model="createForm.priority" style="width: 100%">
            <el-option label="URGENT" value="URGENT" />
            <el-option label="HIGH" value="HIGH" />
            <el-option label="MEDIUM" value="MEDIUM" />
            <el-option label="LOW" value="LOW" />
          </el-select>
        </el-form-item>
        <el-form-item label="维修人员">
          <el-select v-model="createForm.assigneeId" clearable placeholder="留空则为待派单" style="width: 100%">
            <el-option v-for="u in technicians" :key="u.id" :label="u.realName" :value="u.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="说明备注"><el-input v-model="createForm.remark" type="textarea" rows="3" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>

    <!-- Assign Dialog -->
    <el-dialog v-model="assignVisible" title="分派维修人员" width="420px">
      <el-form label-width="95px">
        <el-form-item label="选择维修员">
          <el-select v-model="assignTechId" style="width: 100%">
            <el-option v-for="u in technicians" :key="u.id" :label="u.realName" :value="u.id" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="assignVisible = false">取消</el-button>
        <el-button type="primary" @click="submitAssign">确认派单</el-button>
      </template>
    </el-dialog>

    <!-- Complete Repair Dialog -->
    <el-dialog v-model="completeVisible" title="填写维修完工报告" width="520px">
      <el-form :model="completeForm" label-width="95px">
        <el-form-item label="故障根因"><el-input v-model="completeForm.faultReason" type="textarea" rows="2" /></el-form-item>
        <el-form-item label="处理步骤"><el-input v-model="completeForm.resolutionSteps" type="textarea" rows="3" /></el-form-item>
        <el-form-item label="消耗备件"><el-input v-model="completeForm.spareParts" placeholder="如 SKF-6208轴承×1, 耐高温润滑脂200g" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="completeVisible = false">取消</el-button>
        <el-button type="success" @click="submitComplete">提交完工</el-button>
      </template>
    </el-dialog>

    <!-- History Drawer -->
    <el-drawer v-model="historyVisible" :title="`工单流转记录 · ${activeOrder?.orderNo || ''}`" size="460px">
      <div v-if="activeOrder" style="margin-bottom: 16px; font-size: 13px; color: #475569; line-height: 1.7">
        <div><strong>标题：</strong>{{ activeOrder.title }}</div>
        <div v-if="activeOrder.faultReason"><strong>故障根因：</strong>{{ activeOrder.faultReason }}</div>
        <div v-if="activeOrder.resolutionSteps"><strong>处理步骤：</strong>{{ activeOrder.resolutionSteps }}</div>
        <div v-if="activeOrder.spareParts"><strong>消耗备件：</strong>{{ activeOrder.spareParts }}</div>
      </div>
      <el-timeline>
        <el-timeline-item
          v-for="h in histories"
          :key="h.id"
          :timestamp="(h.createdAt || '').replace('T', ' ').slice(0, 19)"
          placement="top"
        >
          <strong>{{ h.fromStatus }} → {{ h.toStatus }}</strong>
          <div style="font-size: 12px; color: #64748b; margin-top: 2px">{{ h.remark }}</div>
        </el-timeline-item>
      </el-timeline>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { authApi, deviceApi, maintenanceApi } from '../api/iiot'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const loading = ref(false)
const records = ref<any[]>([])
const total = ref(0)
const devices = ref<any[]>([])
const technicians = ref<any[]>([])
const query = reactive({ page: 1, size: 10, status: '', priority: '' })

const createVisible = ref(false)
const createForm = reactive({ deviceId: 1, title: '', priority: 'HIGH', assigneeId: undefined as number | undefined, remark: '' })

const assignVisible = ref(false)
const assignTarget = ref<any>(null)
const assignTechId = ref<number | undefined>(undefined)

const completeVisible = ref(false)
const completeTarget = ref<any>(null)
const completeForm = reactive({ faultReason: '', resolutionSteps: '', spareParts: '' })

const historyVisible = ref(false)
const activeOrder = ref<any>(null)
const histories = ref<any[]>([])

function priorityType(p: string) {
  if (p === 'URGENT') return 'danger'
  if (p === 'HIGH') return 'warning'
  return 'info'
}

function statusType(s: string) {
  if (s === 'CLOSED' || s === 'COMPLETED') return 'success'
  if (s === 'IN_PROGRESS') return 'warning'
  if (s === 'ASSIGNED') return 'primary'
  return 'info'
}

async function loadData() {
  loading.value = true
  try {
    const res = await maintenanceApi.page(query)
    records.value = res.data.records
    total.value = res.data.total
  } finally {
    loading.value = false
  }
}

async function submitCreate() {
  await maintenanceApi.create(createForm)
  ElMessage.success('维修工单已创建')
  createVisible.value = false
  loadData()
}

function openAssign(row: any) {
  assignTarget.value = row
  assignTechId.value = technicians.value[0]?.id || 3
  assignVisible.value = true
}

async function submitAssign() {
  await maintenanceApi.updateStatus(assignTarget.value.id, {
    targetStatus: 'ASSIGNED',
    assigneeId: assignTechId.value,
    remark: '指派维修人员处理'
  })
  ElMessage.success('派单成功')
  assignVisible.value = false
  loadData()
}

async function startRepair(row: any) {
  await maintenanceApi.updateStatus(row.id, { targetStatus: 'IN_PROGRESS', remark: '维修人员已到达现场开始作业' })
  ElMessage.success('工单已进入维修中，设备切换为 MAINTENANCE 状态')
  loadData()
}

function openComplete(row: any) {
  completeTarget.value = row
  completeForm.faultReason = '主轴散热回路堵塞引起温升与轴承微振动'
  completeForm.resolutionSteps = '清理冷却滤网、紧固轴承座并完成 20 分钟空载试机验证'
  completeForm.spareParts = '冷却滤芯×1, 紧固螺栓×4'
  completeVisible.value = true
}

async function submitComplete() {
  await maintenanceApi.updateStatus(completeTarget.value.id, {
    targetStatus: 'COMPLETED',
    ...completeForm,
    remark: '现场维修完工并恢复设备上线'
  })
  ElMessage.success('维修已完工，已自动记录 MTTR 耗时')
  completeVisible.value = false
  loadData()
}

async function closeOrder(row: any) {
  await maintenanceApi.updateStatus(row.id, { targetStatus: 'CLOSED', remark: '工程师验收合格，关闭工单与关联告警' })
  ElMessage.success('工单已验收关闭')
  loadData()
}

async function reworkOrder(row: any) {
  try {
    await ElMessageBox.confirm('确认验收不合格并退回维修人员返工？', '退回返工', { type: 'warning' })
  } catch {
    return
  }
  await maintenanceApi.updateStatus(row.id, { targetStatus: 'IN_PROGRESS', remark: '验收不合格，退回返工' })
  ElMessage.success('工单已退回返工，设备恢复 MAINTENANCE 状态')
  loadData()
}

async function cancelOrder(row: any) {
  try {
    await ElMessageBox.confirm('取消后工单不可恢复；若关联告警，告警将解除绑定并可重新派单。', '取消工单', { type: 'warning' })
  } catch {
    return
  }
  await maintenanceApi.updateStatus(row.id, { targetStatus: 'CANCELLED', remark: '工单已取消，解除关联告警绑定' })
  ElMessage.success('工单已取消')
  loadData()
}

async function openHistory(row: any) {
  activeOrder.value = row
  historyVisible.value = true
  const res = await maintenanceApi.history(row.id)
  histories.value = res.data
}

onMounted(async () => {
  await loadData()
  const dRes = await deviceApi.page({ page: 1, size: 50 })
  devices.value = dRes.data.records
  if (auth.hasAnyRole('ADMIN', 'ENGINEER', 'SUPERVISOR')) {
    const uRes = await authApi.listUsers('TECHNICIAN')
    technicians.value = uRes.data
  }
})
</script>
