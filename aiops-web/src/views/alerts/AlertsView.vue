<template>
  <div v-loading="pageLoading">
    <!-- 顶部 Stats 卡片 -->
    <div class="stat-row">
      <el-card class="stat-card" shadow="hover" @click="filterByStatus('')">
        <div class="stat-icon" style="background:#dbeafe;color:#1d4ed8"><el-icon :size="22"><Bell /></el-icon></div>
        <div>
          <div class="stat-label">告警总数</div>
          <div class="stat-value">{{ stats?.total ?? 0 }}</div>
        </div>
      </el-card>
      <el-card class="stat-card" shadow="hover" @click="filterByStatus('FIRING')">
        <div class="stat-icon" style="background:#fee2e2;color:#b91c1c"><el-icon :size="22"><Warning /></el-icon></div>
        <div>
          <div class="stat-label">FIRING</div>
          <div class="stat-value">{{ stats?.firingCount ?? 0 }}</div>
        </div>
      </el-card>
      <el-card class="stat-card" shadow="hover" @click="filterByStatus('ACKED')">
        <div class="stat-icon" style="background:#fef3c7;color:#b45309"><el-icon :size="22"><Clock /></el-icon></div>
        <div>
          <div class="stat-label">ACKED</div>
          <div class="stat-value">{{ stats?.ackedCount ?? 0 }}</div>
        </div>
      </el-card>
      <el-card class="stat-card" shadow="hover" @click="filterByStatus('RESOLVED')">
        <div class="stat-icon" style="background:#dcfce7;color:#15803d"><el-icon :size="22"><CircleCheck /></el-icon></div>
        <div>
          <div class="stat-label">RESOLVED</div>
          <div class="stat-value">{{ stats?.resolvedCount ?? 0 }}</div>
        </div>
      </el-card>
    </div>

    <!-- 筛选栏 -->
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" :model="filterForm" @submit.prevent>
        <el-form-item label="级别">
          <el-select v-model="filterForm.severity" placeholder="全部" clearable style="width:140px">
            <el-option label="CRITICAL" value="CRITICAL" />
            <el-option label="MAJOR" value="MAJOR" />
            <el-option label="MINOR" value="MINOR" />
            <el-option label="WARN" value="WARN" />
            <el-option label="INFO" value="INFO" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="filterForm.status" placeholder="全部" clearable style="width:140px">
            <el-option label="FIRING" value="FIRING" />
            <el-option label="ACKED" value="ACKED" />
            <el-option label="RESOLVED" value="RESOLVED" />
            <el-option label="CLOSED" value="CLOSED" />
          </el-select>
        </el-form-item>
        <el-form-item label="服务">
          <el-input v-model="filterForm.service" placeholder="服务名（模糊）" clearable style="width:180px" @keyup.enter="handleSearch" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="listLoading" @click="handleSearch"><el-icon><Search /></el-icon>查询</el-button>
          <el-button @click="handleReset"><el-icon><RefreshLeft /></el-icon>重置</el-button>
          <el-button text @click="handleRefresh"><el-icon><Refresh /></el-icon>刷新</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- 告警表格 -->
    <el-card shadow="never" class="table-card">
      <el-alert
        v-if="listError"
        type="error"
        :closable="false"
        :title="listError"
        class="error-banner"
      >
        <template #default>
          <el-button size="small" type="primary" @click="loadList">重试</el-button>
        </template>
      </el-alert>
      <el-table :data="page?.content ?? []" v-loading="listLoading" stripe highlight-current-row empty-text="暂无告警数据">
        <el-table-column label="级别" width="110">
          <template #default="{ row }">
            <el-tag :type="severityTagType(row.severity)" effect="dark" size="small">{{ row.severity.toUpperCase() }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="name" label="告警名称" min-width="220" show-overflow-tooltip />
        <el-table-column prop="service" label="服务" width="140" show-overflow-tooltip />
        <el-table-column prop="target" label="目标" width="160" show-overflow-tooltip />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status)" effect="plain" size="small">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="最近触发" width="170">
          <template #default="{ row }">{{ formatTime(row.firedAt || row.startedAt || row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="240" fixed="right">
          <template #default="{ row }">
            <el-button text type="primary" size="small" @click="openDetail(row)">详情</el-button>
            <el-button
              text
              size="small"
              :disabled="row.status !== 'FIRING'"
              :loading="ackingId === row.id"
              @click="handleAck(row)"
            >ACK</el-button>
            <el-button
              text
              type="success"
              size="small"
              :disabled="row.status === 'RESOLVED' || row.status === 'CLOSED'"
              :loading="resolvingId === row.id"
              @click="handleResolve(row)"
            >Resolve</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pagination-bar">
        <el-pagination
          v-model:current-page="pager.page"
          v-model:page-size="pager.size"
          :page-sizes="[10, 20, 50]"
          :total="page?.totalElements ?? 0"
          layout="total, sizes, prev, pager, next, jumper"
          background
          @current-change="handlePageChange"
          @size-change="handlePageChange"
        />
      </div>
    </el-card>

    <!-- 详情对话框 -->
    <el-dialog v-model="detailVisible" :title="detail?.name || '告警详情'" width="760px" destroy-on-close>
      <div v-if="detailLoading" class="center muted">加载中...</div>
      <template v-else-if="detail">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="ID">{{ detail.id }}</el-descriptions-item>
          <el-descriptions-item label="指纹">{{ detail.fingerprint || '—' }}</el-descriptions-item>
          <el-descriptions-item label="级别">
            <el-tag :type="severityTagType(detail.severity)" effect="dark" size="small">{{ detail.severity.toUpperCase() }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="状态">
            <el-tag :type="statusTagType(detail.status)" effect="plain" size="small">{{ detail.status }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="服务">{{ detail.service || '—' }}</el-descriptions-item>
          <el-descriptions-item label="目标">{{ detail.target || '—' }}</el-descriptions-item>
          <el-descriptions-item label="来源">{{ detail.source || '—' }}</el-descriptions-item>
          <el-descriptions-item label="生成器链接">
            <a v-if="detail.generatorUrl" :href="detail.generatorUrl" target="_blank">打开</a>
            <span v-else>—</span>
          </el-descriptions-item>
          <el-descriptions-item label="触发时间">{{ formatTime(detail.firedAt || detail.startedAt) }}</el-descriptions-item>
          <el-descriptions-item label="恢复时间">{{ formatTime(detail.recoveredAt) }}</el-descriptions-item>
          <el-descriptions-item label="ACK 时间">{{ formatTime(detail.acknowledgedAt) }}</el-descriptions-item>
          <el-descriptions-item label="创建时间">{{ formatTime(detail.createdAt) }}</el-descriptions-item>
          <el-descriptions-item label="关联事件" :span="2">
            <template v-if="detail.incidentId">
              <el-link type="primary" @click="gotoIncident(detail.incidentId)">
                #{{ detail.incidentId }} {{ detail.incidentTitle }}
              </el-link>
            </template>
            <span v-else>—</span>
          </el-descriptions-item>
          <el-descriptions-item label="消息" :span="2">{{ detail.message || '—' }}</el-descriptions-item>
        </el-descriptions>

        <!-- AI Diagnosis -->
        <div class="section-title">最新 AI 诊断结论</div>
        <el-alert
          v-if="detail.latestDiagnosis"
          :title="detail.latestDiagnosis.summary || '（无摘要）'"
          :type="detail.severity.toUpperCase() === 'CRITICAL' ? 'error' : detail.severity.toUpperCase() === 'MAJOR' ? 'warning' : 'info'"
          show-icon
          :closable="false"
          style="margin-bottom:12px"
        >
          <template #default>
            <div v-if="detail.latestDiagnosis.ragRefs" class="rag-refs">
              <div class="rag-refs-title">引用依据</div>
              <template v-if="ragRefsParsed.items.length">
                <div v-for="(r, i) in ragRefsParsed.items" :key="i" class="rag-ref-line">
                  {{ r.title }} · chunk #{{ r.chunkId }}<template v-if="r.score !== null"> · score {{ r.score.toFixed(4) }}</template>
                </div>
              </template>
              <!-- 解析失败：原样折行显示，不白屏 -->
              <pre v-else class="rag-refs-raw">{{ detail.latestDiagnosis.ragRefs }}</pre>
            </div>
            <div v-else class="muted">无 RAG 引用</div>
            <div v-if="detail.latestDiagnosis.createdAt" class="muted" style="margin-top:4px">诊断时间：{{ formatTime(detail.latestDiagnosis.createdAt) }}</div>
          </template>
        </el-alert>
        <el-alert v-else title="该告警暂无 AI 诊断记录" type="info" show-icon :closable="false" style="margin-bottom:12px" />

        <!-- JSON 区块 -->
        <el-collapse>
          <el-collapse-item title="Labels" name="labels">
            <pre class="json-pre">{{ tryPrettyJson(detail.labelsJson) }}</pre>
          </el-collapse-item>
          <el-collapse-item title="Annotations" name="annotations">
            <pre class="json-pre">{{ tryPrettyJson(detail.annotationsJson) }}</pre>
          </el-collapse-item>
          <el-collapse-item title="Raw Data" name="raw">
            <pre class="json-pre">{{ tryPrettyJson(detail.rawDataJson) }}</pre>
          </el-collapse-item>
        </el-collapse>
      </template>
      <template #footer>
        <el-button @click="detailVisible = false">关闭</el-button>
        <el-button
          v-if="detail && detail.status === 'FIRING'"
          type="warning"
          :loading="ackingId === detail?.id"
          @click="handleAck(detail!)"
        >ACK</el-button>
        <el-button
          v-if="detail && detail.status !== 'RESOLVED' && detail.status !== 'CLOSED'"
          type="success"
          :loading="resolvingId === detail?.id"
          @click="handleResolve(detail!)"
        >Resolve</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  listAlerts,
  getAlert,
  ackAlert,
  resolveAlert,
  getAlertStats
} from '@/api/alerts'
import type { AlertResponse, AlertStats, AlertSeverity, AlertStatus, SpringPage } from '@/types/api'

const router = useRouter()

// ---------- 通用 ----------
const pageLoading = ref(false) // 首次加载 + stats
const listLoading = ref(false) // 表格加载
const listError = ref('')
const stats = ref<AlertStats | null>(null)
const page = ref<SpringPage<AlertResponse> | null>(null)

const filterForm = reactive<{ severity: AlertSeverity | ''; status: AlertStatus | ''; service: string }>({
  severity: '',
  status: '',
  service: ''
})

const pager = reactive({ page: 1, size: 10 })

// ---------- 操作 loading ----------
const ackingId = ref<number | null>(null)
const resolvingId = ref<number | null>(null)

// ---------- 详情 ----------
const detailVisible = ref(false)
const detail = ref<AlertResponse | null>(null)
const detailLoading = ref(false)

function filterByStatus(s: AlertStatus | '') {
  filterForm.status = s
  pager.page = 1
  loadList()
}

function handleSearch() {
  pager.page = 1
  loadList()
}
function handleReset() {
  filterForm.severity = ''
  filterForm.status = ''
  filterForm.service = ''
  pager.page = 1
  loadList()
}
function handleRefresh() {
  loadStats()
  loadList()
}
function handlePageChange() {
  loadList()
}

async function loadStats() {
  try {
    stats.value = await getAlertStats()
  } catch (e) {
    ElMessage.error((e as Error).message || '加载统计失败')
  }
}

async function loadList() {
  listLoading.value = true
  listError.value = ''
  try {
    page.value = await listAlerts({
      severity: filterForm.severity,
      status: filterForm.status,
      service: filterForm.service || undefined,
      page: pager.page,
      size: pager.size
    })
    // Spring Data number 是 0-based，同步回去
    pager.page = (page.value?.number ?? 0) + 1
  } catch (e) {
    const err = e as Error
    listError.value = err.message || '加载告警列表失败'
    ElMessage.error(listError.value)
  } finally {
    listLoading.value = false
  }
}

function openDetail(row: AlertResponse) {
  detail.value = row
  detailVisible.value = true
  // 拉详情覆盖基础信息
  detailLoading.value = true
  getAlert(row.id)
    .then((d) => {
      // 后端 detail() 返回 {alert, incident?, latestDiagnosis?} 三层 Map，不能整体覆盖给 detail。
      // 拆包：alert 是主体，incident / latestDiagnosis 是详情接口额外挂上的字段。
      const merged: AlertResponse = { ...d.alert }
      if (d.incident) {
        merged.incidentId = d.incident.id
        merged.incidentTitle = d.incident.title
      }
      if (d.latestDiagnosis) {
        merged.latestDiagnosis = {
          summary: d.latestDiagnosis.conclusion ?? null,
          severity: d.latestDiagnosis.status ?? null,
          ragHit: d.latestDiagnosis.ragHit ?? undefined,
          ragRefs: d.latestDiagnosis.ragRefs ?? null,
          createdAt: d.latestDiagnosis.createdAt ?? null
        }
      }
      detail.value = merged
    })
    .catch((e) => ElMessage.error((e as Error).message || '加载详情失败'))
    .finally(() => (detailLoading.value = false))
}

async function handleAck(row: AlertResponse) {
  try {
    await ElMessageBox.confirm(`确认对告警 "${row.name}" 做 ACK 处理吗？`, 'ACK 确认', {
      type: 'warning',
      confirmButtonText: '确认 ACK',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  ackingId.value = row.id
  try {
    await ackAlert(row.id)
    ElMessage.success('已 ACK')
    await loadStats()
    await loadList()
    if (detail.value?.id === row.id) openDetail(row)
  } catch (e) {
    ElMessage.error((e as Error).message || 'ACK 失败')
  } finally {
    ackingId.value = null
  }
}

async function handleResolve(row: AlertResponse) {
  try {
    await ElMessageBox.confirm(`确认将告警 "${row.name}" 标记为 RESOLVED 吗？`, 'Resolve 确认', {
      type: 'warning',
      confirmButtonText: '确认 Resolve',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  resolvingId.value = row.id
  try {
    await resolveAlert(row.id)
    ElMessage.success('已 Resolve')
    await loadStats()
    await loadList()
    if (detail.value?.id === row.id) openDetail(row)
  } catch (e) {
    ElMessage.error((e as Error).message || 'Resolve 失败')
  } finally {
    resolvingId.value = null
  }
}

function gotoIncident(id: number) {
  detailVisible.value = false
  router.push({ path: '/incidents', query: { id: String(id) } })
}

// ---------- 工具 ----------
function severityTagType(s: string): '' | 'danger' | 'warning' | 'success' | 'info' {
  switch ((s || '').trim().toUpperCase()) {
    case 'CRITICAL':
      return 'danger'
    case 'MAJOR':
      return 'warning'
    case 'MINOR':
      return 'info'
    case 'WARN':
    case 'WARNING':
      return 'warning'
    default:
      return ''
  }
}
function statusTagType(s: string): '' | 'danger' | 'warning' | 'success' | 'info' {
  switch (s) {
    case 'FIRING':
      return 'danger'
    case 'ACKED':
      return 'warning'
    case 'RESOLVED':
      return 'success'
    case 'CLOSED':
      return 'info'
    default:
      return ''
  }
}
function formatTime(t?: string | null): string {
  if (!t) return '—'
  return t.replace('T', ' ').slice(0, 19)
}
function tryPrettyJson(s?: string | null): string {
  if (!s) return '—'
  try {
    return JSON.stringify(JSON.parse(s), null, 2)
  } catch {
    return s
  }
}

// ragRefs 后端落库为 KnowledgeSource[] 的 JSON 字符串，历史上也可能直接是已解析数组。
// 两种输入都兼容；解析失败时 items 为空，模板降级原样折行显示。
interface RagRefItem {
  title: string
  chunkId: number | string
  score: number | null
}

function parseRagRefs(raw: unknown): { items: RagRefItem[] } {
  if (raw == null || raw === '') return { items: [] }
  let data: unknown = raw
  if (typeof data === 'string') {
    try {
      data = JSON.parse(data)
    } catch {
      return { items: [] }
    }
  }
  if (!Array.isArray(data)) return { items: [] }
  const items: RagRefItem[] = data.map((it) => {
    if (it && typeof it === 'object') {
      const o = it as Record<string, unknown>
      return {
        title: String(o.title ?? o.knowledgeTitle ?? '知识库'),
        chunkId: (o.chunkId ?? o.chunkIndex ?? o.id ?? '—') as number | string,
        score: typeof o.score === 'number' ? o.score : null
      }
    }
    return { title: String(it), chunkId: '—', score: null }
  })
  return { items }
}

const ragRefsParsed = computed(() => parseRagRefs(detail.value?.latestDiagnosis?.ragRefs))

onMounted(async () => {
  pageLoading.value = true
  try {
    await Promise.all([loadStats(), loadList()])
  } finally {
    pageLoading.value = false
  }
})
</script>

<style scoped>
.stat-row {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 16px;
  margin-bottom: 16px;
}
.stat-card {
  cursor: pointer;
  transition: transform 0.15s ease;
}
.stat-card:hover {
  transform: translateY(-2px);
}
.stat-card :deep(.el-card__body) {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 18px;
}
.stat-icon {
  width: 48px;
  height: 48px;
  border-radius: 10px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.stat-label {
  font-size: 13px;
  color: #6b7280;
}
.stat-value {
  font-size: 22px;
  font-weight: 600;
  margin-top: 2px;
}
.filter-card {
  margin-bottom: 16px;
}
.error-banner {
  margin-bottom: 12px;
}
.table-card :deep(.el-card__body) {
  padding: 0 18px 12px;
}
.pagination-bar {
  display: flex;
  justify-content: flex-end;
  padding-top: 12px;
}
.center {
  text-align: center;
}
.muted {
  color: #9ca3af;
}
.section-title {
  font-size: 14px;
  font-weight: 600;
  margin: 14px 0 8px;
}
.rag-refs-title {
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 4px;
}
.rag-ref-line {
  font-size: 13px;
  line-height: 1.6;
  color: #374151;
}
.rag-refs-raw {
  background: #f9fafb;
  border: 1px solid #e5e7eb;
  border-radius: 4px;
  padding: 6px 8px;
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-all;
  margin: 0;
}
.json-pre {
  background: #f9fafb;
  border: 1px solid #e5e7eb;
  border-radius: 6px;
  padding: 10px 12px;
  font-size: 12px;
  line-height: 1.5;
  color: #374151;
  max-height: 320px;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-all;
  margin: 0;
}
</style>
