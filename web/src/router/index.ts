import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

declare module 'vue-router' {
  interface RouteMeta {
    /** 需要登录 */
    auth?: boolean
    /** 全屏布局（编辑器）：页面自己占满主区域，不加内边距 */
    fullscreen?: boolean
    title?: string
  }
}

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/posts' },
    {
      path: '/posts',
      name: 'posts',
      component: () => import('@/views/PostsView.vue'),
      meta: { title: '社区' },
    },
    {
      path: '/posts/new',
      name: 'post-new',
      component: () => import('@/views/PostComposeView.vue'),
      meta: { auth: true, title: '发帖' },
    },
    {
      path: '/posts/:id(\\d+)',
      name: 'post-detail',
      component: () => import('@/views/PostDetailView.vue'),
      meta: { title: '帖子' },
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/LoginView.vue'),
      meta: { title: '登录' },
    },
    {
      path: '/patterns',
      name: 'patterns',
      component: () => import('@/views/PublicPatternsView.vue'),
      meta: { title: '图纸广场' },
    },
    {
      path: '/patterns/:id(\\d+)',
      name: 'pattern-detail',
      component: () => import('@/views/PatternDetailView.vue'),
      meta: { title: '图纸详情' },
    },
    {
      // 帖子、关注、粉丝、共同关注是同一页的标签（?tab=），不单独设路由
      path: '/users/:id(\\d+)',
      name: 'user',
      component: () => import('@/views/UserView.vue'),
      meta: { title: '用户主页' },
    },
    {
      path: '/mine',
      name: 'mine',
      component: () => import('@/views/MyPatternsView.vue'),
      meta: { auth: true, title: '我的图纸' },
    },
    {
      path: '/favorites',
      name: 'favorites',
      component: () => import('@/views/FavoritesView.vue'),
      meta: { auth: true, title: '我的收藏' },
    },
    {
      // 新建和编辑共用一条路由：第一次保存后 /editor → /editor/12 不会重新挂载组件
      path: '/editor/:id(\\d+)?',
      name: 'editor',
      component: () => import('@/views/EditorView.vue'),
      meta: { auth: true, fullscreen: true, title: '编辑图纸' },
    },
    {
      path: '/:pathMatch(.*)*',
      name: 'not-found',
      component: () => import('@/views/NotFoundView.vue'),
      meta: { title: '页面不存在' },
    },
  ],
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  if (to.meta.auth && !auth.isLoggedIn) {
    return { name: 'login', query: { redirect: to.fullPath } }
  }
  if (to.name === 'login' && auth.isLoggedIn) {
    return { path: (to.query.redirect as string) || '/mine' }
  }
})

router.afterEach((to) => {
  document.title = to.meta.title ? `${to.meta.title} · 拼豆社区` : '拼豆社区'
})

export default router
