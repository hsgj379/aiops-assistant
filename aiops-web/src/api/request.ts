import axios, { AxiosError, type AxiosResponse } from 'axios'
import { ElMessage } from 'element-plus'
import { getToken, clearAuth } from '@/utils/auth'
import type { Result } from '@/types/api'

/**
 * 统一业务/HTTP 错误。
 * code 为后端 Result.code（HTTP 错误时取响应体 code，缺失则取 HTTP status），
 * status 为 HTTP 状态码；二者都不允许被吞掉，便于页面展示与排障。
 */
export class ApiError extends Error {
  code: number | null
  status: number | null

  constructor(message: string, code: number | null, status: number | null) {
    super(message)
    this.name = 'ApiError'
    this.code = code
    this.status = status
  }
}

// 后端 read-timeout 为 60s，前端留余量设 65s，避免 RAG/诊断长请求被提前掐断
const service = axios.create({
  baseURL: '/api',
  timeout: 65000
})

service.interceptors.request.use(
  (config) => {
    const token = getToken()
    if (token) {
      config.headers = config.headers || {}
      config.headers.Authorization = `Bearer ${token}`
    }
    return config
  },
  (error) => Promise.reject(error)
)

service.interceptors.response.use(
  (response: AxiosResponse<Result>) => {
    const body = response.data
    // 后端业务错误：HTTP 200 但 body.code != 200
    if (body && typeof body.code === 'number' && body.code !== 200) {
      return Promise.reject(new ApiError(body.message || '请求失败', body.code, null))
    }
    // 正常：解包返回 data 字段
    return body.data as never
  },
  (error: AxiosError<Result>) => {
    const resp = error.response
    let message = '网络异常，请检查后端服务是否启动'
    let code: number | null = null
    let status: number | null = null

    if (resp) {
      status = resp.status
      code = resp.data?.code ?? resp.status
      message = resp.data?.message || httpStatusMessage(resp.status)
      if (resp.status === 401) {
        // 清 localStorage + 硬跳转，强制刷新让 Pinia store 重新初始化（此时 token 已空 → isLoggedIn=false），
        // 彻底同步清理两处登录态，同时避免循环依赖 request.ts ↔ router ↔ stores/auth。
        clearAuth()
        const currentPath = window.location.pathname + window.location.search + window.location.hash
        const onLoginPage = window.location.pathname === '/login' || window.location.pathname === '/register'
        if (!onLoginPage) {
          ElMessage.error('登录已过期，请重新登录')
          const redirect = encodeURIComponent(currentPath)
          window.location.replace(`/login?redirect=${redirect}`)
        }
        return Promise.reject(new ApiError(message, code, status))
      }
    } else if (error.code === 'ECONNABORTED') {
      message = '请求超时，请稍后重试'
    }

    return Promise.reject(new ApiError(message, code, status))
  }
)

function httpStatusMessage(status: number): string {
  switch (status) {
    case 400:
      return '请求参数错误'
    case 403:
      return '无权访问'
    case 404:
      return '资源不存在或无权限访问'
    case 409:
      return '资源冲突'
    case 500:
      return '服务器内部错误'
    default:
      return `请求失败 (${status})`
  }
}

export default service
