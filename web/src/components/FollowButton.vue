<script setup lang="ts">
/**
 * 关注按钮。按当前的 followed 决定调 PUT 还是 DELETE（两个接口都幂等），
 * 以响应里的 followed / fanCount 为准更新，不在本地自己加减。
 * 不能关注自己：是自己时什么都不显示，调用方不用再判断。
 */
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { followUser, unfollowUser } from '@/api/user'
import { useAuthStore } from '@/stores/auth'
import type { FollowResult } from '@/types/api'

const props = defineProps<{ userId: number; followed: boolean; nickName: string }>()
const emit = defineEmits<{ change: [result: FollowResult] }>()

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const busy = ref(false)
const isSelf = computed(() => auth.me?.id === props.userId)

async function toggle() {
  if (!auth.isLoggedIn) {
    router.push({ name: 'login', query: { redirect: route.fullPath } })
    return
  }
  if (busy.value) return
  busy.value = true
  try {
    emit('change', props.followed ? await unfollowUser(props.userId) : await followUser(props.userId))
  } catch {
    // 拦截器已提示
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <button
    v-if="!isSelf"
    type="button"
    class="follow"
    :class="{ on: followed }"
    :disabled="busy"
    :aria-label="followed ? `取消关注 ${nickName}` : `关注 ${nickName}`"
    @click.stop.prevent="toggle"
  >
    <template v-if="followed">
      <span class="rest">已关注</span>
      <span class="hover">取消关注</span>
    </template>
    <template v-else>关注</template>
  </button>
</template>

<style scoped>
.follow {
  flex: none;
  width: 84px;
  padding: 6px 0;
  border: 1px solid var(--el-color-primary);
  border-radius: 999px;
  background: var(--el-color-primary);
  color: #fff;
  font-size: 13px;
  line-height: 1.4;
  text-align: center;
  white-space: nowrap;
  cursor: pointer;
  transition:
    color 0.15s,
    border-color 0.15s,
    background 0.15s;
}

.follow:hover:not(:disabled) {
  border-color: var(--el-color-primary-light-3);
  background: var(--el-color-primary-light-3);
}

.follow:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 2px;
}

.follow:disabled {
  cursor: progress;
  opacity: 0.7;
}

.follow.on {
  border-color: var(--app-border);
  background: #fff;
  color: var(--app-text-2);
}

.hover {
  display: none;
}

/* 触屏没有悬停，点完会停在 hover 样式上，所以只对鼠标生效 */
@media (hover: hover) {
  .follow.on:hover:not(:disabled) {
    border-color: var(--el-color-primary-light-5);
    background: #fff;
    color: var(--el-color-primary);
  }
  .follow.on:hover:not(:disabled) .rest {
    display: none;
  }
  .follow.on:hover:not(:disabled) .hover {
    display: inline;
  }
}
</style>
