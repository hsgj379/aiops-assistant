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
        <el-button size="small" type="primary" @click="refresh">重试</el-button>
      </template>
    </el-alert>

    <div class="section-card">
      <div class="section-title">个人信息</div>
      <el-descriptions :column="2" border>
        <el-descriptions-item label="用户名">{{ user?.username || '—' }}</el-descriptions-item>
        <el-descriptions-item label="用户 ID">{{ user?.id ?? '—' }}</el-descriptions-item>
        <el-descriptions-item label="邮箱">{{ user?.email || '—' }}</el-descriptions-item>
        <el-descriptions-item label="角色">{{ user?.role || '—' }}</el-descriptions-item>
        <el-descriptions-item label="账号状态">
          <el-tag :type="user?.status === 1 ? 'success' : 'danger'" size="small">{{ user?.status === 1 ? '正常' : '禁用' }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="最后登录">{{ formatTime(user?.lastLoginAt) }}</el-descriptions-item>
      </el-descriptions>
      <div class="muted" style="margin-top:10px">数据来源：GET /api/auth/me。仅展示后端返回的非敏感字段，不展示密码等信息。</div>
    </div>

    <div class="section-card">
      <div class="section-title">会话管理</div>
      <p class="muted">当前 Token 仅保存在浏览器 localStorage，退出登录将清除本地凭证并跳转登录页。</p>
      <el-button type="danger" @click="onLogout">退出登录</el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getMe } from '@/api/auth'
import { useAuthStore } from '@/stores/auth'
import type { UserInfo } from '@/types/api'

const router = useRouter()
const auth = useAuthStore()
const loading = ref(false)
const loadError = ref('')
const user = ref<UserInfo | null>(auth.user)

async function refresh() {
  loading.value = true
  loadError.value = ''
  try {
    user.value = await getMe()
  } catch (e) {
    const err = e as Error & { status?: number }
    // 401 会被 request 拦截器统一处理（清 localStorage + 跳转登录），此处静默即可
    if (err.status !== 401) {
      loadError.value = err.message || '加载个人信息失败'
      ElMessage.error(loadError.value)
    }
  } finally {
    loading.value = false
  }
}

function onLogout() {
  ElMessageBox.confirm('确定退出登录吗？', '提示', {
    confirmButtonText: '退出',
    cancelButtonText: '取消',
    type: 'warning'
  })
    .then(() => {
      auth.logout()
      router.replace({ name: 'login' })
    })
    .catch(() => {})
}

function formatTime(t?: string | null): string {
  if (!t) return '—'
  return t.replace('T', ' ').slice(0, 19)
}

onMounted(refresh)
</script>

<style scoped>
.error-banner {
  margin-bottom: 16px;
}
</style>
