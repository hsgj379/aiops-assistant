import request from './request'
import type {
  AlertResponse,
  AlertStats,
  AlertSeverity,
  AlertStatus,
  SpringPage,
  IncidentResponse
} from '@/types/api'

export interface ListAlertsParams {
  severity?: AlertSeverity | ''
  status?: AlertStatus | ''
  service?: string
  page?: number
  size?: number
}

/**
 * 告警详情接口 GET /api/alerts/{id} 的真实响应结构。
 * 后端 AlertsController.detail() 返回 Map{alert, incident?, latestDiagnosis?}，
 * 不是扁平的 AlertResponse —— 这里必须按三层解包，否则详情字段全空。
 */
export interface AlertDetailResponse {
  alert: AlertResponse
  incident?: IncidentResponse | null
  latestDiagnosis?: {
    id?: number
    conclusion?: string | null
    status?: string | null
    ragHit?: boolean | null
    ragRefs?: string | null
    createdAt?: string | null
  } | null
}

export function listAlerts(params: ListAlertsParams): Promise<SpringPage<AlertResponse>> {
  // 后端分页是 0-based，Element Plus el-pagination 默认 1-based，这里做一下转换
  const page = (params.page ?? 1) - 1
  return request.get('/alerts', { params: { ...params, page, size: params.size ?? 10 } })
}

export function getAlert(id: number): Promise<AlertDetailResponse> {
  return request.get(`/alerts/${id}`)
}

export function ackAlert(id: number): Promise<void> {
  return request.post(`/alerts/${id}/ack`)
}

export function resolveAlert(id: number): Promise<void> {
  return request.post(`/alerts/${id}/resolve`)
}

export function getAlertStats(): Promise<AlertStats> {
  return request.get('/alerts/stats')
}
