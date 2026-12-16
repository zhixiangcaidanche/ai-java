import { createRouter, createWebHistory } from 'vue-router'

const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    {
      path: '/',
      name: 'dashboard',
      component:()=>import('@/views/ModelStatePage.vue'),
      meta:{title:'仪表板'}
    },
    {
      path: '/chat',
      name: 'discussion',
      component: () => import('@/views/DiscussionPage.vue'),
      meta: { title: '讨论主页', icon: 'ChatDotRound' },
    },
    {
      path: '/settings',
      name: 'settings',
      component: () => import('@/views/SettingsPage.vue'),
      meta: { title: '模型设置', icon: 'Setting' },
    },
    {
      path: '/demo',
      name: 'demo',
      component: () => import('@/views/demo.vue'),
      meta: { title: '演示', icon: 'Demo' },
    }
  ],
})

export default router