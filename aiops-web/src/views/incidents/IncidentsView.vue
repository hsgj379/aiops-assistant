<template>
  <div v-loading="pageLoading">
    <!-- 筛选栏 -->
    <el-card shadow="never" class="filter-card">
      <el-form :inline="true" :model="filterForm" @submit.prevent>
        <el-form-item label="状态">
          <el-select v-model="filterForm.status" placeholder="全部" clearable style="width:160px">
            <el-option label="OPEN" value="OPEN" />
            <el-option label="INVESTIGATING" value="INVESTIGATING" />
            <el-option label="RESOLVED" value="RESOLVED" />
            <el-option label="CLOSED" value="CLOSED" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="listLoading" @click="handleSearch"><el-icon><Search /></el-icon>查询</el-button>
          <el-button @click="handleReset"><el-icon><RefreshLeft /></el-icon>重置</el-button>
          <el-button text @click="loadList"><el-icon><Refresh /></el-icon>刷新</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- 事件表格 -->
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
      <el-table :data="page?.content ?? []" v-loading="listLoading" stripe highlight-current-row empty-text="暂无事件数据">
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="title" label="事件标题" min-width="240" show-overflow-tooltip />
        <el-table-column label="级别" width="110">
          <template #default="{ row }">
            <el-tag
              v-if="row.severity"
              :type="severityTagType(row.severity)"
              effect="dark"
              size="small"
            >{{ row.severity.toUpperCase() }}</el-tag>
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="140">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status)" effect="plain" size="small">{{ row.status }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="service" label="服务" width="160" show-overflow-tooltip />
        <el-table-column prop="alertCount" label="告警数" width="100" />
        <el-table-column label="最近触发" width="170">
          <template #default="{ row }">{{ formatTime(row.lastFiredAt || row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="260" fixed="right">
          <template #default="{ row }">
            <el-button text type="primary" size="small" @click="openDetail(row)">详情</el-button>
            <el-button
              text
              size="small"
              :disabled="row.status !== 'OPEN'"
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
    <el-dialog v-model="detailVisible" :title="detail?.title || '事件详情'" width="860px" destroy-on-close>
      <div v-if="detailLoading" class="center muted">加载中...</div>
      <template v-else-if="detail">
        <el-descriptions :column="2" border size="small">
          <el-descriptions-item label="ID">#{{ detail.id }}</el-descriptions-item>
          <el-descriptions-item label="告警数">{{ detail.alertCount ?? 0 }}</el-descriptions-item>
          <el-descriptions-item label="级别">
            <el-tag
              v-if="detail.severity"
              :type="severityTagType(detail.severity)"
              effect="dark"
              size="small"
            >{{ detail.severity.toUpperCase() }}</el-tag>
            <span v-else>—</span>
          </el-descriptions-item>
          <el-descriptions-item label="状态">
            <el-tag :type="statusTagType(detail.status)" effect="plain" size="small">{{ detail.status }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="服务">{{ detail.service || '—' }}</el-descriptions-item>
          <el-descriptions-item label="创建者">{{ detail.creatorId || '—' }}</el-descriptions-item>
          <el-descriptions-item label="首次触发">{{ formatTime(detail.firstFiredAt) }}</el-descriptions-item>
          <el-descriptions-item label="最近触发">{{ formatTime(detail.lastFiredAt) }}</el-descriptions-item>
          <el-descriptions-item label="ACK 时间">{{ formatTime(detail.acknowledgedAt) }}</el-descriptions-item>
          <el-descriptions-item label="Resolve 时间">{{ formatTime(detail.resolvedAt) }}</el-descriptions-item>
          <el-descriptions-item label="创建时间">{{ formatTime(detail.createdAt) }}</el-descriptions-item>
          <el-descriptions-item label="更新时间">{{ formatTime(detail.updatedAt) }}</el-descriptions-item>
        </el-descriptions>

        <div class="section-title">关联告警</div>
        <el-table
          :data="detail.alerts ?? []"
          v-loading="detailLoadingMore"
          stripe
          size="small"
          empty-text="该事件暂无关联告警"
          @row-click="gotoAlert"
          highlight-current-row
        >
          <el-table-column prop="id" label="ID" width="70" />
          <el-table-column label="级别" width="100">
            <template #default="{ row }">
              <el-tag :type="severityTagType(row.severity)" effect="dark" size="small">{{ row.severity.toUpperCase() }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="name" label="告警名称" min-width="220" show-overflow-tooltip />
          <el-table-column label="状态" width="110">
            <template #default="{ row }">
              <el-tag :type="statusTagType(row.status)" effect="plain" size="small">{{ row.status }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="触发时间" width="160">
            <template #default="{ row }">{{ formatTime(row.firedAt || row.startedAt) }}</template>
          </el-table-column>
        </el-table>
      </template>
      <template #footer>
        <el-button @click="detailVisible = false">关闭</el-button>
        <el-button
          v-if="detail && detail.status === 'OPEN'"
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
import { onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listIncidents, getIncident, ackIncident, resolveIncident } from '@/api/incidents'
import { getAlert } from '@/api/alerts'
import type { AlertDetailResponse } from '@/api/alerts'
import type { AlertResponse, IncidentResponse, IncidentStatus, SpringPage } from '@/types/api'

const route = useRoute()
const router = useRouter()

const pageLoading = ref(false)
const listLoading = ref(false)
const listError = ref('')
const detailLoading = ref(false)
const detailLoadingMore = ref(false)

const page = ref<SpringPage<IncidentResponse> | null>(null)

const filterForm = reactive<{ status: IncidentStatus | '' }>({ status: '' })
const pager = reactive({ page: 1, size: 10 })

const ackingId = ref<number | null>(null)
const resolvingId = ref<number | null>(null)

const detailVisible = ref(false)
const detail = ref<IncidentResponse | null>(null)

function handleSearch() {
  pager.page = 1
  loadList()
}
function handleReset() {
  filterForm.status = ''
  pager.page = 1
  loadList()
}
function handlePageChange() {
  loadList()
}

async function loadList() {
  listLoading.value = true
  listError.value = ''
  try {
    page.value = await listIncidents({
      status: filterForm.status,
      page: pager.page,
      size: pager.size
    })
    pager.page = (page.value?.number ?? 0) + 1
  } catch (e) {
    const err = e as Error
    listError.value = err.message || '加载事件列表失败'
    ElMessage.error(listError.value)
  } finally {
    listLoading.value = false
  }
}

/**
 * 后端详情只返回 alertIds（IncidentDetailResponse），不直接返回 alerts 数组；
 * 前端按 alertIds 逐个拉取告警详情组装成关联告警列表，任一失败不阻断其余展示。
 */
async function loadDetailWithAlerts(id: number): Promise<IncidentResponse> {
  const d = await getIncident(id)
  let alerts: AlertResponse[] = []
  if (d.alertIds && d.alertIds.length > 0) {
    const results = await Promise.allSettled(d.alertIds.map((aid) => getAlert(aid)))
    alerts = results
      .filter((r): r is PromiseFulfilledResult<AlertDetailResponse> => r.status === 'fulfilled')
      .map((r) => r.value.alert)
  }
  return { ...d, alerts }
}

function openDetail(row: IncidentResponse) {
  detail.value = row
  detailVisible.value = true
  detailLoading.value = true
  detailLoadingMore.value = true
  loadDetailWithAlerts(row.id)
    .then((d) => (detail.value = d))
    .catch((e) => ElMessage.error((e as Error).message || '加载事件详情失败'))
    .finally(() => {
      detailLoading.value = false
      detailLoadingMore.value = false
    })
}

async function handleAck(row: IncidentResponse) {
  try {
    await ElMessageBox.confirm(`确认对事件 "${row.title}" 做 ACK 处理吗？`, 'ACK 确认', {
      type: 'warning',
      confirmButtonText: '确认 ACK',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  ackingId.value = row.id
  try {
    await ackIncident(row.id)
    ElMessage.success('已 ACK')
    await loadList()
    if (detail.value?.id === row.id) openDetail(row)
  } catch (e) {
    ElMessage.error((e as Error).message || 'ACK 失败')
  } finally {
    ackingId.value = null
  }
}

async function handleResolve(row: IncidentResponse) {
  try {
    await ElMessageBox.confirm(`确认将事件 "${row.title}" 标记为 RESOLVED 吗？`, 'Resolve 确认', {
      type: 'warning',
      confirmButtonText: '确认 Resolve',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  resolvingId.value = row.id
  try {
    await resolveIncident(row.id)
    ElMessage.success('已 Resolve')
    await loadList()
    if (detail.value?.id === row.id) openDetail(row)
  } catch (e) {
    ElMessage.error((e as Error).message || 'Resolve 失败')
  } finally {
    resolvingId.value = null
  }
}

function gotoAlert(row: { id: number }) {
  router.push({ path: '/alerts', query: { id: String(row.id) } })
}

// URL 里带了 ?id= 时自动打开详情
watch(
  () => route.query.id,
  (id) => {
    if (id && typeof id === 'string') {
      const n = Number(id)
      if (!Number.isNaN(n)) {
        detailLoadingMore.value = true
        loadDetailWithAlerts(n)
          .then((d) => {
            detail.value = d
            detailVisible.value = true
          })
          .catch(() => {})
          .finally(() => (detailLoadingMore.value = false))
        router.replace({ path: '/incidents' })
      }
    }
  },
  { immediate: true }
)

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
    case 'OPEN':
      return 'danger'
    case 'INVESTIGATING':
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

onMounted(async () => {
  pageLoading.value = true
  try {
    await loadList()
  } finally {
    pageLoading.value = false
  }
})
</script>

<style scoped>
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
</style>
