<template>
  <div class="login-page">
    <div class="login-card">
      <div class="login-header">
        <div class="logo">≋</div>
        <h1>机衡 · 工业物联网监控与预测维护平台</h1>
        <p>装配一厂 · 输送车间 M-01 ~ M-08 实时遥测与预测性维护</p>
      </div>

      <el-form :model="form" label-position="top" @submit.prevent="handleSubmit">
        <el-form-item label="登录账号">
          <el-input v-model="form.username" placeholder="请输入账号" size="large" />
        </el-form-item>
        <el-form-item label="登录密码">
          <el-input v-model="form.password" type="password" show-password placeholder="请输入密码" size="large" />
        </el-form-item>
        <el-button type="primary" size="large" :loading="loading" style="width: 100%; margin-top: 6px" native-type="submit">
          登录进入监控平台
        </el-button>
      </el-form>

      <div class="demo-roles">
        <div class="demo-title">
          {{
            defaultDemoPasswordActive
              ? '一键填入演示角色账号（体验 4 角色 RBAC 权限控制）'
              : '快速切换角色账号（当前环境已自定义 .env 口令，请手动输入密码）'
          }}
        </div>
        <div v-if="!defaultDemoPasswordActive" class="custom-pwd-tip">
          检测到当前环境修改了 <code>DEMO_INIT_PASSWORD</code>，点击角色卡片仅填入用户名，请输入 <code>.env</code> 中配置的登录口令。
        </div>
        <div class="role-grid">
          <button v-for="acc in demoAccounts" :key="acc.username" type="button" class="role-btn" @click="fillAccount(acc.username)">
            <strong>{{ acc.label }}</strong>
            <span>{{ acc.username }} · {{ acc.desc }}</span>
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { authApi } from '../api/iiot'
import { useAuthStore } from '../stores/auth'

const DEFAULT_DEMO_PWD = 'IiotDemo@2026'

const router = useRouter()
const auth = useAuthStore()
const loading = ref(false)
const defaultDemoPasswordActive = ref(true)

const form = reactive({
  username: 'admin',
  password: DEFAULT_DEMO_PWD
})

const demoAccounts = [
  { username: 'admin', label: '平台管理员', desc: '全量管理/注册设备' },
  { username: 'engineer', label: '设备工程师', desc: '告警规则/预测/压测' },
  { username: 'technician', label: '维修人员', desc: '接单/填报维修完工' },
  { username: 'supervisor', label: '生产主管', desc: '健康报表/只读统计' }
]

onMounted(async () => {
  try {
    const res = await authApi.loginConfig()
    defaultDemoPasswordActive.value = Boolean(res.data?.defaultDemoPasswordActive)
    if (!defaultDemoPasswordActive.value && form.password === DEFAULT_DEMO_PWD) {
      form.password = ''
    }
  } catch {
    // 兼容后端未就绪或降级场景，保持本地默认演示模式体验
  }
})

function fillAccount(username: string) {
  form.username = username
  if (defaultDemoPasswordActive.value) {
    form.password = DEFAULT_DEMO_PWD
  } else if (form.password === DEFAULT_DEMO_PWD) {
    form.password = ''
  }
}

async function handleSubmit() {
  if (!form.username || !form.password) {
    ElMessage.warning('请填写账号和密码')
    return
  }
  loading.value = true
  try {
    await auth.login(form.username, form.password)
    ElMessage.success('登录成功')
    router.push('/workshop')
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: radial-gradient(circle at 20% 20%, #1e3a8a, #0f172a 65%);
  padding: 20px;
}

.login-card {
  width: 460px;
  max-width: 100%;
  background: #ffffff;
  border-radius: 16px;
  padding: 32px;
  box-shadow: 0 24px 60px rgba(0, 0, 0, 0.35);
}

.login-header {
  text-align: center;
  margin-bottom: 24px;
}

.logo {
  width: 52px;
  height: 52px;
  margin: 0 auto 12px;
  border-radius: 14px;
  background: linear-gradient(135deg, #0ea5e9, #2563eb);
  color: #fff;
  font-weight: 800;
  font-size: 18px;
  display: flex;
  align-items: center;
  justify-content: center;
}

.login-header h1 {
  font-size: 19px;
  margin: 0;
  color: #0f172a;
}

.login-header p {
  font-size: 12px;
  color: #64748b;
  margin: 6px 0 0;
}

.demo-roles {
  margin-top: 22px;
  padding-top: 16px;
  border-top: 1px solid #e2e8f0;
}

.demo-title {
  font-size: 12px;
  color: #64748b;
  margin-bottom: 10px;
}

.custom-pwd-tip {
  font-size: 12px;
  line-height: 1.5;
  color: #92400e;
  background: #fffbeb;
  border: 1px solid #fde68a;
  border-radius: 8px;
  padding: 8px 10px;
  margin-bottom: 10px;
}

.role-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 8px;
}

.role-btn {
  text-align: left;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #f8fafc;
  padding: 8px 10px;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 2px;
  transition: border-color 0.15s, background 0.15s;
}

.role-btn:hover {
  border-color: #0284c7;
  background: #f0f9ff;
}

.role-btn strong {
  font-size: 13px;
  color: #0f172a;
}

.role-btn span {
  font-size: 11px;
  color: #64748b;
}
</style>
