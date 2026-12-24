<template>
  <div class="chat-layout">
    <div class="chat-main">
      <div class="section-card chat-header">
        <div class="flex-between">
          <div>
            <span class="section-title" style="margin:0">AI 智能诊断对话</span>
            <span class="muted" style="margin-left:10px">每次请求独立发送，后端不保留历史上下文</span>
          </div>
          <el-button text @click="messages = []"><el-icon><Delete /></el-icon> 清空</el-button>
        </div>
      </div>

      <div class="messages" ref="messagesRef">
        <el-empty v-if="messages.length === 0" description="输入问题开始对话，可开启 RAG 引用知识库" :image-size="90" />
        <div v-for="(m, i) in messages" :key="i" class="msg-row" :class="m.role">
          <div class="bubble">
            <div v-if="m.role === 'user'" class="msg-text">{{ m.content }}</div>
            <template v-else>
              <MarkdownPreview :content="m.content" />
              <div v-if="m.ragUsed !== undefined" class="rag-meta">
                <el-tag size="small" :type="m.ragUsed ? 'success' : 'info'">{{ m.ragUsed ? 'RAG 已引用' : '未使用 RAG' }}</el-tag>
                <el-tag v-if="m.ragDegraded" size="small" type="warning">RAG 异常降级</el-tag>
                <span v-if="m.ragDegraded" class="muted" style="color:#b45309">{{ m.ragMessage }}</span>
                <span v-else-if="m.ragUsed && (!m.sources || m.sources.length === 0)" class="muted">已启用 RAG，但未检索到相关知识</span>
              </div>
              <div v-if="m.sources && m.sources.length" class="sources">
                <div class="muted" style="margin-bottom:6px">引用知识来源（{{ m.sources.length }}）：</div>
                <div v-for="(s, j) in m.sources" :key="j" class="source-line">
                  <el-icon color="#3b82f6"><Document /></el-icon>
                  <strong>{{ s.title }}</strong>
                  <el-tag size="small" type="info">chunk #{{ s.chunkIndex }}</el-tag>
                  <span class="muted">score {{ s.score.toFixed(4) }}</span>
                  <span class="snippet">{{ s.snippet }}</span>
                </div>
              </div>
              <div v-if="m.error" style="color:#b91c1c;margin-top:6px">
                <div>{{ m.error }}</div>
                <el-button size="small" type="primary" plain style="margin-top:6px" @click="retrySend(m)">重试</el-button>
              </div>
            </template>
          </div>
        </div>
        <div v-if="sending" class="msg-row ai">
          <div class="bubble"><el-icon class="is-loading"><Loading /></el-icon> 正在生成...</div>
        </div>
      </div>

      <div class="composer section-card">
        <el-input v-model="question" type="textarea" :rows="2" placeholder="输入问题，Ctrl+Enter 发送" maxlength="2000" @keydown.ctrl.enter="send()" />
        <div class="flex-between" style="margin-top:8px">
          <span class="muted">{{ question.length }} / 2000</span>
          <el-button type="primary" :icon="Promotion" :loading="sending" @click="send()">发送</el-button>
        </div>
      </div>
    </div>

    <div class="chat-side">
      <div class="section-card">
        <div class="section-title">RAG 设置</div>
        <el-form label-position="top">
          <el-form-item label="启用 RAG 增强">
            <el-switch v-model="useRag" />
            <span class="muted" style="margin-left:8px">开启后从知识库检索相关片段辅助回答</span>
          </el-form-item>
          <el-form-item v-if="useRag" label="指定知识库（不选则检索最近活动库）">
            <el-select v-model="knowledgeIds" multiple collapse-tags collapse-tags-tooltip placeholder="选择知识库" style="width:100%" :loading="kbLoading">
              <el-option v-for="kb in kbOptions" :key="kb.id" :label="kb.title" :value="kb.id" />
            </el-select>
            <div class="muted" style="margin-top:4px">单次最多 5 个知识库</div>
          </el-form-item>
        </el-form>
      </div>
      <div class="section-card">
        <div class="section-title">说明</div>
        <ul class="muted" style="line-height:1.9;padding-left:18px;margin:0">
          <li>后端接口：POST /api/ai/chat</li>
          <li>每次请求独立，无多轮上下文持久化</li>
          <li>RAG 异常时自动降级为普通 AI，并标记 ragDegraded</li>
          <li>引用来源仅展示实际进入 Prompt 的真实片段</li>
        </ul>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { nextTick, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Delete, Document, Loading, Promotion } from '@element-plus/icons-vue'
import { chat } from '@/api/ai'
import { listKnowledgeBases } from '@/api/knowledge'
import type { KnowledgeBase, KnowledgeSource } from '@/types/api'
import MarkdownPreview from '@/components/common/MarkdownPreview.vue'

interface ChatMessage {
  role: 'user' | 'ai'
  content: string
  ragUsed?: boolean
  ragDegraded?: boolean
  ragMessage?: string | null
  sources?: KnowledgeSource[]
  error?: string
  /** 失败时保留原始问题，供「重试」直接重发，无需用户重新输入 */
  question?: string
}

const question = ref('')
const useRag = ref(false)
const knowledgeIds = ref<number[]>([])
const sending = ref(false)
const messages = ref<ChatMessage[]>([])
const messagesRef = ref<HTMLElement>()

const kbLoading = ref(false)
const kbOptions = ref<KnowledgeBase[]>([])

async function loadKbOptions() {
  kbLoading.value = true
  try {
    const res = await listKnowledgeBases(1, 100)
    kbOptions.value = res.items
  } catch {
    // 知识库列表加载失败不阻断对话
  } finally {
    kbLoading.value = false
  }
}

async function send(preset?: string | Event) {
  // 只接受字符串（重试传入的历史问题）；DOM 事件等非字符串参数一律按"发送当前输入"处理，
  // 否则事件对象上调用 .trim() 会抛 TypeError，表现为"点发送没反应"（2026-12-24 真实点击实测）
  const presetText = typeof preset === 'string' ? preset : undefined
  const q = (presetText ?? question.value).trim()
  if (!q) {
    ElMessage.warning('请输入问题')
    return
  }
  if (knowledgeIds.value.length > 5) {
    ElMessage.warning('单次最多指定 5 个知识库')
    return
  }
  // 主动发送才追加用户气泡；重试沿用上一条问题，不重复追加
  if (!presetText) {
    messages.value.push({ role: 'user', content: q })
    question.value = ''
  }
  sending.value = true
  await scrollBottom()
  try {
    const res = await chat({
      question: q,
      useRag: useRag.value,
      knowledgeIds: useRag.value && knowledgeIds.value.length ? knowledgeIds.value : undefined
    })
    messages.value.push({
      role: 'ai',
      content: res.answer,
      ragUsed: res.ragUsed,
      ragDegraded: res.ragDegraded,
      ragMessage: res.ragMessage,
      sources: res.sources
    })
  } catch (e) {
    messages.value.push({ role: 'ai', content: '', error: (e as Error).message || '请求失败', question: q })
  } finally {
    sending.value = false
    await scrollBottom()
  }
}

function retrySend(m: ChatMessage) {
  if (m.question) void send(m.question)
}

async function scrollBottom() {
  await nextTick()
  if (messagesRef.value) {
    messagesRef.value.scrollTop = messagesRef.value.scrollHeight
  }
}

onMounted(loadKbOptions)
</script>

<style scoped>
.chat-layout {
  display: grid;
  grid-template-columns: 1fr 300px;
  gap: 16px;
  height: calc(100vh - 140px);
}
.chat-main {
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.chat-header {
  margin-bottom: 12px;
}
.messages {
  flex: 1;
  overflow-y: auto;
  padding: 8px 4px;
}
.msg-row {
  display: flex;
  margin-bottom: 14px;
}
.msg-row.user {
  justify-content: flex-end;
}
.msg-row.ai {
  justify-content: flex-start;
}
.bubble {
  max-width: 80%;
  padding: 10px 14px;
  border-radius: 10px;
  border: 1px solid #e5e7eb;
}
.msg-row.user .bubble {
  background: #3b82f6;
  color: #fff;
  border-color: #3b82f6;
}
.msg-row.ai .bubble {
  background: #fff;
}
.msg-text {
  white-space: pre-wrap;
  word-break: break-word;
}
.rag-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px dashed #e5e7eb;
  flex-wrap: wrap;
}
.sources {
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px dashed #e5e7eb;
}
.source-line {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  margin-bottom: 4px;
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
.composer {
  margin-top: 12px;
}
.chat-side {
  overflow-y: auto;
}
</style>
