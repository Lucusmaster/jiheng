import http from './http'

export interface ApiResult<T> {
  code: number
  message: string
  data: T
  timestamp: number
}

export interface PageResult<T> {
  records: T[]
  total: number
  page: number
  size: number
}

export const authApi = {
  loginConfig: () =>
    http.get<any, ApiResult<{ allowDemoInit: boolean; defaultDemoPasswordActive: boolean }>>('/auth/login-config'),
  login: (username: string, password: string) =>
    http.post<any, ApiResult<{ token: string; user: any }>>('/auth/login', { username, password }),
  me: () => http.get<any, ApiResult<any>>('/auth/me'),
  listUsers: (roleCode?: string) => http.get<any, ApiResult<any[]>>('/users', { params: { roleCode } }),
  auditLogs: (params: Record<string, any>) => http.get<any, ApiResult<PageResult<any>>>('/audit-logs', { params })
}

export const deviceApi = {
  lines: () => http.get<any, ApiResult<any[]>>('/production-lines'),
  page: (params: Record<string, any>) => http.get<any, ApiResult<PageResult<any>>>('/devices', { params }),
  detail: (id: number) => http.get<any, ApiResult<any>>(`/devices/${id}`),
  register: (data: any) => http.post<any, ApiResult<any>>('/devices', data),
  update: (id: number, data: any) => http.put<any, ApiResult<any>>(`/devices/${id}`, data),
  metrics: (id: number) => http.get<any, ApiResult<any[]>>(`/devices/${id}/metrics`),
  latestMetrics: (id: number) => http.get<any, ApiResult<any[]>>(`/devices/${id}/latest-metrics`),
  telemetry: (id: number, params: Record<string, any>) =>
    http.get<any, ApiResult<any[]>>(`/devices/${id}/telemetry`, { params }),
  statusHistory: (id: number) => http.get<any, ApiResult<any[]>>(`/devices/${id}/status-history`),
  stats: () => http.get<any, ApiResult<any>>('/telemetry/stats')
}

export const alertApi = {
  pageRules: (params: Record<string, any>) => http.get<any, ApiResult<PageResult<any>>>('/alert-rules', { params }),
  createRule: (data: any) => http.post<any, ApiResult<any>>('/alert-rules', data),
  toggleRule: (id: number, enabled: number) =>
    http.patch<any, ApiResult<any>>(`/alert-rules/${id}/toggle`, null, { params: { enabled } }),
  deleteRule: (id: number) => http.delete<any, ApiResult<void>>(`/alert-rules/${id}`),

  pageAlerts: (params: Record<string, any>) => http.get<any, ApiResult<PageResult<any>>>('/alerts', { params }),
  acknowledge: (id: number, remark?: string) =>
    http.post<any, ApiResult<any>>(`/alerts/${id}/acknowledge`, { remark }),
  close: (id: number, remark?: string) =>
    http.post<any, ApiResult<any>>(`/alerts/${id}/close`, { remark }),
  convertToOrder: (id: number, data: { assigneeId?: number; remark?: string }) =>
    http.post<any, ApiResult<any>>(`/alerts/${id}/convert-order`, data)
}

export const maintenanceApi = {
  page: (params: Record<string, any>) => http.get<any, ApiResult<PageResult<any>>>('/maintenance-orders', { params }),
  create: (data: any) => http.post<any, ApiResult<any>>('/maintenance-orders', data),
  updateStatus: (id: number, data: any) =>
    http.patch<any, ApiResult<any>>(`/maintenance-orders/${id}/status`, data),
  history: (id: number) => http.get<any, ApiResult<any[]>>(`/maintenance-orders/${id}/history`)
}

export const predictionApi = {
  list: (deviceId?: number) => http.get<any, ApiResult<any[]>>('/predictions', { params: { deviceId } }),
  evaluate: (deviceId: number, windowMinutes = 15) =>
    http.post<any, ApiResult<any>>(`/predictions/${deviceId}/evaluate`, null, { params: { windowMinutes } }),
  evaluateAll: (windowMinutes = 15) =>
    http.post<any, ApiResult<any[]>>('/predictions/evaluate-all', null, { params: { windowMinutes } }),
  review: (id: number, reviewStatus: string) =>
    http.post<any, ApiResult<any>>(`/predictions/${id}/review`, { reviewStatus }),
  benchmarkEval: (seed = 20260401, fixedTempThreshold = 75.0, riskScoreThreshold = 58.0) =>
    http.post<any, ApiResult<any>>('/predictions/benchmark-eval', null, {
      params: { seed, fixedTempThreshold, riskScoreThreshold }
    })
}

export const reportApi = {
  deviceHealth: (windowDays = 7) =>
    http.get<any, ApiResult<any>>('/reports/device-health', { params: { windowDays } })
}

export const simulatorApi = {
  status: () => http.get<any, ApiResult<{ streamRunning: boolean }>>('/simulator/status'),
  toggleStream: (running: boolean) =>
    http.post<any, ApiResult<{ streamRunning: boolean }>>('/simulator/stream', null, { params: { running } }),
  runScenario: (scenario: string, deviceId: number) =>
    http.post<any, ApiResult<any>>('/simulator/scenario', { scenario, deviceId }),
  benchmark: (messageCount: number, concurrency: number) =>
    http.post<any, ApiResult<any>>('/simulator/benchmark', { messageCount, concurrency })
}
