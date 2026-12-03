<script setup lang="ts">
/**
 * 帖子列表的一项。内容（标题、图片、图纸）在前，作者放在右下角弱化显示：社区的主角是帖子和图纸。
 * 点赞后直接改传入的 post（列表持有的对象），不重新拉列表。
 */
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import type { LikeResult, Post } from '@/types/api'
import { formatTime } from '@/utils/format'
import { POST_TYPES } from '@/utils/postType'
import UserAvatar from './UserAvatar.vue'
import LikeButton from './LikeButton.vue'
import PatternRefCard from './PatternRefCard.vue'

const props = defineProps<{ post: Post }>()
const router = useRouter()

const MAX_THUMBS = 3
const thumbs = computed(() => props.post.images.slice(0, MAX_THUMBS))
const more = computed(() => props.post.images.length - MAX_THUMBS)

function onLike(res: LikeResult) {
  // post 是列表持有的响应式对象，直接更新这一项，比层层 emit 回列表简单
  Object.assign(props.post, res)
}

function open() {
  router.push(`/posts/${props.post.id}`)
}
</script>

<template>
  <article class="post panel" @click="open">
    <h3 class="title">
      <el-tag :type="POST_TYPES[post.type].tag" size="small" effect="plain" class="type">
        {{ POST_TYPES[post.type].label }}
      </el-tag>
      <span>{{ post.title }}</span>
    </h3>
    <p v-if="post.content" class="content">{{ post.content }}</p>

    <div v-if="thumbs.length" class="thumbs">
      <div v-for="(src, i) in thumbs" :key="src" class="thumb">
        <img :src="src" alt="" loading="lazy" />
        <span v-if="i === MAX_THUMBS - 1 && more > 0" class="more">+{{ more }}</span>
      </div>
    </div>

    <div v-if="post.pattern || post.shop" class="refs">
      <PatternRefCard v-if="post.pattern" :pattern="post.pattern" compact />
      <span v-if="post.shop" class="shop">📍 {{ post.shop.name }} · {{ post.shop.area }}</span>
    </div>

    <footer class="foot">
      <LikeButton :post-id="post.id" :liked="post.liked" :like-count="post.likeCount" @change="onLike" />
      <span class="muted comments">💬 {{ post.commentCount }}</span>
      <RouterLink
        :to="{ name: 'posts', query: { authorId: post.author.id } }"
        class="author"
        :title="`只看 ${post.author.nickName} 的帖子`"
        @click.stop
      >
        <UserAvatar :user="post.author" :size="20" />
        <span class="name">{{ post.author.nickName }}</span>
        <span class="time">· {{ formatTime(post.createTime) }}</span>
      </RouterLink>
    </footer>
  </article>
</template>

<style scoped>
.post {
  padding: 16px 18px;
  cursor: pointer;
  transition: box-shadow 0.15s;
}

.post:hover {
  box-shadow: 0 6px 20px rgba(0, 0, 0, 0.06);
}

.title {
  margin: 0 0 4px;
  font-size: 17px;
  line-height: 1.5;
}

.type {
  margin-right: 8px;
  vertical-align: 2px;
}

.content {
  margin: 0;
  color: var(--app-text-2);
  line-height: 1.6;
  white-space: pre-wrap;
  display: -webkit-box;
  -webkit-line-clamp: 3;
  line-clamp: 3;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.thumbs {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 140px));
  gap: 6px;
  margin-top: 12px;
}

.thumb {
  position: relative;
  aspect-ratio: 1;
  border-radius: 8px;
  overflow: hidden;
  background: #efece6;
}

.thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}

.more {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(0, 0, 0, 0.45);
  color: #fff;
  font-size: 18px;
  font-weight: 600;
}

.refs {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 16px;
  margin-top: 12px;
}

.shop {
  font-size: 13px;
  color: var(--app-text-2);
  padding: 4px 10px;
  border-radius: 999px;
  background: #f2efe9;
}

.foot {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-top: 14px;
}

.comments {
  font-size: 13px;
  white-space: nowrap;
}

/* 作者在右下角：小头像 + 灰色昵称和时间 */
.author {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  font-size: 13px;
  color: var(--app-text-2);
}

.author:hover .name {
  color: var(--el-color-primary);
}

.name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 10em;
}

.time {
  white-space: nowrap;
  font-size: 12px;
}

@media (max-width: 640px) {
  .post {
    padding: 14px;
  }
  .thumbs {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
  .foot {
    gap: 12px;
  }
  /* 手机上空间紧，时间只在详情页看 */
  .time {
    display: none;
  }
}
</style>
