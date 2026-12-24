import { beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { useAuthStore } from './auth'
import * as authApi from '@/api/auth'
import { clearAuth, getToken, setToken } from '@/utils/auth'

vi.mock('@/api/auth', () => ({
  login: vi.fn(),
  register: vi.fn(),
  getMe: vi.fn()
}))

const mockedLogin = vi.mocked(authApi.login)
const mockedRegister = vi.mocked(authApi.register)
const mockedGetMe = vi.mocked(authApi.getMe)

describe('auth store', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    clearAuth()
    vi.clearAllMocks()
  })

  it('login 成功：写入 Token 与最小用户信息，并持久化到 localStorage', async () => {
    mockedLogin.mockResolvedValue({ token: 'tok-1', username: 'su', userId: 10 })
    const store = useAuthStore()

    const res = await store.login('su', 'secret123')

    expect(res.token).toBe('tok-1')
    expect(store.isLoggedIn).toBe(true)
    expect(store.user?.id).toBe(10)
    expect(store.user?.username).toBe('su')
    expect(getToken()).toBe('tok-1')
  })

  it('register 透传后端注册结果', async () => {
    mockedRegister.mockResolvedValue({ id: 11, username: 'newbie', email: null, phone: null, role: null, status: 1, avatar: null, lastLoginAt: null })
    const store = useAuthStore()

    const res = await store.register({ username: 'newbie', password: 'secret123' })

    expect(res.id).toBe(11)
    expect(mockedRegister).toHaveBeenCalledWith({ username: 'newbie', password: 'secret123' })
  })

  it('restore 成功：拉取并缓存最新用户信息', async () => {
    mockedGetMe.mockResolvedValue({ id: 12, username: 'su', email: 'a@b.c', phone: null, role: 'USER', status: 1, avatar: null, lastLoginAt: null })
    // restore 只在本地存在 Token 时才向后端校验，需在创建 store 前预置（token ref 初始化自 localStorage）
    setToken('restore-token')
    const store = useAuthStore()

    await store.restore()

    expect(store.user?.username).toBe('su')
    expect(store.user?.role).toBe('USER')
  })

  it('restore 失败：清空登录态（Token 与用户信息都置空）', async () => {
    mockedGetMe.mockRejectedValue(new Error('401 未登录'))
    const store = useAuthStore()
    // 先伪造一个本地 Token，验证失败后被清掉
    ;(store as { token: string | null }).token = 'stale'

    await store.restore()

    expect(store.token).toBeNull()
    expect(store.user).toBeNull()
    expect(getToken()).toBeNull()
  })

  it('logout：清除本地凭证并退出登录态', async () => {
    mockedLogin.mockResolvedValue({ token: 'tok-2', username: 'su', userId: 13 })
    const store = useAuthStore()
    await store.login('su', 'secret123')

    store.logout()

    expect(store.isLoggedIn).toBe(false)
    expect(store.token).toBeNull()
    expect(store.user).toBeNull()
    expect(getToken()).toBeNull()
  })
})
