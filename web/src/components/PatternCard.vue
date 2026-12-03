<script setup lang="ts">
/** 图纸卡片：图纸广场、热门榜、我的收藏共用。右下角放按钮（插槽 actions） */
import type { UserBrief } from '@/types/api'
import PatternThumb from './PatternThumb.vue'

defineProps<{
  pattern: {
    id: number
    title: string
    width: number
    height: number
    beadCount: number
    colorCount: number
    thumbnailUrl: string
    author: UserBrief
  }
  /** 例如「发布于 2026-12-02 15:30」 */
  time: string
  /** 热门榜的名次 */
  rank?: number
}>()
</script>

<template>
  <RouterLink :to="`/patterns/${pattern.id}`" class="card panel">
    <div class="thumb-wrap">
      <PatternThumb :url="pattern.thumbnailUrl" :width="pattern.width" :height="pattern.height" />
      <span v-if="rank" class="rank" :class="{ top: rank <= 3 }">{{ rank }}</span>
    </div>
    <div class="title" :title="pattern.title">{{ pattern.title }}</div>
    <div class="meta muted">
      <span class="author">{{ pattern.author.nickName }}</span>
      <span>{{ time }}</span>
    </div>
    <div class="foot">
      <span class="muted stats">{{ pattern.beadCount }} 颗 · {{ pattern.colorCount }} 色</span>
      <slot name="actions" />
    </div>
  </RouterLink>
</template>

<style scoped>
.card {
  padding: 12px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  transition:
    box-shadow 0.15s,
    transform 0.15s;
}

.card:hover {
  box-shadow: 0 6px 20px rgba(0, 0, 0, 0.08);
  transform: translateY(-2px);
}

.thumb-wrap {
  position: relative;
}

.rank {
  position: absolute;
  top: 8px;
  left: 8px;
  min-width: 24px;
  height: 24px;
  padding: 0 6px;
  border-radius: 12px;
  background: rgba(43, 42, 40, 0.72);
  color: #fff;
  font-size: 13px;
  font-weight: 700;
  display: flex;
  align-items: center;
  justify-content: center;
  font-variant-numeric: tabular-nums;
}

.rank.top {
  background: var(--el-color-primary);
}

.title {
  margin-top: 4px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.meta {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: 13px;
}

.author {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 2px;
}

.stats {
  font-size: 13px;
}

@media (max-width: 640px) {
  .card {
    padding: 8px;
  }
  .meta {
    flex-direction: column;
    gap: 0;
  }
}
</style>
