import request from './request'
import type {
  KnowledgeBase,
  KnowledgeBaseDetail,
  KnowledgeChunk,
  KnowledgeContent,
  KnowledgeIndexStatus,
  KnowledgeSearchResult,
  PageResult
} from '@/types/api'

export function listKnowledgeBases(page = 1, size = 10): Promise<PageResult<KnowledgeBase>> {
  return request.get('/kb', { params: { page, size } })
}

export function getKnowledgeBase(id: number): Promise<KnowledgeBaseDetail> {
  return request.get(`/kb/${id}`)
}

export function createKnowledgeBase(payload: {
  title: string
  description?: string
  category?: string
  content: string
  source?: string
  sourceUrl?: string
  isPublic?: boolean | null
}): Promise<KnowledgeBaseDetail> {
  return request.post('/kb', payload)
}

export function updateKnowledgeBase(
  id: number,
  payload: {
    title: string
    description?: string
    category?: string
    content: string
    source?: string
    sourceUrl?: string
    isPublic?: boolean | null
  }
): Promise<KnowledgeBaseDetail> {
  return request.put(`/kb/${id}`, payload)
}

export function getKnowledgeContent(id: number): Promise<KnowledgeContent> {
  return request.get(`/kb/${id}/content`)
}

export function updateKnowledgeContent(id: number, content: string): Promise<KnowledgeContent> {
  return request.put(`/kb/${id}/content`, { content })
}

export function deleteKnowledgeBase(id: number): Promise<void> {
  return request.delete(`/kb/${id}`)
}

export function listChunks(id: number): Promise<KnowledgeChunk[]> {
  return request.get(`/kb/${id}/chunks`)
}

export function reindex(id: number): Promise<KnowledgeIndexStatus> {
  return request.post(`/kb/${id}/index`)
}

export function getIndexStatus(id: number): Promise<KnowledgeIndexStatus> {
  return request.get(`/kb/${id}/index-status`)
}

export function searchKnowledge(payload: {
  query: string
  knowledgeIds?: number[]
  topK?: number
}): Promise<KnowledgeSearchResult> {
  return request.post('/kb/search', payload)
}
