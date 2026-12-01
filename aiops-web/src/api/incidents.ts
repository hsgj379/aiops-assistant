import request from './request'
import type { IncidentResponse, IncidentStatus, SpringPage } from '@/types/api'

export interface ListIncidentsParams {
  status?: IncidentStatus | ''
  page?: number
  size?: number
}

export function listIncidents(params: ListIncidentsParams): Promise<SpringPage<IncidentResponse>> {
  const page = (params.page ?? 1) - 1
  return request.get('/incidents', { params: { ...params, page, size: params.size ?? 10 } })
}

export function getIncident(id: number): Promise<IncidentResponse> {
  return request.get(`/incidents/${id}`)
}

export function ackIncident(id: number): Promise<void> {
  return request.post(`/incidents/${id}/ack`)
}

export function resolveIncident(id: number): Promise<void> {
  return request.post(`/incidents/${id}/resolve`)
}
