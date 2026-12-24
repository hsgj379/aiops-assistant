<template>
  <div>
    <div class="toolbar">
      <div class="gap-8">
        <el-input v-model="keyword" placeholder="在当前页按标题筛选" clearable :prefix-icon="Search" style="width: 240px" />
      </div>
      <el-button type="primary" :icon="Plus" @click="openCreate">新建知识库</el-button>
    </div>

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

    <el-card shadow="never">
      <el-table v-loading="loading" :data="filtered" @row-click="goDetail" highlight-current-row>
        <el-table-column prop="title" label="标题" min-width="200" show-overflow-tooltip />
        <el-table-column prop="description" label="描述" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">
            <span class="muted">{{ row.description || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="category" label="分类" width="120">
          <template #default="{ row }">
            <el-tag v-if="row.category" size="small" type="info">{{ row.category }}</el-tag>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" width="170">
          <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="更新时间" width="170">
          <template #default="{ row }">{{ formatTime(row.updatedAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button text type="primary" @click.stop="goDetail(row)">详情</el-button>
            <el-button text type="primary" @click.stop="openEdit(row)">编辑</el-button>
            <el-button text type="danger" @click.stop="onDelete(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty v-if="!loading" description="暂无知识库，点击右上角创建">
            <el-button type="primary" @click="openCreate">新建知识库</el-button>
          </el-empty>
        </template>
      </el-table>
      <div class="pagination" v-if="!loading">
        <el-pagination
          v-model:current-page="page"
          v-model:page-size="size"
          :total="total"
          :page-sizes="[10, 20, 50]"
          layout="total, sizes, prev, pager, next, jumper"
          @size-change="load"
          @current-change="load"
        />
      </div>
    </el-card>

    <KnowledgeFormDialog v-model="dialogVisible" :editing="editing" @saved="onSaved" />
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Search } from '@element-plus/icons-vue'
import { deleteKnowledgeBase, getKnowledgeBase, listKnowledgeBases } from '@/api/knowledge'
import type { KnowledgeBase, KnowledgeBaseDetail } from '@/types/api'
import KnowledgeFormDialog from '@/components/knowledge/KnowledgeFormDialog.vue'

const router = useRouter()
// 首屏即处于加载态，避免数据返回前渲染「共 0 条」空态闪现
const loading = ref(true)
const loadError = ref('')
const list = ref<KnowledgeBase[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(10)
const keyword = ref('')

const dialogVisible = ref(false)
const editing = ref<KnowledgeBaseDetail | null>(null)

const filtered = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return list.value
  return list.value.filter((k) => k.title.toLowerCase().includes(kw))
})

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    const res = await listKnowledgeBases(page.value, size.value)
    list.value = res.items
    total.value = res.total
  } catch (e) {
    const err = e as Error
    loadError.value = err.message || '加载知识库列表失败'
    ElMessage.error(loadError.value)
  } finally {
    loading.value = false
  }
}

function goDetail(row: KnowledgeBase) {
  router.push(`/knowledge/${row.id}`)
}

function openCreate() {
  editing.value = null
  dialogVisible.value = true
}

async function openEdit(row: KnowledgeBase) {
  try {
    const detail = await getKnowledgeBase(row.id)
    editing.value = detail
    dialogVisible.value = true
  } catch (e) {
    ElMessage.error((e as Error).message || '加载知识库详情失败')
  }
}

async function onDelete(row: KnowledgeBase) {
  try {
    await ElMessageBox.confirm(`确定删除知识库「${row.title}」吗？删除后其向量与分块将被清理，且不可恢复。`, '删除确认', {
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'warning'
    })
  } catch {
    return
  }
  try {
    await deleteKnowledgeBase(row.id)
    ElMessage.success('已删除')
    // 若删后当前页空了且不是第一页，回退一页
    if (list.value.length === 1 && page.value > 1) {
      page.value--
    }
    load()
  } catch (e) {
    ElMessage.error((e as Error).message || '删除失败')
  }
}

function onSaved(detail: KnowledgeBaseDetail) {
  // 新建后跳详情页，便于继续编辑正文与查看索引
  if (!editing.value) {
    router.push(`/knowledge/${detail.id}`)
  } else {
    load()
  }
}

function formatTime(t?: string): string {
  if (!t) return '—'
  return t.replace('T', ' ').slice(0, 19)
}

onMounted(load)
</script>

<style scoped>
.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 14px;
}
.error-banner {
  margin-bottom: 14px;
}
.pagination {
  display: flex;
  justify-content: flex-end;
  margin-top: 14px;
}
</style>
