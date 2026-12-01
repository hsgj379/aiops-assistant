import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/auth/LoginView.vue'),
    meta: { public: true }
  },
  {
    path: '/register',
    name: 'register',
    component: () => import('@/views/auth/RegisterView.vue'),
    meta: { public: true }
  },
  {
    path: '/',
    component: () => import('@/layouts/MainLayout.vue'),
    redirect: '/dashboard',
    children: [
      {
        path: 'dashboard',
        name: 'dashboard',
        component: () => import('@/views/dashboard/DashboardView.vue'),
        meta: { title: '工作台' }
      },
      {
        path: 'alerts',
        name: 'alerts',
        component: () => import('@/views/alerts/AlertsView.vue'),
        meta: { title: '故障告警' }
      },
      {
        path: 'incidents',
        name: 'incidents',
        component: () => import('@/views/incidents/IncidentsView.vue'),
        meta: { title: '事件中心' }
      },
      {
        path: 'ai/chat',
        name: 'ai-chat',
        component: () => import('@/views/ai/AiChatView.vue'),
        meta: { title: 'AI 智能诊断' }
      },
      {
        path: 'ai/diagnose',
        name: 'ai-diagnose',
        component: () => import('@/views/ai/DiagnoseView.vue'),
        meta: { title: '故障诊断' }
      },
      {
        path: 'knowledge',
        name: 'knowledge-list',
        component: () => import('@/views/knowledge/KnowledgeListView.vue'),
        meta: { title: '知识库管理' }
      },
      {
        path: 'knowledge/:id',
        name: 'knowledge-detail',
        component: () => import('@/views/knowledge/KnowledgeDetailView.vue'),
        meta: { title: '知识库详情' },
        props: true
      },
      {
        path: 'search',
        name: 'search',
        component: () => import('@/views/search/SearchView.vue'),
        meta: { title: 'RAG 知识检索' }
      },
      {
        path: 'history',
        name: 'history',
        component: () => import('@/views/history/HistoryView.vue'),
        meta: { title: '诊断历史' }
      },
      {
        path: 'profile',
        name: 'profile',
        component: () => import('@/views/user/ProfileView.vue'),
        meta: { title: '个人中心' }
      }
    ]
  },
  {
    path: '/:pathMatch(.*)*',
    name: 'not-found',
    component: () => import('@/views/error/NotFoundView.vue'),
    meta: { public: true }
  }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  if (to.meta.public) {
    // 已登录用户访问登录/注册页时跳转工作台
    if ((to.name === 'login' || to.name === 'register') && auth.isLoggedIn) {
      return { name: 'dashboard' }
    }
    return true
  }

  if (!auth.isLoggedIn) {
    return { name: 'login', query: { redirect: to.fullPath } }
  }

  // 有 Token 但用户信息未加载（刷新场景）：先校验恢复
  if (!auth.user) {
    await auth.restore()
    if (!auth.isLoggedIn) {
      return { name: 'login', query: { redirect: to.fullPath } }
    }
  }
  return true
})

export default router
