<template>
  <el-tag :type="tagType" size="small" effect="light">{{ label }}</el-tag>
</template>

<script setup lang="ts">
import { computed } from 'vue'

const props = defineProps<{ status?: string | null }>()

const mapping: Record<string, { label: string; type: 'success' | 'warning' | 'info' | 'danger' | 'primary' }> = {
  INDEXED: { label: '已索引', type: 'success' },
  INDEXING: { label: '索引中', type: 'primary' },
  PENDING: { label: '待索引', type: 'info' },
  FAILED: { label: '索引失败', type: 'danger' },
  DELETING: { label: '删除中', type: 'warning' }
}

const current = computed(() => (props.status ? mapping[props.status] : undefined))
const label = computed(() => current.value?.label || (props.status || '未知'))
const tagType = computed(() => current.value?.type || 'info')
</script>
