<template>
  <div v-loading="loading">
    <div v-if="loadError" class="section-card">
      <el-result icon="warning" :title="loadError" sub-title="该知识库不存在或无权访问">
        <template #extra>
          <el-button type="primary" :loading="refreshing" @click="refreshAll">重试</el-button>
          <el-button @click="$router.push('/knowledge')">返回知识库列表</el-button>
        </template>
      </el-result>
    </div>

    <!-- 首屏数据未就绪不渲染，避免「修订 0 / 字数 0」空态闪现 -->
    <template v-else-if="loaded">
      <!-- 头部信息 -->
      <div class="section-card">
        <div class="flex-between">
          <div>
            <div class="gap-8" style="margin-bottom:6px">
              <el-button text @click="$router.push('/knowledge')"><el-icon><ArrowLeft /></el-icon> 返回</el-button>
              <h2 style="margin:0;font-size:18px">{{ detail?.title }}</h2>
            </div>
            <div class="muted">
              <span v-if="detail?.category">分类：{{ detail.category }}　</span>
              <span>修订号：{{ indexStatus?.activeRevision ?? 0 }}</span>
            </div>
          </div>
          <div class="gap-8">
            <IndexStatusTag :status="indexStatus?.indexStatus" />
            <el-button :icon="Refresh" @click="refreshAll" :loading="refreshing">刷新</el-button>
            <el-button type="primary" :icon="MagicStick" @click="onReindex" :loading="indexing">重新索引</el-button>
            <el-button :icon="Edit" @click="openEdit">编辑信息</el-button>
          </div>
        </div>
        <p v-if="detail?.description" class="muted" style="margin:10px 0 0">{{ detail.description }}</p>
      </div>

      <!-- 索引任务状态 -->
      <div class="section-card">
        <div class="section-title">索引任务状态</div>
        <el-descriptions :column="3" border size="small">
          <el-descriptions-item label="任务 ID">{{ indexStatus?.taskId ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="任务状态">{{ indexStatus?.status ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="阶段">{{ indexStatus?.stage ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="索引状态">
            <IndexStatusTag :status="indexStatus?.indexStatus" />
          </el-descriptions-item>
          <el-descriptions-item label="当前激活修订">{{ indexStatus?.activeRevision ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="重试">{{ indexStatus?.attempts ?? 0 }} / {{ indexStatus?.maxAttempts ?? 0 }}</el-descriptions-item>
          <el-descriptions-item label="最后索引时间">{{ formatTime(indexStatus?.indexedAt) }}</el-descriptions-item>
          <el-descriptions-item label="失败原因" :span="2">
            <span v-if="indexStatus?.errorMessage" style="color:#b91c1c">{{ indexStatus.errorMessage }}</span>
            <span v-else class="muted">无</span>
          </el-descriptions-item>
        </el-descriptions>
      </div>

      <!-- Markdown 编辑与预览 -->
      <div class="section-card">
        <div class="flex-between" style="margin-bottom:10px">
          <span class="section-title">Markdown 正文</span>
          <div class="gap-8">
            <span class="muted">字数：{{ content.length }}</span>
            <el-button :icon="Delete" @click="onClearContent">清空正文</el-button>
            <el-button type="primary" :icon="Check" :loading="saving" @click="onSaveContent">保存正文</el-button>
          </div>
        </div>
        <el-row :gutter="12">
          <el-col :span="12">
            <el-input v-model="content" type="textarea" :rows="18" placeholder="在此输入 Markdown 正文" maxlength="100000" />
          </el-col>
          <el-col :span="12">
            <div class="preview-pane">
              <MarkdownPreview :content="content" />
            </div>
          </el-col>
        </el-row>
        <div class="muted" style="margin-top:6px">保存后后端将自动创建索引任务；分块与向量由后端真实生成，下方展示的是后端返回的真实分块。</div>
      </div>

      <!-- 分块信息 -->
      <div class="section-card">
        <div class="flex-between" style="margin-bottom:10px">
          <span class="section-title">文档分块（{{ chunks.length }} 块）</span>
          <span class="muted">数据来源：GET /api/kb/{id}/chunks</span>
        </div>
        <el-table v-if="chunks.length" :data="chunks" size="small" max-height="420">
          <el-table-column label="序号" width="70">
            <template #default="{ row }">{{ row.chunkIndex }}</template>
          </el-table-column>
          <el-table-column label="修订" width="90" prop="revision" />
          <el-table-column label="向量状态" width="110">
            <template #default="{ row }">
              <el-tag :type="vectorStatusType(row.vectorStatus)" size="small">{{ row.vectorStatus }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="标题路径" width="160" show-overflow-tooltip>
            <template #default="{ row }">{{ row.heading || '—' }}</template>
          </el-table-column>
          <el-table-column label="字符数" width="90" prop="charCount" />
          <el-table-column label="内容摘要" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">{{ row.content }}</template>
          </el-table-column>
          <el-table-column label="操作" width="90" fixed="right">
            <template #default="{ row }">
              <el-button text type="primary" @click="viewChunk(row)">查看</el-button>
            </template>
          </el-table-column>
        </el-table>
        <el-empty v-else description="暂无分块：保存正文并触发索引后生成分块" :image-size="80" />
      </div>
    </template>

    <!-- 分块详情抽屉 -->
    <el-drawer v-model="chunkDrawer" title="分块内容" size="50%">
      <template v-if="activeChunk">
        <el-descriptions :column="2" border size="small" style="margin-bottom:12px">
          <el-descriptions-item label="chunkId">{{ activeChunk.id }}</el-descriptions-item>
          <el-descriptions-item label="chunkIndex">{{ activeChunk.chunkIndex }}</el-descriptions-item>
          <el-descriptions-item label="revision">{{ activeChunk.revision }}</el-descriptions-item>
          <el-descriptions-item label="vectorStatus">{{ activeChunk.vectorStatus }}</el-descriptions-item>
          <el-descriptions-item label="heading" :span="2">{{ activeChunk.heading || '—' }}</el-descriptions-item>
          <el-descriptions-item label="vectorId" :span="2">{{ activeChunk.vectorId }}</el-descriptions-item>
          <el-descriptions-item label="lastError" :span="2">{{ activeChunk.lastError || '—' }}</el-descriptions-item>
        </el-descriptions>
        <MarkdownPreview :content="activeChunk.content" />
      </template>
    </el-drawer>

    <KnowledgeFormDialog v-model="editDialogVisible" :editing="detail" @saved="onInfoSaved" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowLeft, Check, Delete, Edit, MagicStick, Refresh } from '@element-plus/icons-vue'
import {
  getIndexStatus,
  getKnowledgeBase,
  listChunks,
  reindex,
  updateKnowledgeContent
} from '@/api/knowledge'
import type { KnowledgeBaseDetail, KnowledgeChunk, KnowledgeIndexStatus } from '@/types/api'
import IndexStatusTag from '@/components/common/IndexStatusTag.vue'
import MarkdownPreview from '@/components/common/MarkdownPreview.vue'
import KnowledgeFormDialog from '@/components/knowledge/KnowledgeFormDialog.vue'

const props = defineProps<{ id: string }>()

// 首屏即加载态，loaded 在首屏数据就绪后才置 true，避免「修订 0 / 字数 0」闪现
const loading = ref(true)
const loaded = ref(false)
const refreshing = ref(false)
const saving = ref(false)
const indexing = ref(false)
const loadError = ref('')

const detail = ref<KnowledgeBaseDetail | null>(null)
const content = ref('')
const indexStatus = ref<KnowledgeIndexStatus | null>(null)
const chunks = ref<KnowledgeChunk[]>([])

const chunkDrawer = ref(false)
const activeChunk = ref<KnowledgeChunk | null>(null)
const editDialogVisible = ref(false)

const kbId = computed(() => Number(props.id))

const inProgress = computed(() => {
  const s = indexStatus.value?.indexStatus
  const t = indexStatus.value?.status
  return s === 'PENDING' || s === 'INDEXING' || t === 'PENDING' || t === 'RUNNING'
})

let timer: ReturnType<typeof setInterval> | null = null
let pollCount = 0
const MAX_POLL_COUNT = 40 // 40 × 3s = 120s，超过后前端停止轮询但不修改后端任务状态

function startPolling() {
  stopPolling()
  pollCount = 0
  timer = setInterval(() => {
    pollCount++
    if (pollCount > MAX_POLL_COUNT) {
      stopPolling()
      ElMessage.info('索引耗时较长，已停止自动刷新。任务可能仍在后台执行，稍后手动刷新查看结果')
      return
    }
    if (inProgress.value) {
      refreshIndex()
    } else {
      stopPolling()
    }
  }, 3000)
}
function stopPolling() {
  if (timer) {
    clearInterval(timer)
    timer = null
  }
}

async function loadDetail() {
  loading.value = true
  loadError.value = ''
  try {
    detail.value = await getKnowledgeBase(kbId.value)
    content.value = detail.value.content || ''
    loaded.value = true
  } catch (e) {
    loadError.value = (e as Error).message || '加载失败'
    detail.value = null
  } finally {
    loading.value = false
  }
}

async function refreshIndex() {
  try {
    indexStatus.value = await getIndexStatus(kbId.value)
    // 分块数量随索引进度变化，一并刷新
    chunks.value = await listChunks(kbId.value)
  } catch (e) {
    // 轮询失败不打断页面，仅静默
    console.warn('刷新索引状态失败', (e as Error).message)
  }
}

async function refreshAll() {
  refreshing.value = true
  try {
    await Promise.all([loadDetail(), refreshIndex()])
  } finally {
    refreshing.value = false
  }
}

async function onSaveContent() {
  saving.value = true
  try {
    const res = await updateKnowledgeContent(kbId.value, content.value)
    content.value = res.content
    ElMessage.success('正文已保存，已触发索引')
    // 保存后立即刷新索引状态，并启动轮询等待完成
    await refreshIndex()
    startPolling()
  } catch (e) {
    ElMessage.error((e as Error).message || '保存失败')
  } finally {
    saving.value = false
  }
}

async function onClearContent() {
  try {
    await ElMessageBox.confirm('确定清空正文吗？清空后已索引的分块将被清理。', '清空确认', {
      confirmButtonText: '清空',
      cancelButtonText: '取消',
      type: 'warning'
    })
  } catch {
    return
  }
  content.value = ''
  await onSaveContent()
}

async function onReindex() {
  indexing.value = true
  try {
    indexStatus.value = await reindex(kbId.value)
    ElMessage.success('已触发重新索引')
    startPolling()
  } catch (e) {
    ElMessage.error((e as Error).message || '触发索引失败')
  } finally {
    indexing.value = false
  }
}

function openEdit() {
  editDialogVisible.value = true
}

async function onInfoSaved(d: KnowledgeBaseDetail) {
  detail.value = d
  ElMessage.success('信息已更新')
}

function viewChunk(row: KnowledgeChunk) {
  activeChunk.value = row
  chunkDrawer.value = true
}

function vectorStatusType(s: string): 'success' | 'warning' | 'info' | 'danger' {
  if (s === 'INDEXED') return 'success'
  if (s === 'FAILED') return 'danger'
  if (s === 'DELETING') return 'warning'
  return 'info'
}

function formatTime(t?: string | null): string {
  if (!t) return '—'
  return t.replace('T', ' ').slice(0, 19)
}

// 进入进行中状态时启动轮询
watch(inProgress, (v) => {
  if (v) startPolling()
  else stopPolling()
})

onMounted(async () => {
  await loadDetail()
  if (!loadError.value) {
    await refreshIndex()
    if (inProgress.value) startPolling()
  }
})
onUnmounted(stopPolling)
</script>

<style scoped>
.preview-pane {
  border: 1px solid #e5e7eb;
  border-radius: 6px;
  padding: 12px;
  height: 418px;
  overflow-y: auto;
  background: #fafafa;
}
</style>
