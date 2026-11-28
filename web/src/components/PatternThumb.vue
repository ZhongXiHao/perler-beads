<script setup lang="ts">
// 缩略图第一期后端留空（MQ 阶段异步生成），没有时显示钉板样式的占位图
defineProps<{ url?: string; width: number; height: number }>()
</script>

<template>
  <div class="thumb">
    <img v-if="url" :src="url" alt="" />
    <div v-else class="placeholder">
      <span>{{ width }} × {{ height }}</span>
    </div>
  </div>
</template>

<style scoped>
.thumb {
  aspect-ratio: 4 / 3;
  border-radius: 8px;
  overflow: hidden;
  background: #efece6;
}

img {
  width: 100%;
  height: 100%;
  object-fit: contain;
  image-rendering: pixelated;
}

.placeholder {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  background-color: #efece6;
  background-image: radial-gradient(circle at center, #dcd7ce 2.2px, transparent 2.6px);
  background-size: 12px 12px;
}

.placeholder span {
  padding: 2px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.85);
  font-size: 13px;
  color: var(--app-text-2);
  font-variant-numeric: tabular-nums;
}
</style>
