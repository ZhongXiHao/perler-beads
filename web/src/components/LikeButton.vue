<script setup lang="ts">
/**
 * 点赞按钮。按当前的 liked 决定调 PUT 还是 DELETE（两个接口都幂等），
 * 以响应里的 liked / likeCount 为准更新，不在本地自己加减。
 */
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { likePost, unlikePost } from '@/api/post'
import { useAuthStore } from '@/stores/auth'
import type { LikeResult } from '@/types/api'

const props = defineProps<{ postId: number; liked: boolean; likeCount: number }>()
const emit = defineEmits<{ change: [result: LikeResult] }>()

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const busy = ref(false)

async function toggle() {
  if (!auth.isLoggedIn) {
    router.push({ name: 'login', query: { redirect: route.fullPath } })
    return
  }
  if (busy.value) return
  busy.value = true
  try {
    const res = props.liked ? await unlikePost(props.postId) : await likePost(props.postId)
    emit('change', res)
  } catch {
    // 拦截器已提示
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <button
    class="like"
    :class="{ liked }"
    :disabled="busy"
    :aria-pressed="liked"
    :title="liked ? '取消点赞' : '点赞'"
    @click.stop.prevent="toggle"
  >
    <svg viewBox="0 0 24 24" aria-hidden="true">
      <path
        d="M12 20.5s-7.5-4.6-7.5-10.2A4.3 4.3 0 0 1 12 7.6a4.3 4.3 0 0 1 7.5 2.7c0 5.6-7.5 10.2-7.5 10.2z"
      />
    </svg>
    <span>{{ likeCount }}</span>
  </button>
</template>

<style scoped>
.like {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 4px 10px;
  border: 1px solid var(--app-border);
  border-radius: 999px;
  background: #fff;
  color: var(--app-text-2);
  font-size: 13px;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  transition:
    color 0.15s,
    border-color 0.15s,
    background 0.15s;
}

.like:hover:not(:disabled) {
  border-color: var(--el-color-primary-light-5);
  color: var(--el-color-primary);
}

.like:disabled {
  cursor: progress;
  opacity: 0.7;
}

svg {
  width: 16px;
  height: 16px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.8;
  stroke-linejoin: round;
}

.like.liked {
  color: var(--el-color-primary);
  border-color: var(--el-color-primary-light-7);
  background: var(--el-color-primary-light-9);
}

.like.liked svg {
  fill: currentColor;
}
</style>
