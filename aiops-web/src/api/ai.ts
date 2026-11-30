import request from './request'
import type { AiChatResult, AiDiagnoseResult } from '@/types/api'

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
