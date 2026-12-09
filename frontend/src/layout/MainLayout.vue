<template>
  <div class="shell">
    <aside class="sidebar">
      <div class="brand">
        <div class="brand-badge">≋</div>
        <div>
          <div class="brand-title">机衡 · IIoT</div>
          <div class="brand-sub">工业监控与预测维护 v2.0</div>
        </div>
      </div>

      <nav class="nav-list">
        <router-link v-for="item in visibleNav" :key="item.path" :to="item.path" class="nav-item" active-class="active">
          <el-icon><component :is="item.icon" /></el-icon>
          <span>{{ item.label }}</span>
        </router-link>
      </nav>

      <div class="sidebar-footer">
        <div class="user-card">
          <div class="user-name">{{ auth.user?.realName || auth.user?.username }}</div>
          <div class="user-role">
            <el-tag size="small" effect="dark" type="info">{{ roleLabel }}</el-tag>
          </div>
        </div>
        <el-button size="small" plain type="danger" style="width: 100%; margin-top: 10px" @click="handleLogout">
          退出登录
        </el-button>
      </div>
    </aside>

    <main class="main-area">
      <div class="content-scroll">
        <router-view />
      </div>
    </main>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const router = useRouter()

const navItems = [
  { path: '/workshop', label: '机衡 · 产线蓝图', icon: 'Grid', roles: ['ADMIN', 'ENGINEER', 'TECHNICIAN', 'SUPERVISOR'] },
  { path: '/dashboard', label: '实时趋势大屏', icon: 'Monitor', roles: ['ADMIN', 'ENGINEER', 'TECHNICIAN', 'SUPERVISOR'] },
  { path: '/devices', label: '设备资产管理', icon: 'Cpu', roles: ['ADMIN', 'ENGINEER', 'TECHNICIAN', 'SUPERVISOR'] },
  { path: '/alerts', label: '告警中心与规则', icon: 'Bell', roles: ['ADMIN', 'ENGINEER', 'TECHNICIAN', 'SUPERVISOR'] },
  { path: '/maintenance', label: '维修工单闭环', icon: 'Tools', roles: ['ADMIN', 'ENGINEER', 'TECHNICIAN', 'SUPERVISOR'] },
  { path: '/prediction', label: '预测与对照评测', icon: 'DataAnalysis', roles: ['ADMIN', 'ENGINEER', 'SUPERVISOR'] },
  { path: '/simulator', label: '模拟回放与压测', icon: 'Odometer', roles: ['ADMIN', 'ENGINEER'] },
  { path: '/audit', label: '操作审计日志', icon: 'Document', roles: ['ADMIN', 'SUPERVISOR'] }
]

const visibleNav = computed(() =>
  navItems.filter((item) => auth.hasAnyRole(...item.roles))
)

const roleMap: Record<string, string> = {
  ADMIN: '平台管理员',
  ENGINEER: '设备工程师',
  TECHNICIAN: '维修人员',
  SUPERVISOR: '生产主管'
}

const roleLabel = computed(() => (auth.roles.map((r) => roleMap[r] || r).join(' / ') || '访客'))

function handleLogout() {
  auth.logout()
  router.push('/login')
}
</script>

<style scoped>
.shell {
  display: flex;
  height: 100vh;
  overflow: hidden;
}

.sidebar {
  width: 236px;
  background: var(--sidebar-bg);
  color: #e2e8f0;
  display: flex;
  flex-direction: column;
  flex-shrink: 0;
  padding: 18px 14px;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 6px 8px 18px;
  border-bottom: 1px solid rgba(148, 163, 184, 0.16);
  margin-bottom: 14px;
}

.brand-badge {
  width: 38px;
  height: 38px;
  border-radius: 10px;
  background: linear-gradient(135deg, #0ea5e9, #2563eb);
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 800;
  font-size: 14px;
  color: #fff;
}

.brand-title {
  font-size: 15px;
  font-weight: 700;
  color: #f8fafc;
}

.brand-sub {
  font-size: 11px;
  color: #94a3b8;
  margin-top: 2px;
}

.nav-list {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.nav-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 8px;
  color: #cbd5e1;
  text-decoration: none;
  font-size: 14px;
  font-weight: 500;
  transition: all 0.15s ease;
}

.nav-item:hover {
  background: rgba(148, 163, 184, 0.12);
  color: #ffffff;
}

.nav-item.active {
  background: linear-gradient(90deg, #0284c7, #0369a1);
  color: #ffffff;
}

.sidebar-footer {
  border-top: 1px solid rgba(148, 163, 184, 0.16);
  padding-top: 14px;
}

.user-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.user-name {
  font-size: 13px;
  font-weight: 600;
  color: #f8fafc;
}

.main-area {
  flex: 1;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}

.content-scroll {
  flex: 1;
  overflow-y: auto;
  padding: 20px 24px;
}
</style>
