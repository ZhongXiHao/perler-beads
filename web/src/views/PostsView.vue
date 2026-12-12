<script setup lang="ts">
/**
 * 帖子列表：最新（GET /posts，可按类型、作者筛选）、热门（GET /posts/hot）和关注（FollowFeed，滚动加载）。
 * 标签页、类型、作者、页码都放在地址栏里，刷新和返回能回到同一个位置。
 */
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter, type LocationQueryRaw } from 'vue-router'
import { EditPen } from '@element-plus/icons-vue'
import { listHotPosts, listPosts } from '@/api/post'
import type { Post, PostType } from '@/types/api'
import { isPostType, POST_TYPE_KEYS, POST_TYPES } from '@/utils/postType'
import { useAuthStore } from '@/stores/auth'
import PostCard from '@/components/PostCard.vue'
import FollowFeed from '@/components/FollowFeed.vue'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const PAGE_SIZE = 10

const items = ref<Post[]>([])
const total = ref(0)
const loading = ref(false)

type Tab = 'latest' | 'hot' | 'feed'
const tab = computed<Tab>(() => (route.query.tab === 'hot' || route.query.tab === 'feed' ? route.query.tab : 'latest'))
const type = computed<PostType | ''>(() => (isPostType(route.query.type) ? route.query.type : ''))
const authorId = computed(() => {
  const n = Number(route.query.authorId)
  return Number.isInteger(n) && n > 0 ? n : undefined
})
const page = computed(() => Math.max(1, Number(route.query.page) || 1))
/** 作者昵称从列表里取，列表为空时退回显示 id */
const authorName = computed(() => {
  if (!authorId.value) return ''
  if (authorId.value === auth.me?.id) return '我'
  return items.value[0]?.author.nickName ?? `用户 ${authorId.value}`
})

let requestSeq = 0
async function load() {
  const seq = ++requestSeq
  // 关注 Feed 由 FollowFeed 自己加载
  if (tab.value === 'feed') {
    loading.value = false
    return
  }
  loading.value = true
  try {
    const res =
      tab.value === 'hot'
        ? await listHotPosts({ page: page.value, size: PAGE_SIZE })
        : await listPosts({ page: page.value, size: PAGE_SIZE, type: type.value || undefined, authorId: authorId.value })
    // 快速切换筛选时，只用最后一次请求的结果
    if (seq !== requestSeq) return
    items.value = res.items
    total.value = res.total
  } catch {
    if (seq === requestSeq) items.value = []
  } finally {
    if (seq === requestSeq) loading.value = false
  }
}

watch(() => [route.query.tab, route.query.type, route.query.authorId, route.query.page], load, { immediate: true })

function setQuery(patch: LocationQueryRaw) {
  const q: LocationQueryRaw = { ...route.query, page: undefined, ...patch }
  for (const k of Object.keys(q)) if (q[k] === '' || q[k] === undefined) delete q[k]
  router.push({ query: q })
}

function onType(v: string | number | boolean | undefined) {
  setQuery({ type: isPostType(v) ? v : undefined })
}

function onTab(name: string | number) {
  // 热门榜和关注 Feed 不支持筛选，切过去时去掉类型和作者
  setQuery(name === 'latest' ? { tab: undefined } : { tab: String(name), type: undefined, authorId: undefined })
}
</script>

<template>
  <div class="page narrow">
    <div class="page-head">
      <h1>社区</h1>
      <el-button type="primary" :icon="EditPen" @click="router.push({ name: 'post-new' })">发帖</el-button>
    </div>

    <el-tabs :model-value="tab" class="tabs" @tab-change="onTab">
      <el-tab-pane label="最新" name="latest" />
      <el-tab-pane label="热门" name="hot" />
      <el-tab-pane label="关注" name="feed" />
    </el-tabs>

    <FollowFeed v-if="tab === 'feed'" />
    <template v-else>
      <div v-if="tab === 'latest'" class="filters">
        <el-radio-group :model-value="type" size="small" @change="onType">
          <el-radio-button value="">全部</el-radio-button>
          <el-radio-button v-for="t in POST_TYPE_KEYS" :key="t" :value="t">{{ POST_TYPES[t].label }}</el-radio-button>
        </el-radio-group>
        <el-tag v-if="authorId" closable @close="setQuery({ authorId: undefined })">只看 {{ authorName }} 的帖子</el-tag>
      </div>
      <p v-else class="muted hot-note">按点赞和评论人数排名，新帖也有机会上榜</p>

      <div v-loading="loading" class="list">
        <PostCard v-for="p in items" :key="p.id" :post="p" />
        <el-empty v-if="!loading && items.length === 0" :description="authorId ? '还没有发过帖子' : '还没有帖子，来发第一帖吧'" />
      </div>

      <div v-if="total > PAGE_SIZE" class="pager">
        <el-pagination
          layout="prev, pager, next"
          :total="total"
          :page-size="PAGE_SIZE"
          :current-page="page"
          @current-change="(p: number) => setQuery({ page: p > 1 ? String(p) : undefined })"
        />
      </div>
    </template>
  </div>
</template>

<style scoped>
.narrow {
  max-width: 760px;
}

.tabs {
  margin-bottom: 4px;
}

.filters {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 16px;
}

.hot-note {
  margin: 0 0 16px;
  font-size: 13px;
}

.list {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-height: 120px;
}
</style>
