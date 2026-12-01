import request from './request'
import type { AlertResponse, AlertStats, AlertSeverity, AlertStatus, SpringPage } from '@/types/api'

export interface ListAlertsParams {
  severity?: AlertSeverity | ''
  status?: AlertStatus | ''
  service?: string
  page?: number
  size?: number
}

export function listAlerts(params: ListAlertsParams): Promise<SpringPage<AlertResponse>> {
  // 后端分页是 0-based，Element Plus el-pagination 默认 1-based，这里做一下转换
  const page = (params.page ?? 1) - 1
  return request.get('/alerts', { params: { ...params, page, size: params.size ?? 10 } })
}

export function getAlert(id: number): Promise<AlertResponse> {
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
