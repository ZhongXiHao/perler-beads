<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowDown, EditPen, Plus } from '@element-plus/icons-vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()

const fullscreen = computed(() => route.meta.fullscreen === true)
const activeNav = computed(() => {
  if (route.name === 'mine') return 'mine'
  if (typeof route.name === 'string' && route.name.startsWith('post')) return 'posts'
  if (route.name === 'patterns' || route.name === 'pattern-detail') return 'patterns'
  return ''
})

async function onLogout() {
  await auth.logout()
  ElMessage.success('已退出登录')
  if (route.meta.auth) router.push('/posts')
}
</script>

<template>
  <div class="layout" :class="{ fullscreen }">
    <header class="header">
      <RouterLink to="/posts" class="brand">
        <span class="logo" aria-hidden="true"><i /><i /><i /><i /></span>
        <span>拼豆社区</span>
      </RouterLink>
      <nav class="nav">
        <RouterLink to="/posts" :class="{ active: activeNav === 'posts' }">社区</RouterLink>
        <RouterLink to="/patterns" :class="{ active: activeNav === 'patterns' }">图纸广场</RouterLink>
        <RouterLink to="/mine" :class="{ active: activeNav === 'mine' }">我的图纸</RouterLink>
      </nav>
      <div class="spacer" />
      <div class="new-btn">
        <el-button :icon="Plus" @click="router.push({ name: 'editor' })">新建图纸</el-button>
        <el-button type="primary" :icon="EditPen" @click="router.push({ name: 'post-new' })">发帖</el-button>
      </div>
      <template v-if="auth.isLoggedIn">
        <el-dropdown trigger="click">
          <span class="user">
            {{ auth.me?.nickName ?? '已登录' }}
            <el-icon><ArrowDown /></el-icon>
          </span>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item v-if="auth.me" @click="router.push({ name: 'user', params: { id: auth.me.id } })">
                我的主页
              </el-dropdown-item>
              <el-dropdown-item @click="router.push('/mine')">我的图纸</el-dropdown-item>
              <el-dropdown-item @click="router.push('/favorites')">我的收藏</el-dropdown-item>
              <el-dropdown-item divided @click="onLogout">退出登录</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </template>
      <RouterLink v-else :to="{ name: 'login', query: { redirect: route.fullPath } }">
        <el-button>登录</el-button>
      </RouterLink>
    </header>
    <main class="main">
      <RouterView />
    </main>
  </div>
</template>

<style scoped>
.layout {
  min-height: 100%;
  display: flex;
  flex-direction: column;
}

.layout.fullscreen {
  height: 100%;
}

.layout.fullscreen .main {
  flex: 1;
  min-height: 0;
}

.header {
  position: sticky;
  top: 0;
  z-index: 20;
  height: var(--app-header-h);
  display: flex;
  align-items: center;
  gap: 24px;
  padding: 0 24px;
  background: var(--app-surface);
  border-bottom: 1px solid var(--app-border);
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  font-weight: 700;
  font-size: 17px;
  letter-spacing: 1px;
}

/* 四颗豆子组成的 logo */
.logo {
  display: grid;
  grid-template-columns: 10px 10px;
  gap: 2px;
}

.logo i {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  border: 3px solid;
}

.logo i:nth-child(1) {
  border-color: #d94f3a;
}
.logo i:nth-child(2) {
  border-color: #f2b33d;
}
.logo i:nth-child(3) {
  border-color: #2a9d8f;
}
.logo i:nth-child(4) {
  border-color: #3a5fcd;
}

.nav {
  display: flex;
  gap: 20px;
  height: 100%;
}

.nav a {
  display: flex;
  align-items: center;
  height: 100%;
  color: var(--app-text-2);
  border-bottom: 2px solid transparent;
}

/* 点击后不留焦点框，键盘导航时仍然显示 */
.nav a:focus {
  outline: none;
}

.nav a:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: -2px;
}

.nav a:hover {
  color: var(--app-text);
}

.nav a.active {
  color: var(--app-text);
  font-weight: 600;
  border-bottom-color: var(--el-color-primary);
}

.new-btn {
  display: flex;
}

.spacer {
  flex: 1;
}

.user {
  display: flex;
  align-items: center;
  gap: 4px;
  cursor: pointer;
  color: var(--app-text);
  outline: none;
}

@media (max-width: 640px) {
  .header {
    gap: 12px;
    padding: 0 12px;
  }
  .brand span:last-child,
  .new-btn {
    display: none;
  }
  .nav {
    gap: 12px;
  }
}
</style>
