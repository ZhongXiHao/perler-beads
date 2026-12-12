<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Delete } from '@element-plus/icons-vue'
import { createComment, deleteComment, deletePost, getPost, listComments, listLikers } from '@/api/post'
import { hasCode } from '@/api/http'
import type { Comment, LikeResult, Post, UserBrief } from '@/types/api'
import { formatTime } from '@/utils/format'
import { POST_TYPES } from '@/utils/postType'
import { useAuthStore } from '@/stores/auth'
import UserAvatar from '@/components/UserAvatar.vue'
import LikeButton from '@/components/LikeButton.vue'
import PatternRefCard from '@/components/PatternRefCard.vue'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const COMMENT_PAGE_SIZE = 20

const post = ref<Post | null>(null)
const loading = ref(true)
const notFound = ref(false)
const likers = ref<UserBrief[]>([])

const comments = ref<Comment[]>([])
const commentTotal = ref(0)
const commentPage = ref(0)
const commentsLoading = ref(false)
const commentText = ref('')
const commenting = ref(false)
const deletingId = ref<number | null>(null)

const isAuthor = computed(() => !!post.value && auth.me?.id === post.value.author.id)
const hasMoreComments = computed(() => comments.value.length < commentTotal.value)

function canDeleteComment(c: Comment) {
  const me = auth.me?.id
  // 评论作者和帖子作者都能删
  return me !== undefined && (c.author.id === me || post.value?.author.id === me)
}

async function load(id: number) {
  loading.value = true
  notFound.value = false
  post.value = null
  comments.value = []
  commentTotal.value = 0
  commentPage.value = 0
  likers.value = []
  try {
    const [p] = await Promise.all([getPost(id, { quiet: ['POST_NOT_FOUND'] }), auth.ensureMe()])
    post.value = p
    loadLikers()
    await loadMoreComments()
  } catch (e) {
    if (hasCode(e, 'POST_NOT_FOUND')) notFound.value = true
  } finally {
    loading.value = false
  }
}

watch(
  () => route.params.id,
  (id) => {
    // 点作者去用户主页时 params.id 会先变成用户 id，不能拿去请求
    if (id && route.name === 'post-detail') load(Number(id))
  },
  { immediate: true },
)

async function loadLikers() {
  if (!post.value) return
  try {
    likers.value = await listLikers(post.value.id, { quiet: true })
  } catch {
    likers.value = []
  }
}

/** 评论按时间正序（像楼层），往后翻页时追加到末尾 */
async function loadMoreComments() {
  if (!post.value || commentsLoading.value) return
  commentsLoading.value = true
  try {
    const res = await listComments(post.value.id, { page: commentPage.value + 1, size: COMMENT_PAGE_SIZE }, { quiet: ['POST_NOT_FOUND'] })
    // 翻页期间有人发了新评论或删了评论，按 id 去重
    const seen = new Set(comments.value.map((c) => c.id))
    comments.value.push(...res.items.filter((c) => !seen.has(c.id)))
    commentTotal.value = res.total
    commentPage.value++
  } catch (e) {
    // 帖子删除后评论列表是 404
    if (hasCode(e, 'POST_NOT_FOUND')) notFound.value = true
  } finally {
    commentsLoading.value = false
  }
}

function onLike(res: LikeResult) {
  if (!post.value) return
  post.value.liked = res.liked
  post.value.likeCount = res.likeCount
  loadLikers()
}

async function submitComment() {
  if (!post.value) return
  if (!auth.isLoggedIn) {
    router.push({ name: 'login', query: { redirect: route.fullPath } })
    return
  }
  const content = commentText.value.trim()
  if (!content) {
    ElMessage.warning('写点什么再发吧')
    return
  }
  commenting.value = true
  try {
    const c = await createComment(post.value.id, { content }, { quiet: ['POST_NOT_FOUND'] })
    // 已经加载完所有评论时直接追加到末尾；否则用户往后翻页时会看到它
    const loadedAll = !hasMoreComments.value
    commentText.value = ''
    commentTotal.value++
    post.value.commentCount++
    if (loadedAll) comments.value.push(c)
    ElMessage.success('评论已发布')
  } catch (e) {
    if (hasCode(e, 'POST_NOT_FOUND')) {
      ElMessage.warning('帖子已被删除')
      notFound.value = true
    }
  } finally {
    commenting.value = false
  }
}

async function removeComment(c: Comment) {
  const ok = await ElMessageBox.confirm('确定删除这条评论吗？', '删除评论', {
    confirmButtonText: '删除',
    cancelButtonText: '取消',
    type: 'warning',
    confirmButtonClass: 'el-button--danger',
  }).catch(() => false)
  if (!ok) return
  deletingId.value = c.id
  try {
    await deleteComment(c.id, { quiet: ['COMMENT_NOT_FOUND'] })
    ElMessage.success('评论已删除')
  } catch (e) {
    // 已经被删过：当作删除成功
    if (!hasCode(e, 'COMMENT_NOT_FOUND')) return
  } finally {
    deletingId.value = null
  }
  comments.value = comments.value.filter((x) => x.id !== c.id)
  commentTotal.value = Math.max(0, commentTotal.value - 1)
  if (post.value) post.value.commentCount = Math.max(0, post.value.commentCount - 1)
}

async function removePost() {
  if (!post.value) return
  const ok = await ElMessageBox.confirm('删除后帖子和下面的评论都看不到了。', '删除帖子', {
    confirmButtonText: '删除',
    cancelButtonText: '取消',
    type: 'warning',
    confirmButtonClass: 'el-button--danger',
  }).catch(() => false)
  if (!ok) return
  try {
    await deletePost(post.value.id, { quiet: ['POST_NOT_FOUND'] })
  } catch (e) {
    if (!hasCode(e, 'POST_NOT_FOUND')) return
  }
  ElMessage.success('帖子已删除')
  router.replace({ name: 'posts' })
}
</script>

<template>
  <div class="page narrow">
    <el-skeleton v-if="loading" :rows="8" animated />

    <el-result v-else-if="notFound" icon="info" title="帖子不存在或已删除">
      <template #extra>
        <el-button type="primary" @click="router.push({ name: 'posts' })">回到社区</el-button>
      </template>
    </el-result>

    <template v-else-if="post">
      <article class="panel post">
        <header class="head">
          <RouterLink :to="{ name: 'user', params: { id: post.author.id } }" class="author">
            <UserAvatar :user="post.author" :size="40" />
            <div>
              <div class="name">{{ post.author.nickName }}</div>
              <div class="muted time">{{ formatTime(post.createTime) }}</div>
            </div>
          </RouterLink>
          <el-tag :type="POST_TYPES[post.type].tag" effect="plain">{{ POST_TYPES[post.type].label }}</el-tag>
          <el-button v-if="isAuthor" :icon="Delete" text type="danger" class="del" @click="removePost">删除</el-button>
        </header>

        <h1 class="title">{{ post.title }}</h1>
        <p v-if="post.content" class="content">{{ post.content }}</p>

        <div v-if="post.images.length" class="images" :class="{ single: post.images.length === 1 }">
          <el-image
            v-for="(src, i) in post.images"
            :key="src"
            :src="src"
            :preview-src-list="post.images"
            :initial-index="i"
            fit="cover"
            preview-teleported
            hide-on-click-modal
            class="img"
          />
        </div>

        <div v-if="post.pattern || post.shop" class="refs">
          <PatternRefCard v-if="post.pattern" :pattern="post.pattern" />
          <div v-if="post.shop" class="shop">
            <span class="shop-icon" aria-hidden="true">📍</span>
            <div>
              <div class="shop-name">{{ post.shop.name }}</div>
              <div class="muted shop-area">{{ post.shop.area }}</div>
            </div>
          </div>
        </div>

        <footer class="foot">
          <LikeButton :post-id="post.id" :liked="post.liked" :like-count="post.likeCount" @change="onLike" />
          <div v-if="likers.length" class="likers">
            <el-tooltip v-for="u in likers" :key="u.id" :content="u.nickName" placement="top">
              <UserAvatar :user="u" :size="24" class="liker" />
            </el-tooltip>
            <span class="muted">
              {{ likers.map((u) => u.nickName).join('、') }}{{ post.likeCount > likers.length ? ` 等 ${post.likeCount} 人` : '' }}赞过
            </span>
          </div>
        </footer>
      </article>

      <section id="comments" class="panel comments">
        <h2>评论 <span class="muted count">{{ commentTotal }}</span></h2>

        <div class="composer">
          <el-input
            v-model="commentText"
            type="textarea"
            :autosize="{ minRows: 2, maxRows: 6 }"
            maxlength="512"
            show-word-limit
            :placeholder="auth.isLoggedIn ? '说点什么…' : '登录后才能评论'"
            :disabled="!auth.isLoggedIn"
            @keydown.ctrl.enter="submitComment"
          />
          <div class="composer-actions">
            <span class="muted hint">Ctrl + Enter 发送</span>
            <el-button v-if="auth.isLoggedIn" type="primary" :loading="commenting" @click="submitComment">发表评论</el-button>
            <el-button v-else type="primary" @click="router.push({ name: 'login', query: { redirect: route.fullPath } })">
              去登录
            </el-button>
          </div>
        </div>

        <ol class="comment-list">
          <li v-for="(c, i) in comments" :key="c.id" class="comment">
            <!-- 头像和昵称是同一个链接，键盘只停在昵称上 -->
            <RouterLink :to="{ name: 'user', params: { id: c.author.id } }" tabindex="-1" aria-hidden="true">
              <UserAvatar :user="c.author" :size="32" />
            </RouterLink>
            <div class="comment-body">
              <div class="comment-meta">
                <RouterLink :to="{ name: 'user', params: { id: c.author.id } }" class="name">{{ c.author.nickName }}</RouterLink>
                <el-tag v-if="c.author.id === post.author.id" size="small" type="info" effect="plain">作者</el-tag>
                <span class="muted time">{{ i + 1 }} 楼 · {{ formatTime(c.createTime) }}</span>
                <el-button
                  v-if="canDeleteComment(c)"
                  link
                  type="danger"
                  size="small"
                  class="comment-del"
                  :loading="deletingId === c.id"
                  @click="removeComment(c)"
                >
                  删除
                </el-button>
              </div>
              <p class="comment-text">{{ c.content }}</p>
            </div>
          </li>
        </ol>
        <p v-if="!commentsLoading && comments.length === 0" class="muted empty">还没有评论</p>
        <div v-if="hasMoreComments" class="more">
          <el-button :loading="commentsLoading" @click="loadMoreComments">加载更多评论</el-button>
        </div>
      </section>
    </template>
  </div>
</template>

<style scoped>
.narrow {
  max-width: 760px;
}

.post {
  padding: 22px 24px;
}

.head {
  display: flex;
  align-items: center;
  gap: 12px;
}

.author {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-right: auto;
  min-width: 0;
}

.name {
  font-weight: 600;
}

.author:hover .name,
a.name:hover {
  color: var(--el-color-primary);
}

.time {
  font-size: 12px;
}

.title {
  margin: 18px 0 8px;
  font-size: 22px;
  line-height: 1.4;
}

.content {
  margin: 0;
  line-height: 1.75;
  white-space: pre-wrap;
  word-break: break-word;
}

.images {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 6px;
  margin-top: 16px;
}

.images.single {
  grid-template-columns: minmax(0, 420px);
}

.img {
  width: 100%;
  aspect-ratio: 1;
  border-radius: 8px;
  background: #efece6;
  cursor: zoom-in;
}

.images.single .img {
  aspect-ratio: 4 / 3;
}

.refs {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 16px;
}

.shop {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 14px;
  border: 1px solid var(--app-border);
  border-radius: 10px;
  background: #fbfaf7;
}

.shop-icon {
  font-size: 20px;
}

.shop-name {
  font-weight: 600;
}

.shop-area {
  font-size: 12px;
}

.foot {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 14px;
  margin-top: 20px;
  padding-top: 16px;
  border-top: 1px solid var(--app-border);
}

.likers {
  display: flex;
  align-items: center;
  gap: 4px;
  font-size: 13px;
  min-width: 0;
}

.liker {
  margin-right: -6px;
  border: 2px solid #fff;
}

.likers .muted {
  margin-left: 12px;
}

.comments {
  margin-top: 16px;
  padding: 20px 24px;
}

.comments h2 {
  margin: 0 0 14px;
  font-size: 17px;
}

.count {
  font-weight: 400;
  font-size: 14px;
}

.composer-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 12px;
  margin-top: 8px;
}

.hint {
  font-size: 12px;
}

.comment-list {
  list-style: none;
  padding: 0;
  margin: 16px 0 0;
}

.comment {
  display: flex;
  gap: 12px;
  padding: 14px 0;
  border-top: 1px solid var(--app-border);
}

.comment-body {
  flex: 1;
  min-width: 0;
}

.comment-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.comment-del {
  margin-left: auto;
}

.comment-text {
  margin: 6px 0 0;
  line-height: 1.65;
  white-space: pre-wrap;
  word-break: break-word;
}

.empty {
  text-align: center;
  padding: 16px 0 4px;
  margin: 0;
}

.more {
  display: flex;
  justify-content: center;
  margin-top: 8px;
}

@media (max-width: 640px) {
  .post,
  .comments {
    padding: 16px;
  }
  .title {
    font-size: 19px;
  }
  .hint {
    display: none;
  }
}
</style>
