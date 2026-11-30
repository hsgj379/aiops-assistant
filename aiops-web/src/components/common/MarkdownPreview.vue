<template>
  <div v-if="content" class="md-preview" v-html="rendered"></div>
  <div v-else class="muted">（暂无内容）</div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import MarkdownIt from 'markdown-it'

const props = defineProps<{ content: string }>()

// XSS 防护：html:false 会将用户输入中的 HTML 标签转义为纯文本，不解析执行；
// 不在此处启用任何 raw HTML，避免注入。
const md = new MarkdownIt({
  html: false,
  linkify: true,
  breaks: true
})

const rendered = computed(() => md.render(props.content || ''))
</script>
