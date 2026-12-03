<script setup lang="ts">
/**
 * 收藏按钮。按当前的 favorited 决定调 PUT 还是 DELETE（两个接口都幂等），
 * 以响应里的 favorited / favorites 为准更新，不在本地自己加减。
 * 未登录点击引导去登录；只能收藏已发布的图纸，调用方在非已发布时传 disabled。
 */
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { favoritePattern, unfavoritePattern } from '@/api/pattern'
import { hasCode } from '@/api/http'
import { useAuthStore } from '@/stores/auth'
import type { FavoriteResult } from '@/types/api'

const props = withDefaults(
  defineProps<{
    patternId: number
    favorited: boolean
    favorites: number
    disabled?: boolean
    /** 按钮文字；不传时只显示数字 */
    label?: boolean
  }>(),
  { disabled: false, label: false },
)
const emit = defineEmits<{ change: [result: FavoriteResult] }>()

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const busy = ref(false)

async function toggle() {
  if (props.disabled) return
  if (!auth.isLoggedIn) {
    router.push({ name: 'login', query: { redirect: route.fullPath } })
    return
  }
  if (busy.value) return
  busy.value = true
  try {
    const res = props.favorited
      ? await unfavoritePattern(props.patternId)
      : await favoritePattern(props.patternId, { quiet: ['PATTERN_STATUS_INVALID'] })
    emit('change', res)
  } catch (e) {
    if (hasCode(e, 'PATTERN_STATUS_INVALID')) ElMessage.warning('只能收藏已发布的图纸')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <button
    class="fav"
    :class="{ on: favorited, labeled: label }"
    :disabled="busy || disabled"
    :aria-pressed="favorited"
    :title="favorited ? '取消收藏' : '收藏'"
    @click.stop.prevent="toggle"
  >
    <svg viewBox="0 0 24 24" aria-hidden="true">
      <path d="M12 3.6l2.6 5.3 5.8.8-4.2 4.1 1 5.8L12 16.9l-5.2 2.7 1-5.8-4.2-4.1 5.8-.8z" />
    </svg>
    <span v-if="label">{{ favorited ? '已收藏' : '收藏' }}</span>
    <span class="count">{{ favorites }}</span>
  </button>
</template>

<style scoped>
.fav {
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

.fav.labeled {
  padding: 7px 14px;
  font-size: 14px;
}

.fav:hover:not(:disabled) {
  border-color: #f0c36b;
  color: #c98a00;
}

.fav:disabled {
  cursor: not-allowed;
  opacity: 0.55;
}

svg {
  width: 16px;
  height: 16px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.8;
  stroke-linejoin: round;
}

.fav.on {
  color: #c98a00;
  border-color: #f3d48f;
  background: #fff8e6;
}

.fav.on svg {
  fill: currentColor;
}

.labeled .count {
  color: var(--app-text-2);
}
</style>
