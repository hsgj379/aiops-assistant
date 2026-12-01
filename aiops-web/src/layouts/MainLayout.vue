<template>
  <el-container class="layout-root">
    <el-aside :width="collapsed ? '64px' : '220px'" class="sidebar">
      <div class="logo">
        <el-icon size="22" color="#fff"><Cpu /></el-icon>
        <span v-show="!collapsed" class="logo-text">AIOps 平台</span>
      </div>
      <el-menu
        :default-active="activeMenu"
        :collapse="collapsed"
        background-color="var(--aiops-sidebar-bg)"
        text-color="var(--aiops-sidebar-text)"
        active-text-color="#fff"
        router
        class="side-menu"
      >
        <el-menu-item v-for="item in menus" :key="item.path" :index="item.path">
          <el-icon><component :is="item.icon" /></el-icon>
          <template #title>{{ item.title }}</template>
        </el-menu-item>
      </el-menu>
    </el-aside>

    <el-container>
      <el-header class="header">
        <div class="header-left">
          <el-button text @click="collapsed = !collapsed" class="collapse-btn">
            <el-icon size="18"><Fold v-if="!collapsed" /><Expand v-else /></el-icon>
          </el-button>
          <span class="page-title">{{ currentTitle }}</span>
        </div>
        <div class="header-right">
          <el-tag v-if="backendOk" type="success" size="small" effect="plain">后端正常</el-tag>
          <el-tag v-else type="danger" size="small" effect="plain">后端不可用</el-tag>
          <el-dropdown @command="onCommand">
            <span class="user-info">
              <el-avatar :size="28" class="avatar">{{ avatarText }}</el-avatar>
              <span class="username">{{ auth.user?.username || '未登录' }}</span>
              <el-icon><ArrowDown /></el-icon>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="profile"><el-icon><User /></el-icon>个人中心</el-dropdown-item>
                <el-dropdown-item command="logout" divided><el-icon><SwitchButton /></el-icon>退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </el-header>
      <el-main class="main-content">
        <router-view v-slot="{ Component }">
          <transition name="fade" mode="out-in">
            <component :is="Component" />
          </transition>
        </router-view>
      </el-main>
    </el-container>
  </el-container>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { getHealth } from '@/api/health'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const collapsed = ref(false)
const backendOk = ref(true)

const menus = [
  { path: '/dashboard', title: '工作台', icon: 'Odometer' },
  { path: '/alerts', title: '故障告警', icon: 'Bell' },
  { path: '/incidents', title: '事件中心', icon: 'Warning' },
  { path: '/ai/chat', title: 'AI 智能诊断', icon: 'ChatDotRound' },
  { path: '/knowledge', title: '知识库管理', icon: 'Document' },
  { path: '/search', title: 'RAG 知识检索', icon: 'Search' },
  { path: '/history', title: '诊断历史', icon: 'Clock' },
  { path: '/profile', title: '个人中心', icon: 'User' }
]

const activeMenu = computed(() => {
  const p = route.path
  if (p.startsWith('/knowledge')) return '/knowledge'
  if (p.startsWith('/ai')) return p
  return p
})

const currentTitle = computed(() => (route.meta.title as string) || 'AIOps')

const avatarText = computed(() => (auth.user?.username || '?').charAt(0).toUpperCase())

async function checkHealth() {
  try {
    await getHealth()
    backendOk.value = true
  } catch {
    backendOk.value = false
  }
}

function onCommand(cmd: string) {
  if (cmd === 'profile') {
    router.push({ name: 'profile' })
  } else if (cmd === 'logout') {
    ElMessageBox.confirm('确定要退出登录吗？', '提示', {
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
}

let healthTimer: ReturnType<typeof setInterval> | null = null

onMounted(() => {
  checkHealth()
  healthTimer = setInterval(checkHealth, 30000)
})

onUnmounted(() => {
  if (healthTimer) {
    clearInterval(healthTimer)
    healthTimer = null
  }
})
</script>

<style scoped>
.layout-root {
  height: 100vh;
}
.sidebar {
  background: var(--aiops-sidebar-bg);
  transition: width 0.2s;
  overflow: hidden;
}
.logo {
  height: 60px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: #fff;
  border-bottom: 1px solid #374151;
}
.logo-text {
  font-size: 16px;
  font-weight: 600;
  white-space: nowrap;
}
.side-menu {
  border-right: none;
}
.side-menu:not(.el-menu--collapse) {
  width: 220px;
}
.header {
  background: var(--aiops-header-bg);
  border-bottom: 1px solid var(--aiops-card-border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 20px;
}
.header-left {
  display: flex;
  align-items: center;
  gap: 12px;
}
.collapse-btn {
  font-size: 18px;
}
.page-title {
  font-size: 16px;
  font-weight: 600;
}
.header-right {
  display: flex;
  align-items: center;
  gap: 16px;
}
.user-info {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  color: var(--aiops-text-primary);
}
.avatar {
  background: var(--aiops-sidebar-active);
  color: #fff;
}
.username {
  font-size: 14px;
}
.main-content {
  background: var(--aiops-bg);
  padding: 20px;
  overflow-y: auto;
}
.fade-enter-active,
.fade-leave-active {
  transition: opacity 0.15s ease;
}
.fade-enter-from,
.fade-leave-to {
  opacity: 0;
}
</style>
