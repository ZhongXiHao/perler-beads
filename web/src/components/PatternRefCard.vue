<script setup lang="ts">
/**
 * 帖子里引用的图纸。按 state 决定显示什么：HIDDEN / DELETED 时后端只给 id，
 * 不能用「有没有 title」来判断。
 */
import type { PatternRef } from '@/types/api'
import PatternThumb from './PatternThumb.vue'

withDefaults(defineProps<{ pattern: PatternRef; compact?: boolean }>(), { compact: false })
</script>

<template>
  <RouterLink
    v-if="pattern.state === 'VISIBLE'"
    :to="`/patterns/${pattern.id}`"
    class="ref visible"
    :class="{ compact }"
    @click.stop
  >
    <PatternThumb class="thumb" :url="pattern.thumbnailUrl" :width="pattern.width" :height="pattern.height" />
    <div class="info">
      <div class="label">图纸</div>
      <div class="title">{{ pattern.title }}</div>
      <div class="muted meta">{{ pattern.width }} × {{ pattern.height }} · {{ pattern.beadCount }} 颗 · {{ pattern.colorCount }} 色</div>
    </div>
  </RouterLink>
  <div v-else class="ref unavailable" :class="{ compact }">
    <span class="icon" aria-hidden="true">{{ pattern.state === 'DELETED' ? '✕' : '⊘' }}</span>
    <span>{{ pattern.state === 'DELETED' ? '图纸已删除' : '图纸暂不可见' }}</span>
  </div>
</template>

<style scoped>
.ref {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px;
  border: 1px solid var(--app-border);
  border-radius: 10px;
  background: #fbfaf7;
  max-width: 420px;
}

.ref.visible:hover {
  border-color: var(--el-color-primary-light-5);
}

.thumb {
  width: 96px;
  flex: none;
}

.compact .thumb {
  width: 64px;
}

.compact {
  padding: 8px;
}

.info {
  min-width: 0;
}

.label {
  font-size: 12px;
  color: var(--el-color-primary);
  font-weight: 600;
}

.title {
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.meta {
  font-size: 12px;
  margin-top: 2px;
}

.unavailable {
  color: var(--app-text-2);
  font-size: 13px;
  gap: 8px;
}

.icon {
  width: 22px;
  height: 22px;
  border-radius: 50%;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: #ebe8e1;
  font-size: 12px;
}
</style>
