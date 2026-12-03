<script setup lang="ts">
/**
 * 图纸广场：最新（GET /patterns，按首次发布时间倒序）和热门（GET /patterns/hot）。
 * 标签页和页码放在地址栏里，刷新和返回都能回到同一个位置。
 */
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter, type LocationQueryRaw } from 'vue-router'
import { listHotPatterns, listPublicPatterns } from '@/api/pattern'
import type { FavoriteResult, PatternListItem } from '@/types/api'
import { formatTime } from '@/utils/format'
import PatternCard from '@/components/PatternCard.vue'
import FavoriteButton from '@/components/FavoriteButton.vue'

const route = useRoute()
const router = useRouter()
const PAGE_SIZE = 12

const items = ref<PatternListItem[]>([])
const total = ref(0)
const loading = ref(false)

const tab = computed<'latest' | 'hot'>(() => (route.query.tab === 'hot' ? 'hot' : 'latest'))
const page = computed(() => Math.max(1, Number(route.query.page) || 1))

let requestSeq = 0
async function load() {
  const seq = ++requestSeq
  loading.value = true
  try {
    const query = { page: page.value, size: PAGE_SIZE }
    const res = tab.value === 'hot' ? await listHotPatterns(query) : await listPublicPatterns(query)
    if (seq !== requestSeq) return
    items.value = res.items
    total.value = res.total
  } catch {
    if (seq === requestSeq) items.value = []
  } finally {
    if (seq === requestSeq) loading.value = false
  }
}

watch(() => [route.query.tab, route.query.page], load, { immediate: true })

function setQuery(patch: LocationQueryRaw) {
  const q: LocationQueryRaw = { ...route.query, ...patch }
  for (const k of Object.keys(q)) if (q[k] === undefined) delete q[k]
  router.push({ query: q })
}

function onTab(name: string | number) {
  setQuery({ tab: name === 'hot' ? 'hot' : undefined, page: undefined })
}

function onFavorite(p: PatternListItem, res: FavoriteResult) {
  p.favorited = res.favorited
  p.favorites = res.favorites
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h1>图纸广场</h1>
      <span v-if="tab === 'latest'" class="muted">共 {{ total }} 张已发布图纸</span>
    </div>

    <el-tabs :model-value="tab" class="tabs" @tab-change="onTab">
      <el-tab-pane label="最新发布" name="latest" />
      <el-tab-pane label="热门" name="hot" />
    </el-tabs>
    <p v-if="tab === 'hot'" class="muted hot-note">按收藏数和被帖子引用的次数排名，新发布的图纸也有机会上榜</p>

    <div v-loading="loading" class="grid">
      <PatternCard
        v-for="(p, i) in items"
        :key="p.id"
        :pattern="p"
        :time="`发布于 ${formatTime(p.publishTime)}`"
        :rank="tab === 'hot' ? (page - 1) * PAGE_SIZE + i + 1 : undefined"
      >
        <template #actions>
          <FavoriteButton
            :pattern-id="p.id"
            :favorited="p.favorited"
            :favorites="p.favorites"
            @change="(res) => onFavorite(p, res)"
          />
        </template>
      </PatternCard>
    </div>
    <el-empty
      v-if="!loading && items.length === 0"
      :description="tab === 'hot' ? (page > 1 ? '没有更多了' : '热门榜还是空的') : '还没有已发布的图纸'"
    />

    <div v-if="total > PAGE_SIZE" class="pager">
      <el-pagination
        layout="prev, pager, next"
        :total="total"
        :page-size="PAGE_SIZE"
        :current-page="page"
        @current-change="(p: number) => setQuery({ page: p > 1 ? String(p) : undefined })"
      />
    </div>
  </div>
</template>

<style scoped>
.tabs {
  margin-bottom: 4px;
}

.hot-note {
  margin: 0 0 16px;
  font-size: 13px;
}

.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: 16px;
  min-height: 120px;
}

@media (max-width: 640px) {
  .grid {
    grid-template-columns: repeat(2, 1fr);
    gap: 10px;
  }
}
</style>
