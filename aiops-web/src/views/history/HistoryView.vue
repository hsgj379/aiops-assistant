<template>
  <div>
    <el-card shadow="never">
      <el-tabs v-model="activeTab" @tab-change="onTabChange">
        <!-- Tab 1: Alerts 历史 -->
        <el-tab-pane label="告警历史" name="alerts">
          <div class="tab-toolbar">
            <el-select v-model="alertStatus" placeholder="状态（全部）" clearable style="width:150px" size="small">
              <el-option label="FIRING" value="FIRING" />
              <el-option label="ACKED" value="ACKED" />
              <el-option label="RESOLVED" value="RESOLVED" />
              <el-option label="CLOSED" value="CLOSED" />
            </el-select>
            <el-button text @click="loadAlerts"><el-icon><Refresh /></el-icon>刷新</el-button>
          </div>
          <el-alert v-if="alertError" type="error" :closable="false" :title="alertError" class="error-banner">
            <template #default>
              <el-button size="small" type="primary" @click="loadAlerts">重试</el-button>
            </template>
          </el-alert>
          <el-table :data="alertsPage?.content ?? []" v-loading="alertLoading" stripe empty-text="暂无告警历史" size="small">
            <el-table-column label="级别" width="90">
              <template #default="{ row }">
                <el-tag :type="sevTag(row.severity)" effect="dark" size="small">{{ row.severity.toUpperCase() }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="name" label="告警名称" min-width="220" show-overflow-tooltip />
            <el-table-column prop="service" label="服务" width="140" show-overflow-tooltip />
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <el-tag :type="statusTag(row.status)" effect="plain" size="small">{{ row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="触发时间" width="160">
              <template #default="{ row }">{{ fmt(row.firedAt || row.startedAt || row.createdAt) }}</template>
            </el-table-column>
            <el-table-column label="恢复时间" width="160">
              <template #default="{ row }">{{ fmt(row.recoveredAt) }}</template>
            </el-table-column>
          </el-table>
          <div class="pagination-bar">
            <el-pagination
              v-model:current-page="alertPager.page"
              v-model:page-size="alertPager.size"
              :page-sizes="[10, 20, 50]"
              :total="alertsPage?.totalElements ?? 0"
              layout="total, sizes, prev, pager, next"
              background
              small
              @current-change="loadAlerts"
              @size-change="loadAlerts"
            />
          </div>
        </el-tab-pane>

        <!-- Tab 2: Incidents 历史 -->
        <el-tab-pane label="事件历史" name="incidents">
          <div class="tab-toolbar">
            <el-select v-model="incidentStatus" placeholder="状态（全部）" clearable style="width:180px" size="small">
              <el-option label="OPEN" value="OPEN" />
              <el-option label="INVESTIGATING" value="INVESTIGATING" />
              <el-option label="RESOLVED" value="RESOLVED" />
              <el-option label="CLOSED" value="CLOSED" />
            </el-select>
            <el-button text @click="loadIncidents"><el-icon><Refresh /></el-icon>刷新</el-button>
          </div>
          <el-alert v-if="incidentError" type="error" :closable="false" :title="incidentError" class="error-banner">
            <template #default>
              <el-button size="small" type="primary" @click="loadIncidents">重试</el-button>
            </template>
          </el-alert>
          <el-table :data="incidentsPage?.content ?? []" v-loading="incidentLoading" stripe empty-text="暂无事件历史" size="small">
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="title" label="事件标题" min-width="220" show-overflow-tooltip />
            <el-table-column prop="service" label="服务" width="140" show-overflow-tooltip />
            <el-table-column label="状态" width="140">
              <template #default="{ row }">
                <el-tag :type="incStatusTag(row.status)" effect="plain" size="small">{{ row.status }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="alertCount" label="告警数" width="90" />
            <el-table-column label="最近触发" width="160">
              <template #default="{ row }">{{ fmt(row.lastFiredAt || row.createdAt) }}</template>
            </el-table-column>
          </el-table>
          <div class="pagination-bar">
            <el-pagination
              v-model:current-page="incidentPager.page"
              v-model:page-size="incidentPager.size"
              :page-sizes="[10, 20, 50]"
              :total="incidentsPage?.totalElements ?? 0"
              layout="total, sizes, prev, pager, next"
              background
              small
              @current-change="loadIncidents"
              @size-change="loadIncidents"
            />
          </div>
        </el-tab-pane>

        <!-- Tab 3: Diagnoses 历史 -->
        <el-tab-pane label="AI 诊断历史" name="diagnoses">
          <div class="tab-toolbar">
            <el-select v-model="diagnosisStatus" placeholder="状态（全部）" clearable style="width:150px" size="small">
              <el-option label="SUCCESS" value="SUCCESS" />
              <el-option label="FAILED" value="FAILED" />
              <el-option label="RUNNING" value="RUNNING" />
              <el-option label="PENDING" value="PENDING" />
            </el-select>
            <el-button text @click="loadDiagnoses"><el-icon><Refresh /></el-icon>刷新</el-button>
          </div>
          <el-alert v-if="diagnosisError" type="error" :closable="false" :title="diagnosisError" class="error-banner">
            <template #default>
              <el-button size="small" type="primary" @click="loadDiagnoses">重试</el-button>
            </template>
          </el-alert>
          <el-table :data="diagnosesPage?.content ?? []" v-loading="diagnosisLoading" stripe empty-text="暂无诊断记录" size="small">
            <el-table-column prop="id" label="ID" width="70" />
            <el-table-column prop="alertId" label="告警ID" width="90">
              <template #default="{ row }">{{ row.alertId ?? '—' }}</template>
            </el-table-column>
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <el-tag :type="diagStatusTag(row.status)" effect="plain" size="small">{{ row.status || '—' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="conclusion" label="结论" min-width="240" show-overflow-tooltip>
              <template #default="{ row }">{{ row.conclusion || row.errorMessage || '—' }}</template>
            </el-table-column>
            <el-table-column label="RAG" width="80">
              <template #default="{ row }">
                <el-tag :type="row.ragHit ? 'success' : 'info'" effect="plain" size="small">{{ row.ragHit ? '命中' : '未命中' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="耗时" width="90">
              <template #default="{ row }">{{ row.durationMs != null ? row.durationMs + 'ms' : '—' }}</template>
            </el-table-column>
            <el-table-column label="创建时间" width="160">
              <template #default="{ row }">{{ fmt(row.createdAt) }}</template>
            </el-table-column>
          </el-table>
          <div class="pagination-bar">
            <el-pagination
              v-model:current-page="diagnosisPager.page"
              v-model:page-size="diagnosisPager.size"
              :page-sizes="[10, 20, 50]"
              :total="diagnosesPage?.totalElements ?? 0"
              layout="total, sizes, prev, pager, next"
              background
              small
              @current-change="loadDiagnoses"
              @size-change="loadDiagnoses"
            />
          </div>
          <div class="muted note">
            <el-button text type="primary" @click="$router.push('/ai/diagnose')">发起新诊断 →</el-button>
          </div>
        </el-tab-pane>
      </el-tabs>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { listAlerts } from '@/api/alerts'
import { listIncidents } from '@/api/incidents'
import { listDiagnoses } from '@/api/ai'
import type {
  AlertResponse,
  AlertStatus,
  IncidentResponse,
  IncidentStatus,
  DiagnosisRecord,
  SpringPage
} from '@/types/api'

const activeTab = ref<'alerts' | 'incidents' | 'diagnoses'>('alerts')

// Alerts
const alertLoading = ref(false)
const alertError = ref('')
const alertsPage = ref<SpringPage<AlertResponse> | null>(null)
const alertStatus = ref<AlertStatus | ''>('')
const alertPager = reactive({ page: 1, size: 10 })

// Incidents
const incidentLoading = ref(false)
const incidentError = ref('')
const incidentsPage = ref<SpringPage<IncidentResponse> | null>(null)
const incidentStatus = ref<IncidentStatus | ''>('')
const incidentPager = reactive({ page: 1, size: 10 })

// Diagnoses
const diagnosisLoading = ref(false)
const diagnosisError = ref('')
const diagnosesPage = ref<SpringPage<DiagnosisRecord> | null>(null)
const diagnosisStatus = ref('')
const diagnosisPager = reactive({ page: 1, size: 10 })

async function loadAlerts() {
  alertLoading.value = true
  alertError.value = ''
  try {
    alertsPage.value = await listAlerts({
      status: alertStatus.value,
      page: alertPager.page,
      size: alertPager.size
    })
    alertPager.page = (alertsPage.value?.number ?? 0) + 1
  } catch (e) {
    alertError.value = (e as Error).message || '加载告警历史失败'
  } finally {
    alertLoading.value = false
  }
}

async function loadIncidents() {
  incidentLoading.value = true
  incidentError.value = ''
  try {
    incidentsPage.value = await listIncidents({
      status: incidentStatus.value,
      page: incidentPager.page,
      size: incidentPager.size
    })
    incidentPager.page = (incidentsPage.value?.number ?? 0) + 1
  } catch (e) {
    incidentError.value = (e as Error).message || '加载事件历史失败'
  } finally {
    incidentLoading.value = false
  }
}

async function loadDiagnoses() {
  diagnosisLoading.value = true
  diagnosisError.value = ''
  try {
    diagnosesPage.value = await listDiagnoses({
      status: diagnosisStatus.value || undefined,
      page: diagnosisPager.page,
      size: diagnosisPager.size
    })
    diagnosisPager.page = (diagnosesPage.value?.number ?? 0) + 1
  } catch (e) {
    diagnosisError.value = (e as Error).message || '加载诊断历史失败'
  } finally {
    diagnosisLoading.value = false
  }
}

function onTabChange(tab: string) {
  if (tab === 'alerts' && !alertsPage.value) loadAlerts()
  if (tab === 'incidents' && !incidentsPage.value) loadIncidents()
  if (tab === 'diagnoses' && !diagnosesPage.value) loadDiagnoses()
}

function sevTag(s: string): '' | 'danger' | 'warning' | 'info' {
  const t = (s || '').trim().toUpperCase()
  if (t === 'CRITICAL') return 'danger'
  if (t === 'MAJOR' || t === 'WARN' || t === 'WARNING') return 'warning'
  if (t === 'MINOR') return 'info'
  return ''
}
function statusTag(s: string): '' | 'danger' | 'warning' | 'success' | 'info' {
  if (s === 'FIRING') return 'danger'
  if (s === 'ACKED') return 'warning'
  if (s === 'RESOLVED') return 'success'
  if (s === 'CLOSED') return 'info'
  return ''
}
function incStatusTag(s: string): '' | 'danger' | 'warning' | 'success' | 'info' {
  if (s === 'OPEN') return 'danger'
  if (s === 'INVESTIGATING') return 'warning'
  if (s === 'RESOLVED') return 'success'
  if (s === 'CLOSED') return 'info'
  return ''
}
function diagStatusTag(s: string | null): '' | 'danger' | 'warning' | 'success' | 'info' {
  if (s === 'SUCCESS') return 'success'
  if (s === 'FAILED') return 'danger'
  if (s === 'RUNNING' || s === 'PENDING') return 'warning'
  return 'info'
}
function fmt(t?: string | null): string {
  if (!t) return '—'
  return t.replace('T', ' ').slice(0, 19)
}

onMounted(() => {
  loadAlerts()
})
</script>

<style scoped>
.tab-toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}
.error-banner {
  margin-bottom: 12px;
}
.pagination-bar {
  display: flex;
  justify-content: flex-end;
  padding-top: 12px;
}
.muted {
  color: #9ca3af;
}
.note {
  font-size: 13px;
  line-height: 1.7;
  margin-top: 12px;
}
</style>
