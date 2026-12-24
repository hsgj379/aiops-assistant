<template>
  <div class="diag-layout">
    <div class="diag-form section-card">
      <div class="section-title">故障信息录入</div>
      <el-form :model="form" label-position="top" @submit.prevent>
        <el-form-item label="服务名称" required>
          <el-input v-model="form.serviceName" placeholder="如 order-service" maxlength="128" />
        </el-form-item>
        <el-form-item label="告警标题" required>
          <el-input v-model="form.alertTitle" placeholder="简要描述告警" maxlength="256" />
        </el-form-item>
        <el-form-item label="严重程度">
          <el-select v-model="form.alertLevel" placeholder="选择严重程度" clearable style="width:100%">
            <el-option label="P0 - 致命" value="P0" />
            <el-option label="P1 - 严重" value="P1" />
            <el-option label="P2 - 警告" value="P2" />
            <el-option label="P3 - 提示" value="P3" />
          </el-select>
        </el-form-item>
        <el-form-item label="环境">
          <el-input v-model="form.environment" placeholder="如 prod / staging" maxlength="64" />
        </el-form-item>
        <el-form-item label="故障描述">
          <el-input v-model="form.alertDescription" type="textarea" :rows="3" placeholder="现象、影响范围、发生时间" maxlength="2000" show-word-limit />
        </el-form-item>
        <el-form-item label="相关日志">
          <el-input v-model="form.logs" type="textarea" :rows="4" placeholder="粘贴关键日志" maxlength="8000" show-word-limit />
        </el-form-item>
        <el-form-item label="指标信息">
          <el-input v-model="form.metrics" type="textarea" :rows="3" placeholder="CPU/内存/延迟/QPS 等" maxlength="4000" show-word-limit />
        </el-form-item>

        <el-divider content-position="left">RAG 增强</el-divider>
        <el-form-item label="启用知识库引用">
          <el-switch v-model="useRag" />
        </el-form-item>
        <el-form-item v-if="useRag" label="指定知识库">
          <el-select v-model="knowledgeIds" multiple collapse-tags collapse-tags-tooltip placeholder="不选则检索最近活动库" style="width:100%" :loading="kbLoading">
            <el-option v-for="kb in kbOptions" :key="kb.id" :label="kb.title" :value="kb.id" />
          </el-select>
        </el-form-item>

        <el-button type="primary" :loading="loading" style="width:100%" @click="onDiagnose">开始诊断</el-button>
      </el-form>
    </div>

    <div class="diag-result">
      <!-- 错误态优先于初始空态：loadError 非空时即使 result 为 null、loading=false 也不显示空态提示 -->
      <div v-if="loadError" class="section-card">
        <el-result icon="error" title="诊断失败" :sub-title="loadError">
          <template #extra>
            <el-button type="primary" :loading="loading" @click="onDiagnose">重新诊断</el-button>
          </template>
        </el-result>
      </div>
      <div v-else-if="!result && !loading" class="section-card center-block">
        <el-empty description="填写左侧故障信息后点击「开始诊断」" :image-size="100" />
      </div>
      <div v-else v-loading="loading">
        <div class="section-card">
          <div class="flex-between diag-head" style="align-items:flex-start">
            <div class="diag-head-main">
              <div class="muted" style="margin-bottom:6px">故障摘要</div>
              <h2 style="margin:0;font-size:18px;line-height:1.5">{{ result?.summary || '—' }}</h2>
            </div>
            <div class="gap-8 diag-head-tags" style="flex-wrap:wrap;justify-content:flex-end">
              <el-tag v-if="result?.severity" :type="severityType(result.severity)" size="large" effect="dark">{{ result.severity }}</el-tag>
              <el-tag v-if="result?.ragUsed !== undefined" :type="result.ragUsed ? 'success' : 'info'" size="small">{{ result.ragUsed ? 'RAG 已引用' : '未使用 RAG' }}</el-tag>
              <el-tag v-if="result?.ragDegraded" type="warning" size="small">异常降级</el-tag>
            </div>
          </div>
          <div v-if="result?.ragDegraded" class="muted" style="color:#b45309;margin-top:8px">{{ result.ragMessage }}</div>
        </div>

        <div class="section-card">
          <div class="section-title">置信度</div>
          <div class="flex-between">
            <el-progress :percentage="confidencePct" :color="confColor" :stroke-width="14" style="flex:1;margin-right:16px" />
            <div class="muted">{{ result?.confidenceNote || '' }}</div>
          </div>
        </div>

        <el-row :gutter="16">
          <el-col :span="12">
            <div class="section-card">
              <div class="section-title">可能原因</div>
              <ol class="diag-list">
                <li v-for="(c, i) in result?.possibleCauses ?? []" :key="i">{{ c }}</li>
              </ol>
              <el-empty v-if="!result?.possibleCauses?.length" description="无" :image-size="50" />
            </div>
          </el-col>
          <el-col :span="12">
            <div class="section-card">
              <div class="section-title">证据</div>
              <ul class="diag-list">
                <li v-for="(e, i) in result?.evidence ?? []" :key="i">{{ e }}</li>
              </ul>
              <el-empty v-if="!result?.evidence?.length" description="无" :image-size="50" />
            </div>
          </el-col>
        </el-row>

        <div class="section-card">
          <div class="section-title">排查步骤</div>
          <el-timeline>
            <el-timeline-item v-for="(s, i) in result?.troubleshootingSteps ?? []" :key="i" :timestamp="`步骤 ${i + 1}`" placement="top">
              {{ s }}
            </el-timeline-item>
          </el-timeline>
          <el-empty v-if="!result?.troubleshootingSteps?.length" description="无" :image-size="50" />
        </div>

        <div class="section-card">
          <div class="section-title">处理建议</div>
          <ul class="diag-list">
            <li v-for="(r, i) in result?.recommendations ?? []" :key="i">{{ r }}</li>
          </ul>
          <el-empty v-if="!result?.recommendations?.length" description="无" :image-size="50" />
        </div>

        <div v-if="result?.sources?.length" class="section-card">
          <div class="section-title">引用知识来源（{{ result.sources.length }}）</div>
          <div v-for="(s, i) in result.sources" :key="i" class="source-line">
            <el-icon color="#3b82f6"><Document /></el-icon>
            <strong>{{ s.title }}</strong>
            <el-tag size="small" type="info">chunk #{{ s.chunkIndex }}</el-tag>
            <span class="muted">score {{ s.score.toFixed(4) }}</span>
            <span class="snippet">{{ s.snippet }}</span>
          </div>
        </div>

        <div class="muted" style="text-align:right">模型：{{ result?.model }}　耗时：{{ result?.elapsedMs }}ms</div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Document } from '@element-plus/icons-vue'
import { diagnose } from '@/api/ai'
import { listKnowledgeBases } from '@/api/knowledge'
import type { AiDiagnoseResult, KnowledgeBase } from '@/types/api'

const form = reactive({
  serviceName: '',
  alertTitle: '',
  alertLevel: '',
  alertDescription: '',
  logs: '',
  metrics: '',
  environment: ''
})
const useRag = ref(false)
const knowledgeIds = ref<number[]>([])
const loading = ref(false)
const result = ref<AiDiagnoseResult | null>(null)
const loadError = ref('')

const kbLoading = ref(false)
const kbOptions = ref<KnowledgeBase[]>([])

const confidencePct = computed(() => {
  const c = result.value?.confidence
  if (c == null) return 0
  // 后端置信度可能为 0-1 或 0-100，做兼容
  return c <= 1 ? Math.round(c * 100) : Math.round(c)
})
const confColor = computed(() => (confidencePct.value >= 70 ? '#22c55e' : confidencePct.value >= 40 ? '#f59e0b' : '#ef4444'))

async function loadKbOptions() {
  kbLoading.value = true
  try {
    const res = await listKnowledgeBases(1, 100)
    kbOptions.value = res.items
  } catch {
    // 不阻断诊断
  } finally {
    kbLoading.value = false
  }
}

async function onDiagnose() {
  if (!form.serviceName.trim() || !form.alertTitle.trim()) {
    ElMessage.warning('请填写服务名称与告警标题')
    return
  }
  if (knowledgeIds.value.length > 5) {
    ElMessage.warning('单次最多指定 5 个知识库')
    return
  }
  loading.value = true
  loadError.value = ''
  result.value = null
  try {
    result.value = await diagnose({
      serviceName: form.serviceName.trim(),
      alertTitle: form.alertTitle.trim(),
      alertLevel: form.alertLevel || undefined,
      alertDescription: form.alertDescription || undefined,
      logs: form.logs || undefined,
      metrics: form.metrics || undefined,
      environment: form.environment || undefined,
      useRag: useRag.value,
      knowledgeIds: useRag.value && knowledgeIds.value.length ? knowledgeIds.value : undefined
    })
  } catch (e) {
    const msg = (e as Error).message || '诊断失败'
    loadError.value = msg
    ElMessage.error(msg)
  } finally {
    loading.value = false
  }
}

/**
 * 严重度 → 标签颜色。
 *
 * 后端约定只返回 CRITICAL / HIGH / MEDIUM / LOW / UNKNOWN（见 AiServiceImpl.ALLOWED_SEVERITIES），
 * 这里按枚举精确匹配。曾经的实现用 t.includes('P0'|'高'|'低') 这类包含式判断，全大写英文枚举
 * 一个都匹配不上，导致 LOW / MEDIUM / UNKNOWN 全部落到默认的 warning 橙色，和 HIGH 一个色。
 */
function severityType(s: string): 'danger' | 'warning' | 'info' | 'success' | '' {
  const t = (s || '').trim().toUpperCase()
  switch (t) {
    case 'CRITICAL':
      return 'danger'
    case 'HIGH':
      return 'warning'
    case 'MEDIUM':
      return ''
    case 'LOW':
      return 'success'
    case 'UNKNOWN':
      return 'info'
    default:
      // 兼容历史 / 第三方来源的非枚举写法
      if (t.includes('CRIT') || t.includes('致命')) return 'danger'
      if (t.includes('HIGH') || t.includes('ERROR')) return 'warning'
      if (t.includes('LOW') || t.includes('INFO')) return 'success'
      return 'info'
  }
}

onMounted(loadKbOptions)
</script>

<style scoped>
.diag-layout {
  display: grid;
  /* 子项 min-width 默认 auto，1fr 会被摘要长文本撑宽顶破视口；minmax(0,...) 允许列收缩 */
  grid-template-columns: 340px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}
.diag-form {
  position: sticky;
  top: 0;
  max-height: calc(100vh - 140px);
  overflow-y: auto;
  min-width: 0;
}
.diag-result {
  min-width: 0;
}
/* 顶部摘要 + 徽标：摘要列必须可收缩，否则 CRITICAL / RAG 徽标被挤出可视区 */
.diag-head {
  gap: 12px;
}
.diag-head-main {
  min-width: 0;
  flex: 1 1 auto;
}
.diag-head-main h2 {
  overflow-wrap: anywhere;
  word-break: break-word;
}
.diag-head-tags {
  flex: 0 0 auto;
}
/* 两列栅格（可能原因 / 证据）也要允许收缩，长英文/URL 不撑破列 */
.diag-result :deep(.el-col) {
  min-width: 0;
}
.center-block {
  min-height: 300px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.diag-list {
  margin: 0;
  padding-left: 20px;
  line-height: 1.9;
  overflow-wrap: anywhere;
  word-break: break-word;
}
.source-line {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  margin-bottom: 6px;
  flex-wrap: wrap;
}
.source-line .snippet {
  color: #6b7280;
  flex: 1;
  min-width: 200px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
/* 窄屏降为单列：表单在上、结果在下，避免两列互相挤压 */
@media (max-width: 1200px) {
  .diag-layout {
    grid-template-columns: minmax(0, 1fr);
  }
  .diag-form {
    position: static;
    max-height: none;
  }
}
</style>
