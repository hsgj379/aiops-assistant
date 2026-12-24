<template>
  <div>
    <div class="section-card">
      <el-form :model="form" label-width="90px" inline>
        <el-form-item label="检索问题" style="width:100%">
          <el-input v-model="form.query" type="textarea" :rows="2" placeholder="输入自然语言问题，从你的知识库中检索相关片段" maxlength="2000" show-word-limit @keyup.enter.ctrl="onSearch" />
        </el-form-item>
        <el-form-item label="知识库">
          <el-select v-model="form.knowledgeIds" multiple collapse-tags collapse-tags-tooltip placeholder="不选则检索最近活动知识库" style="width:360px" :loading="kbLoading">
            <el-option v-for="kb in kbOptions" :key="kb.id" :label="kb.title" :value="kb.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="TopK">
          <el-slider v-model="form.topK" :min="1" :max="10" style="width:200px" show-input :show-input-controls="false" />
          <span class="muted" style="margin-left:8px">后端上限 10</span>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :icon="Search" :loading="loading" @click="onSearch">检索</el-button>
          <el-button @click="onReset">重置</el-button>
        </el-form-item>
      </el-form>
    </div>

    <el-alert
      v-if="loadError"
      type="error"
      :closable="false"
      :title="loadError"
      class="error-banner"
    >
      <template #default>
        <el-button size="small" type="primary" @click="onSearch">重试</el-button>
      </template>
    </el-alert>

    <div class="section-card">
      <div class="section-title">检索结果（{{ result?.total ?? 0 }} 条）</div>

      <el-empty v-if="!loading && searched && (!result || result.total === 0)" description="未检索到相关片段" :image-size="90" />

      <div v-for="src in result?.sources ?? []" :key="`${src.knowledgeId}-${src.chunkId}`" class="source-item">
        <div class="flex-between">
          <div class="gap-8">
            <el-icon color="#3b82f6"><Document /></el-icon>
            <strong>{{ src.title }}</strong>
            <el-tag size="small" type="info">chunk #{{ src.chunkIndex }}</el-tag>
            <span v-if="src.heading" class="muted">{{ src.heading }}</span>
          </div>
          <div class="gap-8">
            <span class="muted">相关度</span>
            <el-tag :type="scoreType(src.score)" size="small">{{ src.score.toFixed(4) }}</el-tag>
            <el-button text type="primary" @click="viewChunk(src)">查看完整分块</el-button>
          </div>
        </div>
        <div class="snippet">{{ src.snippet }}</div>
      </div>
    </div>

    <el-drawer v-model="drawer" title="完整分块内容（来自后端 /chunks 接口）" size="50%">
      <template v-if="activeChunk">
        <el-descriptions :column="2" border size="small" style="margin-bottom:12px">
          <el-descriptions-item label="知识库">{{ activeTitle }}</el-descriptions-item>
          <el-descriptions-item label="chunkIndex">{{ activeChunk.chunkIndex }}</el-descriptions-item>
          <el-descriptions-item label="revision">{{ activeChunk.revision }}</el-descriptions-item>
          <el-descriptions-item label="vectorStatus">{{ activeChunk.vectorStatus }}</el-descriptions-item>
        </el-descriptions>
        <MarkdownPreview :content="activeChunk.content" />
      </template>
      <el-empty v-else description="未找到对应分块（可能尚未完成索引）" :image-size="80" />
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Document, Search } from '@element-plus/icons-vue'
import { listChunks, listKnowledgeBases, searchKnowledge } from '@/api/knowledge'
import type { KnowledgeBase, KnowledgeChunk, KnowledgeSearchResult, KnowledgeSource } from '@/types/api'
import MarkdownPreview from '@/components/common/MarkdownPreview.vue'

const form = reactive({ query: '', knowledgeIds: [] as number[], topK: 5 })
const loading = ref(false)
const searched = ref(false)
const loadError = ref('')
const result = ref<KnowledgeSearchResult | null>(null)

const kbLoading = ref(false)
const kbOptions = ref<KnowledgeBase[]>([])

const drawer = ref(false)
const activeChunk = ref<KnowledgeChunk | null>(null)
const activeTitle = ref('')

async function loadKbOptions() {
  kbLoading.value = true
  try {
    const res = await listKnowledgeBases(1, 100)
    kbOptions.value = res.items
  } catch (e) {
    ElMessage.error((e as Error).message || '加载知识库列表失败')
  } finally {
    kbLoading.value = false
  }
}

async function onSearch() {
  if (!form.query.trim()) {
    ElMessage.warning('请输入检索问题')
    return
  }
  if (form.knowledgeIds.length > 5) {
    ElMessage.warning('单次最多选择 5 个知识库')
    return
  }
  loading.value = true
  searched.value = true
  loadError.value = ''
  try {
    result.value = await searchKnowledge({
      query: form.query.trim(),
      knowledgeIds: form.knowledgeIds.length ? form.knowledgeIds : undefined,
      topK: form.topK
    })
  } catch (e) {
    const err = e as Error
    loadError.value = err.message || '检索失败'
    ElMessage.error(loadError.value)
    result.value = null
  } finally {
    loading.value = false
  }
}

function onReset() {
  form.query = ''
  form.knowledgeIds = []
  form.topK = 5
  result.value = null
  searched.value = false
}

async function viewChunk(src: KnowledgeSource) {
  activeTitle.value = src.title
  activeChunk.value = null
  drawer.value = true
  try {
    const chunks = await listChunks(src.knowledgeId)
    activeChunk.value = chunks.find((c) => c.chunkIndex === src.chunkIndex) || null
    if (!activeChunk.value) {
      ElMessage.info('未找到对应分块，可能尚未完成索引或已被清理')
    }
  } catch (e) {
    ElMessage.error((e as Error).message || '加载分块失败')
  }
}

function scoreType(s: number): 'success' | 'warning' | 'info' {
  if (s >= 0.7) return 'success'
  if (s >= 0.4) return 'warning'
  return 'info'
}

onMounted(loadKbOptions)
</script>

<style scoped>
.error-banner {
  margin-bottom: 16px;
}
.source-item {
  border: 1px solid #e5e7eb;
  border-radius: 8px;
  padding: 12px 14px;
  margin-bottom: 10px;
  background: #fff;
}
.snippet {
  margin-top: 8px;
  font-size: 13px;
  line-height: 1.6;
  color: #374151;
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
