import { createRouter, createWebHistory } from 'vue-router'
import MainLayout from '../layout/MainLayout.vue'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/login',
      name: 'Login',
      component: () => import('../views/LoginView.vue')
    },
    {
      path: '/',
      component: MainLayout,
      redirect: '/workshop',
      children: [
        { path: 'workshop', name: 'Workshop', component: () => import('../views/JihengWorkshopView.vue') },
        { path: 'dashboard', name: 'Dashboard', component: () => import('../views/DashboardView.vue') },
        { path: 'devices', name: 'Devices', component: () => import('../views/DevicesView.vue') },
        { path: 'alerts', name: 'Alerts', component: () => import('../views/AlertsView.vue') },
        { path: 'maintenance', name: 'Maintenance', component: () => import('../views/MaintenanceView.vue') },
        { path: 'prediction', name: 'Prediction', component: () => import('../views/PredictionReportView.vue') },
        { path: 'simulator', name: 'Simulator', component: () => import('../views/SimulatorView.vue') },
        { path: 'audit', name: 'Audit', component: () => import('../views/AuditLogsView.vue') }
      ]
    }
  ]
})

router.beforeEach((to) => {
  const token = localStorage.getItem('iiot_token')
  if (to.path !== '/login' && !token) {
    return '/login'
  }
  if (to.path === '/login' && token) {
    return '/dashboard'
  }
  return true
})

export default router
