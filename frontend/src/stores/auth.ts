import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { authApi } from '../api/iiot'

export interface UserInfo {
  userId: number
  username: string
  realName: string
  roles: string[]
}

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string>(localStorage.getItem('iiot_token') || '')
  const user = ref<UserInfo | null>(
    (() => {
      try {
        const raw = localStorage.getItem('iiot_user')
        return raw ? JSON.parse(raw) : null
      } catch {
        return null
      }
    })()
  )

  const isAuthenticated = computed(() => Boolean(token.value))
  const roles = computed(() => user.value?.roles || [])

  function hasAnyRole(...targetRoles: string[]) {
    return targetRoles.some((r) => roles.value.includes(r))
  }

  async function login(username: string, password: string) {
    const res = await authApi.login(username, password)
    token.value = res.data.token
    user.value = res.data.user
    localStorage.setItem('iiot_token', token.value)
    localStorage.setItem('iiot_user', JSON.stringify(user.value))
  }

  function logout() {
    token.value = ''
    user.value = null
    localStorage.removeItem('iiot_token')
    localStorage.removeItem('iiot_user')
  }

  return { token, user, roles, isAuthenticated, hasAnyRole, login, logout }
})
