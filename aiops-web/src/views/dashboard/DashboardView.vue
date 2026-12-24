<template>
  <div v-loading="loading">
    <el-alert
      v-if="loadError"
      type="error"
      :closable="false"
      :title="loadError"
      class="error-banner"
    >
      <template #default>
        <el-button size="small" type="primary" @click="load">重试</el-button>
      </template>
    </el-alert>

    <div class="stat-row">
      <el-card class="stat-card" shadow="hover">
        <div class="stat-icon" style="background:#dbeafe;color:#1d4ed8"><el-icon :size="24"><User /></el-icon></div>
        <div>
          <div class="stat-label">当前用户</div>
          <div class="stat-value">{{ auth.user?.username || '—' }}</div>
        </div>
      </el-card>
      <el-card class="stat-card" shadow="hover">
        <div class="stat-icon" style="background:#dcfce7;color:#15803d"><el-icon :size="24"><Document /></el-icon></div>
        <div>
          <div class="stat-label">知识库数量</div>
          <div class="stat-value">{{ stats?.knowledgeCount ?? 0 }}</div>
        </div>
      </el-card>
      <el-card class="stat-card" shadow="hover">
        <div class="stat-icon" style="background:#fef3c7;color:#b45309"><el-icon :size="24"><MagicStick /></el-icon></div>
        <div>
          <div class="stat-label">已索引</div>
          <div class="stat-value">{{ stats?.indexStatusCounts?.INDEXED ?? 0 }}</div>
        </div>
      </el-card>
      <el-card class="stat-card" shadow="hover">
        <div class="stat-icon" style="background:#fee2e2;color:#b91c1c"><el-icon :size="24"><CircleClose /></el-icon></div>
        <div>
          <div class="stat-label">索引失败</div>
          <div class="stat-value">{{ stats?.indexStatusCounts?.FAILED ?? 0 }}</div>
        </div>
      </el-card>
    </div>

    <el-row :gutter="16">
      <el-col :span="10">
        <el-card shadow="never">
          <template #header><div class="section-title">索引状态分布</div></template>
          <div ref="chartRef" class="chart-box"></div>
          <div v-if="!stats || stats.knowledgeCount === 0" class="muted center">暂无知识库，去<a class="link" @click="$router.push('/knowledge')">创建第一个知识库</a></div>
        </el-card>
      </el-col>
      <el-col :span="14">
        <el-card shadow="never">
          <template #header>
            <div class="flex-between">
              <span class="section-title">最近知识库</span>
              <el-button text type="primary" @click="$router.push('/knowledge')">查看全部</el-button>
            </div>
          </template>
          <el-table v-if="stats && stats.recentKnowledge.length" :data="stats.recentKnowledge" size="small" @row-click="goDetail" highlight-current-row>
            <el-table-column prop="title" label="标题" min-width="180" show-overflow-tooltip />
            <el-table-column label="索引状态" width="110">
              <template #default="{ row }"><IndexStatusTag :status="row.indexStatus" /></template>
            </el-table-column>
            <el-table-column label="修订" width="90">
              <template #default="{ row }">{{ row.activeRevision ?? '—' }}</template>
            </el-table-column>
            <el-table-column label="更新时间" width="170">
              <template #default="{ row }">{{ formatTime(row.updatedAt) }}</template>
            </el-table-column>
          </el-table>
          <el-empty v-else description="暂无知识库" :image-size="80" />
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import * as echarts from 'echarts'
import { useAuthStore } from '@/stores/auth'
import { getDashboardStats } from '@/api/dashboard'
import type { DashboardStats } from '@/types/api'
import IndexStatusTag from '@/components/common/IndexStatusTag.vue'

const router = useRouter()
const auth = useAuthStore()

const loading = ref(false)
const loadError = ref('')
const stats = ref<DashboardStats | null>(null)
const chartRef = ref<HTMLElement>()
let chartInstance: echarts.ECharts | null = null

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    stats.value = await getDashboardStats()
    renderChart()
  } catch (e) {
    const err = e as Error
    loadError.value = err.message || '加载统计数据失败'
    ElMessage.error(loadError.value)
  } finally {
    loading.value = false
  }
}

function renderChart() {
  if (!chartRef.value) return
  if (!chartInstance) chartInstance = echarts.init(chartRef.value)
  const counts = stats.value?.indexStatusCounts || {}
  const data = (['PENDING', 'INDEXING', 'INDEXED', 'FAILED', 'DELETING'] as const)
    .filter((k) => (counts[k] ?? 0) > 0)
    .map((k) => ({ name: statusLabel(k), value: counts[k] }))
  chartInstance.setOption({
    tooltip: { trigger: 'item', formatter: '{b}: {c} ({d}%)' },
    legend: { bottom: 0, type: 'scroll' },
    color: ['#94a3b8', '#3b82f6', '#22c55e', '#ef4444', '#f59e0b'],
    series: [
      {
        type: 'pie',
        radius: ['45%', '70%'],
        center: ['50%', '45%'],
        avoidLabelOverlap: true,
        label: { show: true, formatter: '{b}\n{c}' },
        data: data.length ? data : [{ name: '暂无数据', value: 1, itemStyle: { color: '#e5e7eb' } }]
      }
    ]
  })
}

function statusLabel(k: string): string {
  return { PENDING: '待索引', INDEXING: '索引中', INDEXED: '已索引', FAILED: '失败', DELETING: '删除中' }[k] || k
}

function goDetail(row: { id: number }) {
  router.push(`/knowledge/${row.id}`)
}

function formatTime(t?: string | null): string {
  if (!t) return '—'
  return t.replace('T', ' ').slice(0, 19)
}

watch(() => stats.value, renderChart)

onMounted(() => {
  load()
  window.addEventListener('resize', resize)
})
function resize() {
  chartInstance?.resize()
}
onUnmounted(() => {
  window.removeEventListener('resize', resize)
  chartInstance?.dispose()
  chartInstance = null
})
</script>

<style scoped>
.error-banner {
  margin-bottom: 16px;
}
.stat-row {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 16px;
  margin-bottom: 16px;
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
.chart-box {
  height: 260px;
}
.center {
  text-align: center;
  margin-top: 8px;
}
.link {
  color: #3b82f6;
  cursor: pointer;
}
</style>
