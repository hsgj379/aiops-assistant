import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { getMe, login as apiLogin, register as apiRegister } from '@/api/auth'
import {
  clearAuth,
  getStoredUser,
  getToken,
  setStoredUser,
  setToken
} from '@/utils/auth'
import type { UserInfo } from '@/types/api'

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string | null>(getToken())
  const user = ref<UserInfo | null>(parseStoredUser())
  const restoring = ref(false)

  const isLoggedIn = computed(() => !!token.value)

  function parseStoredUser(): UserInfo | null {
    const raw = getStoredUser()
    if (!raw) return null
    try {
      return JSON.parse(raw) as UserInfo
    } catch {
      return null
    }
  }

  function setAuth(t: string, u: UserInfo | null): void {
    token.value = t
    user.value = u
    setToken(t)
    if (u) setStoredUser(JSON.stringify(u))
  }

  async function login(username: string, password: string) {
    const res = await apiLogin(username, password)
    setAuth(res.token, { id: res.userId, username: res.username })
    return res
  }

  async function register(payload: { username: string; password: string; email?: string }) {
    return apiRegister(payload)
  }

  // 刷新页面后用已有 Token 向后端校验并拉取最新用户信息；失败则清空登录态
  async function restore(): Promise<void> {
    if (!token.value || restoring.value) return
    restoring.value = true
    try {
      const me = await getMe()
      user.value = me
      setStoredUser(JSON.stringify(me))
    } catch {
      clearAuth()
      token.value = null
      user.value = null
    } finally {
      restoring.value = false
    }
  }

  function logout(): void {
    clearAuth()
    token.value = null
    user.value = null
  }

  return { token, user, restoring, isLoggedIn, login, register, restore, logout }
})
