// 后端统一响应与所有 DTO 的前端类型镜像，字段与后端 Java DTO 一一对应。

export interface Result<T = unknown> {
  code: number
  message: string
  data: T
  timestamp: number
}

export interface UserInfo {
  id: number
  username: string
  email?: string | null
  phone?: string | null
  role?: string | null
  status?: number | null
  avatar?: string | null
  lastLoginAt?: string | null
}

export interface AuthResponse {
  token: string
  username: string
  userId: number
}

export interface PageResult<T> {
  total: number
  page: number
  size: number
  items: T[]
}

export interface KnowledgeBase {
  id: number
  title: string
  description?: string | null
  category?: string | null
  contentType?: string
  source?: string | null
  sourceUrl?: string | null
  creatorId?: number
  isPublic?: number
  viewCount?: number
  createdAt?: string
  updatedAt?: string
}

export interface KnowledgeBaseDetail extends KnowledgeBase {
  content: string
}

export interface KnowledgeContent {
  id: number
  content: string
  contentType: string
  updatedAt: string
}

export interface KnowledgeChunk {
  id: number
  revision: number
  chunkIndex: number
  heading?: string | null
  content: string
  charCount?: number
  embeddingModel?: string | null
  vectorId: string
  vectorStatus: string
  lastError?: string | null
  indexedAt?: string | null
}

export interface KnowledgeIndexStatus {
  taskId?: number | null
  knowledgeId?: number | null
  status?: string | null
  stage?: string | null
  indexStatus?: string | null
  activeRevision?: number | null
  attempts?: number | null
  maxAttempts?: number | null
  errorMessage?: string | null
  indexedAt?: string | null
}

export interface KnowledgeSource {
  knowledgeId: number
  title: string
  chunkId: number
  chunkIndex: number
  heading?: string | null
  snippet: string
  score: number
}

export interface KnowledgeSearchResult {
  total: number
  sources: KnowledgeSource[]
}

export interface AiChatResult {
  answer: string
  model: string
  elapsedMs: number
  ragUsed: boolean
  ragDegraded: boolean
  ragMessage?: string | null
  sources: KnowledgeSource[]
}

export interface AiDiagnoseResult {
  summary?: string | null
  severity?: string | null
  possibleCauses: string[]
  troubleshootingSteps: string[]
  recommendations: string[]
  confidence?: number | null
  evidence: string[]
  confidenceNote?: string | null
  model: string
  elapsedMs: number
  ragUsed: boolean
  ragDegraded: boolean
  ragMessage?: string | null
  sources: KnowledgeSource[]
}

export interface DashboardRecentItem {
  id: number
  title: string
  indexStatus?: string | null
  activeRevision?: number | null
  updatedAt?: string | null
}

export interface DashboardStats {
  knowledgeCount: number
  indexStatusCounts: Record<string, number>
  recentKnowledge: DashboardRecentItem[]
}

export interface HealthInfo {
  status: string
  service: string
  time: string
}
