import { beforeEach, describe, expect, it, vi } from 'vitest'
import service, { ApiError } from './request'
import { clearAuth, getToken, setToken } from '@/utils/auth'

type AdapterResponse = {
  data: unknown
  status: number
  statusText: string
  headers: Record<string, string>
  config: unknown
}

/** 用假 adapter 替换真实 HTTP 层，保留请求/响应拦截器链路 */
function useAdapter(handler: (config: unknown) => AdapterResponse) {
  ;(service.defaults as { adapter: unknown }).adapter = async (config: unknown) => handler(config)
}

describe('api request 层', () => {
  beforeEach(() => {
    clearAuth()
    vi.restoreAllMocks()
  })

  it('成功响应：解包返回 body.data，并在携带 Token 时附加 Authorization 头', async () => {
    setToken('tok-123')
    const captured: { headers?: Record<string, string> } = {}
    useAdapter((config) => {
      const cfg = config as { headers?: Record<string, string> }
      captured.headers = cfg.headers
      return {
        data: { code: 200, message: 'OK', data: { id: 7, username: 'su' }, timestamp: 1 },
        status: 200,
        statusText: 'OK',
        headers: {},
        config
      }
    })

    const data = await service.get('/auth/me')
    expect(data).toEqual({ id: 7, username: 'su' })
    expect(captured.headers?.Authorization).toBe('Bearer tok-123')
    expect(getToken()).toBe('tok-123')
  })

  it('业务错误：HTTP 200 但 body.code != 200 时，拒绝并保留后端错误码与消息', async () => {
    useAdapter(() => ({
      data: { code: 409, message: '用户名已存在', data: null, timestamp: 1 },
      status: 200,
      statusText: 'OK',
      headers: {},
      config: {}
    }))

    const err = await service.post('/auth/register', { username: 'x' }).catch((e) => e)
    expect(err).toBeInstanceOf(ApiError)
    expect((err as ApiError).code).toBe(409)
    expect((err as ApiError).status).toBeNull()
    expect((err as Error).message).toBe('用户名已存在')
  })

  it('HTTP 失败：保留 HTTP 状态码与后端消息，不吞错误码', async () => {
    useAdapter(() => {
      throw {
        response: { status: 500, data: { code: 500, message: '服务器内部错误' } }
      }
    })

    const err = await service.get('/alerts').catch((e) => e)
    expect(err).toBeInstanceOf(ApiError)
    expect((err as ApiError).code).toBe(500)
    expect((err as ApiError).status).toBe(500)
    expect((err as Error).message).toBe('服务器内部错误')
  })

  it('401：清空本地登录态、跳转登录页，并拒绝带 401 错误码的 ApiError', async () => {
    setToken('expired-token')
    const replaceSpy = vi.fn()
    vi.stubGlobal('location', { pathname: '/alerts', search: '', hash: '', replace: replaceSpy })

    useAdapter(() => {
      throw { response: { status: 401, data: { code: 401, message: '登录已过期，请重新登录' } } }
    })

    const err = await service.get('/auth/me').catch((e) => e)
    expect((err as ApiError).code).toBe(401)
    expect((err as ApiError).status).toBe(401)
    expect(getToken()).toBeNull()
    expect(replaceSpy).toHaveBeenCalledWith(expect.stringContaining('/login?redirect='))
  })
})
