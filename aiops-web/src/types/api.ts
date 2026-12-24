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
  isPublic?: boolean | null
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
  promptTokens?: number | null
  completionTokens?: number | null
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

// ============== Alerts / Incidents ==============

// 后端入库时统一转大写（AlertServiceImpl.normalizeSeverity），过滤参数也用大写；
// Alertmanager 常见的 warning 会被归并为 WARN
export type AlertSeverity = 'CRITICAL' | 'MAJOR' | 'MINOR' | 'WARN' | 'INFO'
export type AlertStatus = 'FIRING' | 'ACKED' | 'RESOLVED' | 'CLOSED'
export type IncidentStatus = 'OPEN' | 'INVESTIGATING' | 'RESOLVED' | 'CLOSED'

/** Spring Data 风格的分页响应（后端 /alerts, /incidents 等接口返回） */
export interface SpringPage<T> {
  content: T[]
  totalElements: number
  totalPages: number
  number: number // 当前页码（0-based）
  size: number
  empty: boolean
  first: boolean
  last: boolean
  pageable?: unknown
  sort?: unknown
}

export interface AlertResponse {
  id: number
  name: string
  severity: AlertSeverity
  status: AlertStatus
  source?: string | null
  service?: string | null
  target?: string | null
  message?: string | null
  fingerprint?: string | null
  labelsJson?: string | null
  annotationsJson?: string | null
  rawDataJson?: string | null
  generatorUrl?: string | null
  creatorId?: number | null
  acknowledgedBy?: number | null
  acknowledgedAt?: string | null
  resolvedBy?: number | null
  startedAt?: string | null
  firedAt?: string | null
  recoveredAt?: string | null
  createdAt?: string | null
  updatedAt?: string | null
  /** 详情接口额外字段 */
  incidentId?: number | null
  incidentTitle?: string | null
  latestDiagnosis?: DiagnosisSummary | null
}

export interface DiagnosisSummary {
  id?: number
  summary?: string | null
  severity?: string | null
  ragHit?: boolean
  ragRefs?: string | null
  createdAt?: string | null
}

/** 后端 GET /api/diagnoses 返回的诊断历史记录（镜像 DiagnosisResultResponse） */
export interface DiagnosisRecord {
  id: number
  alertId: number | null
  status: string | null
  conclusion: string | null
  source: string | null
  ragHit: boolean | null
  ragRefs: string | null
  durationMs: number | null
  attempts: number | null
  errorMessage: string | null
  errorCode: string | null
  createdAt: string | null
}

// 与后端 AlertStatsResponse 对齐：级别/状态计数均为 Map，key 为大写枚举（CRITICAL/MAJOR/...）
export interface AlertStats {
  total: number
  firingCount: number
  ackedCount: number
  resolvedCount: number
  severityCounts: Record<string, number>
  statusCounts: Record<string, number>
}

export interface IncidentResponse {
  id: number
  title: string
  severity?: AlertSeverity | null
  status: IncidentStatus
  service?: string | null
  alertCount?: number
  creatorId?: number | null
  acknowledgedBy?: number | null
  acknowledgedAt?: string | null
  resolvedBy?: number | null
  resolvedAt?: string | null
  firstFiredAt?: string | null
  lastFiredAt?: string | null
  createdAt?: string | null
  updatedAt?: string | null
  /** 详情接口额外字段 */
  alertIds?: number[]
  alerts?: AlertResponse[]
}
