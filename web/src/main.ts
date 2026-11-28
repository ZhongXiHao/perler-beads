import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import 'element-plus/dist/index.css'
import './styles/main.css'

import App from './App.vue'
import router from './router'
import { onUnauthorized } from './api/http'
import { useAuthStore } from './stores/auth'

const app = createApp(App)
const pinia = createPinia()
app.use(pinia)
app.use(router)
app.use(ElementPlus, { locale: zhCn })

// 401：清掉 token；需要时跳到登录页，登录后回到当前页面
onUnauthorized((redirect) => {
  useAuthStore(pinia).clear()
  const current = router.currentRoute.value
  if (redirect && current.name !== 'login') {
    router.push({ name: 'login', query: { redirect: current.fullPath } })
  }
})

// 有 token 时静默拉一次用户信息；token 过期就静默清掉
useAuthStore(pinia).ensureMe()

app.mount('#app')
