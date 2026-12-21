import request from './request'
import type { AiChatResult, AiDiagnoseResult, DiagnosisRecord, SpringPage } from '@/types/api'

export function chat(payload: {
  question: string
  useRag?: boolean
  knowledgeIds?: number[]
}): Promise<AiChatResult> {
  return request.post('/ai/chat', payload)
}

export function diagnose(payload: {
  serviceName: string
  alertTitle: string
  alertLevel?: string
  alertDescription?: string
  logs?: string
  metrics?: string
  environment?: string
  useRag?: boolean
  knowledgeIds?: number[]
}): Promise<AiDiagnoseResult> {
  return request.post('/ai/diagnose', payload)
}

/** 诊断历史列表 GET /api/diagnoses（后端按 creatorId 过滤，0-based 分页） */
export function listDiagnoses(params: {
  status?: string
  page?: number
  size?: number
}): Promise<SpringPage<DiagnosisRecord>> {
  const page = (params.page ?? 1) - 1
  return request.get('/diagnoses', { params: { ...params, page, size: params.size ?? 10 } })
}
