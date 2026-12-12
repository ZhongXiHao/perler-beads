<script setup lang="ts">
/**
 * 用户主页：顶部是资料和关注按钮，下面是帖子 / 关注 / 粉丝 / 共同关注四个标签。
 * 标签和页码放在地址栏里，刷新和返回能回到同一个位置。
 * 共同关注要登录，而且只在看别人的主页时显示。
 */
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { listPosts } from '@/api/post'
import { getUser, listCommonFollows, listFans, listFollowees } from '@/api/user'
import { hasCode } from '@/api/http'
import type { FollowResult, Post, UserCard, UserProfile } from '@/types/api'
import { useAuthStore } from '@/stores/auth'
import UserAvatar from '@/components/UserAvatar.vue'
import FollowButton from '@/components/FollowButton.vue'
import PostCard from '@/components/PostCard.vue'
import UserRow from '@/components/UserRow.vue'

type Tab = 'posts' | 'followees' | 'fans' | 'common'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const POST_PAGE_SIZE = 10
const USER_PAGE_SIZE = 20

const userId = computed(() => Number(route.params.id))
const page = computed(() => Math.max(1, Number(route.query.page) || 1))

// ---------- 资料和共同关注 ----------

const profile = ref<UserProfile | null>(null)
const common = ref<UserCard[]>([])
/** 顶部只显示仍在关注的；标签里取关的那一行还留着 */
const commonShown = computed(() => common.value.filter((u) => u.followed))
const loading = ref(true)
const notFound = ref(false)

const isSelf = computed(() => auth.me?.id === userId.value)
const showCommon = computed(() => auth.isLoggedIn && !isSelf.value)
const tab = computed<Tab>(() => {
  const t = route.query.tab
  if (t === 'followees' || t === 'fans') return t
  return t === 'common' && showCommon.value ? 'common' : 'posts'
})

let profileSeq = 0
async function loadProfile() {
  const seq = ++profileSeq
  const id = userId.value
  loading.value = true
  notFound.value = false
  profile.value = null
  common.value = []
  try {
    const [p] = await Promise.all([getUser(id, { quiet: ['USER_NOT_FOUND'] }), auth.ensureMe()])
    if (seq !== profileSeq) return
    profile.value = p
    loadCommon()
  } catch (e) {
    if (seq === profileSeq && hasCode(e, 'USER_NOT_FOUND')) notFound.value = true
  } finally {
    if (seq === profileSeq) loading.value = false
  }
}

/** 附加信息，失败了就不显示，不打扰看主页 */
async function loadCommon() {
  if (!showCommon.value) return
  const seq = profileSeq
  try {
    const users = await listCommonFollows(userId.value, { quiet: true, authRedirect: false })
    if (seq === profileSeq) common.value = users
  } catch {
    // 保持原样
  }
}

// ---------- 当前标签的列表 ----------

const posts = ref<Post[]>([])
const users = ref<UserCard[]>([])
const total = ref(0)
const listLoading = ref(false)

const pageSize = computed(() => (tab.value === 'posts' ? POST_PAGE_SIZE : USER_PAGE_SIZE))

let listSeq = 0
async function loadList() {
  const seq = ++listSeq
  const query = { page: page.value, size: pageSize.value }
  if (tab.value === 'common') {
    // 共同关注不分页，用进入主页时取到的那一份
    total.value = 0
    listLoading.value = false
    return
  }
  listLoading.value = true
  try {
    if (tab.value === 'posts') {
      const res = await listPosts({ ...query, authorId: userId.value })
      if (seq !== listSeq) return
      posts.value = res.items
      total.value = res.total
    } else {
      const list = tab.value === 'fans' ? listFans : listFollowees
      const res = await list(userId.value, query, { quiet: ['USER_NOT_FOUND'] })
      if (seq !== listSeq) return
      users.value = res.items
      total.value = res.total
    }
  } catch {
    if (seq !== listSeq) return
    posts.value = []
    users.value = []
    total.value = 0
  } finally {
    if (seq === listSeq) listLoading.value = false
  }
}

// 换了人，或者在这一页退出登录（followed、liked 都会变）：全部重新取
// 离开这一页时 route 先变、组件后卸载，这时 params.id 已经是别的页面的了，不能拿去请求
watch(
  [userId, () => auth.isLoggedIn],
  () => {
    if (route.name === 'user') loadProfile()
  },
  { immediate: true },
)
watch(
  [userId, () => auth.isLoggedIn, tab, page],
  () => {
    if (route.name !== 'user') return
    posts.value = []
    users.value = []
    loadList()
  },
  { immediate: true },
)

// ---------- 操作 ----------

function onFollow(res: FollowResult) {
  if (!profile.value) return
  profile.value.followed = res.followed
  profile.value.fanCount = res.fanCount
  // 粉丝列表里多了或少了我自己
  if (tab.value === 'fans') loadList()
}

/** 在列表里关注、取关了某个人：自己主页的关注数、别人主页的共同关注会变 */
async function onRowChange() {
  if (!isSelf.value) {
    // 正在看共同关注时不重新取，取关的那一行要留着，方便关注回来
    if (tab.value !== 'common') loadCommon()
    return
  }
  const seq = profileSeq
  try {
    const p = await getUser(userId.value, { quiet: true })
    if (seq === profileSeq) profile.value = p
  } catch {
    // 只是数字没更新，不提示
  }
}

function tabQuery(t: Tab) {
  return t === 'posts' ? {} : { tab: t }
}

function onTab(name: string | number) {
  router.push({ query: tabQuery(name as Tab) })
}

function onPage(p: number) {
  router.push({ query: { ...tabQuery(tab.value), ...(p > 1 ? { page: String(p) } : {}) } })
}

const shownUsers = computed(() => (tab.value === 'common' ? common.value : users.value))
const isEmpty = computed(() => (tab.value === 'posts' ? posts.value.length === 0 : shownUsers.value.length === 0))
const emptyText = computed(() => {
  const who = isSelf.value ? '你' : 'TA '
  switch (tab.value) {
    case 'posts':
      return `${who}还没有发过帖子`
    case 'followees':
      return `${who}还没有关注任何人`
    case 'fans':
      return `${who}还没有粉丝`
    default:
      return '你们还没有共同关注的人'
  }
})
</script>

<template>
  <div class="page narrow">
    <el-skeleton v-if="loading" :rows="6" animated />

    <el-result v-else-if="notFound" icon="info" title="用户不存在">
      <template #extra>
        <el-button type="primary" @click="router.push({ name: 'posts' })">回到社区</el-button>
      </template>
    </el-result>

    <el-result v-else-if="!profile" icon="warning" title="主页加载失败">
      <template #extra>
        <el-button type="primary" @click="loadProfile">重试</el-button>
      </template>
    </el-result>

    <template v-else>
      <header class="panel profile">
        <UserAvatar :user="profile" :size="72" class="avatar" />
        <div class="info">
          <h1>{{ profile.nickName }}</h1>
          <p class="intro" :class="{ muted: !profile.introduce }">{{ profile.introduce || '还没有写简介' }}</p>
          <div class="stats">
            <RouterLink :to="{ query: { tab: 'followees' } }"><b>{{ profile.followeeCount }}</b> 关注</RouterLink>
            <RouterLink :to="{ query: { tab: 'fans' } }"><b>{{ profile.fanCount }}</b> 粉丝</RouterLink>
          </div>
          <RouterLink v-if="showCommon && commonShown.length" :to="{ query: { tab: 'common' } }" class="common muted">
            <span class="faces" aria-hidden="true">
              <UserAvatar v-for="u in commonShown.slice(0, 3)" :key="u.id" :user="u" :size="22" class="face" />
            </span>
            <span>
              共同关注：{{ commonShown.slice(0, 2).map((u) => u.nickName).join('、') }}{{ commonShown.length > 2 ? ` 等 ${commonShown.length} 人` : '' }}
            </span>
          </RouterLink>
        </div>
        <FollowButton
          :user-id="profile.id"
          :followed="profile.followed"
          :nick-name="profile.nickName"
          class="follow"
          @change="onFollow"
        />
      </header>

      <el-tabs :model-value="tab" class="tabs" @tab-change="onTab">
        <el-tab-pane label="帖子" name="posts" />
        <el-tab-pane label="关注" name="followees" />
        <el-tab-pane label="粉丝" name="fans" />
        <el-tab-pane v-if="showCommon" label="共同关注" name="common" />
      </el-tabs>

      <div v-loading="listLoading" class="body">
        <div v-if="tab === 'posts'" class="posts">
          <PostCard v-for="p in posts" :key="p.id" :post="p" />
        </div>
        <ul v-else-if="shownUsers.length" class="panel users">
          <UserRow v-for="u in shownUsers" :key="u.id" :user="u" @change="onRowChange" />
        </ul>
        <el-empty v-if="!listLoading && isEmpty" :description="emptyText" />
      </div>

      <div v-if="total > pageSize" class="pager">
        <el-pagination
          layout="prev, pager, next"
          :total="total"
          :page-size="pageSize"
          :current-page="page"
          @current-change="onPage"
        />
      </div>
    </template>
  </div>
</template>

<style scoped>
.narrow {
  max-width: 760px;
}

.profile {
  display: flex;
  align-items: flex-start;
  gap: 18px;
  padding: 22px 24px;
}

.avatar {
  flex: none;
}

.info {
  flex: 1;
  min-width: 0;
}

.info h1 {
  margin: 0;
  font-size: 22px;
  line-height: 1.4;
  word-break: break-word;
}

.intro {
  margin: 4px 0 0;
  line-height: 1.6;
  white-space: pre-wrap;
  word-break: break-word;
}

.stats {
  display: flex;
  gap: 20px;
  margin-top: 12px;
  color: var(--app-text-2);
  font-size: 14px;
}

.stats b {
  color: var(--app-text);
  font-size: 16px;
  font-variant-numeric: tabular-nums;
}

.stats a:hover,
.stats a:hover b,
.common:hover {
  color: var(--el-color-primary);
}

.common {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin-top: 12px;
  font-size: 13px;
}

.faces {
  display: flex;
  flex: none;
}

.face {
  border: 2px solid #fff;
}

.face + .face {
  margin-left: -6px;
}

.follow {
  margin-top: 4px;
}

.tabs {
  margin-top: 16px;
}

.body {
  min-height: 120px;
}

.posts {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.users {
  list-style: none;
  margin: 0;
  padding: 4px 0;
}

@media (max-width: 640px) {
  .profile {
    gap: 12px;
    padding: 16px;
  }
  .info h1 {
    font-size: 19px;
  }
}
</style>
