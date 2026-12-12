<script setup lang="ts">
/**
 * 关注 Feed（GET /posts/feed），滚动到底自动加载。
 * - 下一页把上一页的 minTime 作为 max、offset 原样带上，第一页都不传。
 * - 只有 minTime 为 0 才是没有更多。items 为空可能只是这一页全被过滤了（已删除、已取关），要接着取下一页。
 * - 翻到当前这一秒时可能有重复的帖子，按 id 去重。
 */
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Refresh } from '@element-plus/icons-vue'
import { listFeed } from '@/api/post'
import type { Post, ScrollQuery } from '@/types/api'
import { useAuthStore } from '@/stores/auth'
import PostCard from './PostCard.vue'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const PAGE_SIZE = 10

const items = ref<Post[]>([])
const loading = ref(false)
const finished = ref(false)
const failed = ref(false)

/** 下一页的 max 和 offset；第一页是空对象 */
let cursor: ScrollQuery = {}
/** 刷新或离开页面时加 1，让还在进行的加载作废 */
let session = 0

async function loadMore() {
  if (loading.value || finished.value) return
  const current = session
  loading.value = true
  failed.value = false
  try {
    const seen = new Set(items.value.map((p) => p.id))
    let added = 0
    // 一直取到有新帖子或者没有更多为止
    while (added === 0 && !finished.value) {
      const res = await listFeed({ ...cursor, size: PAGE_SIZE })
      if (current !== session) return
      const fresh = res.items.filter((p) => !seen.has(p.id))
      items.value.push(...fresh)
      added = fresh.length
      finished.value = res.minTime === 0
      cursor = { max: res.minTime, offset: res.offset }
    }
  } catch {
    // 拦截器已提示；不自动重试，由用户点「重试」
    if (current === session) failed.value = true
  } finally {
    if (current === session) loading.value = false
  }
  if (current === session && !failed.value) observeAgain()
}

function refresh() {
  session++
  cursor = {}
  items.value = []
  loading.value = false
  finished.value = false
  loadMore()
}

const sentinel = ref<HTMLElement | null>(null)
const observer = new IntersectionObserver(
  (entries) => {
    if (entries.some((e) => e.isIntersecting) && !failed.value) loadMore()
  },
  { rootMargin: '300px' },
)

/** 观察器只在进入、离开视口时触发。一页不够高、加载完底部仍在视口里时，重新观察一次才会接着加载 */
async function observeAgain() {
  await nextTick()
  observer.disconnect()
  if (sentinel.value && !finished.value) observer.observe(sentinel.value)
}

function start() {
  if (auth.isLoggedIn) refresh()
}

onMounted(start)
// 在这一页退出登录：清掉上一个人的 Feed
watch(
  () => auth.isLoggedIn,
  () => {
    session++
    items.value = []
    start()
  },
)
onBeforeUnmount(() => {
  session++
  observer.disconnect()
})
</script>

<template>
  <el-empty v-if="!auth.isLoggedIn" description="登录后可以看到你关注的人发的帖子">
    <el-button type="primary" @click="router.push({ name: 'login', query: { redirect: route.fullPath } })">去登录</el-button>
  </el-empty>

  <div v-else>
    <div class="bar">
      <span class="muted">你关注的人发的新帖子</span>
      <el-button :icon="Refresh" size="small" :loading="loading && items.length === 0" @click="refresh">刷新</el-button>
    </div>

    <div class="list">
      <PostCard v-for="p in items" :key="p.id" :post="p" />
    </div>

    <el-empty v-if="finished && items.length === 0" description="这里还没有帖子">
      <p class="muted tip">从你关注一个人开始，对方新发的帖子会出现在这里。以前发的帖子，可以去对方的主页看。</p>
      <el-button type="primary" @click="router.push({ name: 'posts' })">去社区看看</el-button>
      <el-button v-if="auth.me" @click="router.push({ name: 'user', params: { id: auth.me.id }, query: { tab: 'followees' } })">
        我关注的人
      </el-button>
    </el-empty>

    <div v-else ref="sentinel" class="end muted" aria-live="polite">
      <template v-if="failed">
        加载失败
        <el-button link type="primary" @click="loadMore">重试</el-button>
      </template>
      <template v-else-if="finished">没有更多了</template>
      <template v-else>加载中…</template>
    </div>
  </div>
</template>

<style scoped>
.bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 16px;
  font-size: 13px;
}

.list {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.tip {
  max-width: 26em;
  margin: 0 auto 16px;
  font-size: 13px;
  line-height: 1.6;
}

.end {
  padding: 20px 0;
  text-align: center;
  font-size: 13px;
}
</style>
