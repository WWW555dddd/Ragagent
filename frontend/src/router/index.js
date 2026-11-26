import { createRouter, createWebHistory } from 'vue-router'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/LoginView.vue'),
    },
    {
      path: '/admin',
      name: 'admin',
      component: () => import('@/views/AdminHomeView.vue'),
      meta: { requiresAuth: true },
    },
    { path: '/', redirect: '/login' },
    { path: '/:pathMatch(.*)*', redirect: '/login' },
  ],
})

// 登录守卫：以 localStorage token 为入口依据，进入受保护页前主动调 /auth/me 验证会话有效性
// 后端重启导致 Redis 会话失效时，守卫会立即感知并跳转登录页，而非等 401 兜底
router.beforeEach(async (to) => {
  const token = localStorage.getItem('ai-admin-token')

  // 无 token：受保护页 → 登录页
  if (!token) {
    if (to.meta.requiresAuth) return { name: 'login' }
    return
  }

  // 有 token 但要去登录页 → 直接去首页
  if (to.name === 'login') return { name: 'admin' }

  // 有 token 且进入受保护页：主动验证会话是否仍然有效
  if (to.meta.requiresAuth) {
    try {
      const res = await fetch('/api/auth/me', {
        headers: { Authorization: token },
      })
      if (!res.ok) throw new Error('auth failed')
    } catch {
      // 会话已失效（后端重启 / token 过期等），清本地态并跳登录页
      localStorage.removeItem('ai-admin-token')
      return { name: 'login' }
    }
  }
})

export default router
