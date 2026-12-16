<template>
  <div>
    <div class="page-header">
      <div>
        <h2 class="page-title">操作审计日志</h2>
        <p class="page-subtitle">追踪关键认证、设备配置、告警规则、维修工单与预测复核操作</p>
      </div>
    </div>

    <div class="panel-card">
      <div style="display: flex; gap: 10px; margin-bottom: 12px; flex-wrap: wrap">
        <el-select v-model="query.module" placeholder="业务模块" clearable style="width: 160px">
          <el-option label="AUTH" value="AUTH" />
          <el-option label="DEVICE" value="DEVICE" />
          <el-option label="ALERT_RULE" value="ALERT_RULE" />
          <el-option label="ALERT" value="ALERT" />
          <el-option label="MAINTENANCE" value="MAINTENANCE" />
          <el-option label="PREDICTION" value="PREDICTION" />
        </el-select>
        <el-input v-model="query.username" placeholder="操作账号" clearable style="width: 160px" />
        <el-button type="primary" plain @click="loadData">查询</el-button>
      </div>

      <el-table :data="records" stripe v-loading="loading" size="small">
        <el-table-column prop="createdAt" label="操作时间" width="175" />
        <el-table-column prop="username" label="账号" width="110" />
        <el-table-column prop="module" label="模块" width="120" />
        <el-table-column prop="action" label="行为" width="150" />
        <el-table-column prop="resultStatus" label="结果" width="90">
          <template #default="{ row }">
            <el-tag :type="row.resultStatus === 'FAIL' ? 'danger' : 'success'" size="small">
              {{ row.resultStatus || 'SUCCESS' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="clientIp" label="客户端 IP" width="125" show-overflow-tooltip />
        <el-table-column prop="httpMethod" label="方法" width="75" />
        <el-table-column prop="requestUri" label="接口路径" width="220" show-overflow-tooltip />
        <el-table-column prop="detail" label="操作详情" min-width="220" show-overflow-tooltip />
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
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { authApi } from '../api/iiot'

const loading = ref(false)
const records = ref<any[]>([])
const total = ref(0)
const query = reactive({ page: 1, size: 15, module: '', username: '' })

async function loadData() {
  loading.value = true
  try {
    const res = await authApi.auditLogs(query)
    records.value = res.data.records
    total.value = res.data.total
  } finally {
    loading.value = false
  }
}

onMounted(loadData)
</script>
