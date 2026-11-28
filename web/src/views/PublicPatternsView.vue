<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { listPublicPatterns } from '@/api/pattern'
import type { PatternListItem } from '@/types/api'
import { formatTime } from '@/utils/format'
import PatternThumb from '@/components/PatternThumb.vue'

const route = useRoute()
const router = useRouter()
const PAGE_SIZE = 12

const items = ref<PatternListItem[]>([])
const total = ref(0)
const loading = ref(false)
const page = ref(1)

async function load() {
  loading.value = true
  try {
    const res = await listPublicPatterns({ page: page.value, size: PAGE_SIZE })
    items.value = res.items
    total.value = res.total
  } catch {
    items.value = []
  } finally {
    loading.value = false
  }
}

// 页码放在地址栏里，刷新和返回都能回到同一页
watch(
  () => route.query.page,
  (p) => {
    page.value = Math.max(1, Number(p) || 1)
    load()
  },
  { immediate: true },
)

function onPage(p: number) {
  router.push({ query: { ...route.query, page: p > 1 ? String(p) : undefined } })
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h1>图纸广场</h1>
      <span class="muted">共 {{ total }} 张已发布图纸</span>
    </div>

    <div v-loading="loading" class="grid">
      <RouterLink v-for="p in items" :key="p.id" :to="`/patterns/${p.id}`" class="card panel">
        <PatternThumb :url="p.thumbnailUrl" :width="p.width" :height="p.height" />
        <div class="title" :title="p.title">{{ p.title }}</div>
        <div class="meta muted">
          <span>{{ p.author.nickName }}</span>
          <span>{{ formatTime(p.createTime) }}</span>
        </div>
        <div class="meta muted">
          <span>{{ p.beadCount }} 颗 · {{ p.colorCount }} 色</span>
          <span>★ {{ p.favorites }}</span>
        </div>
      </RouterLink>
    </div>
    <el-empty v-if="!loading && items.length === 0" description="还没有已发布的图纸" />

    <div v-if="total > PAGE_SIZE" class="pager">
      <el-pagination
        layout="prev, pager, next"
        :total="total"
        :page-size="PAGE_SIZE"
        :current-page="page"
        @current-change="onPage"
      />
    </div>
  </div>
</template>

<style scoped>
.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: 16px;
  min-height: 120px;
}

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

@media (max-width: 640px) {
  .grid {
    grid-template-columns: repeat(2, 1fr);
    gap: 10px;
  }
  .card {
    padding: 8px;
  }
  .meta {
    flex-direction: column;
    gap: 0;
  }
}
</style>
