<script setup lang="ts">
/**
 * 我的收藏（GET /patterns/favorites），按收藏时间倒序。
 * - VISIBLE：普通图纸卡片，收藏按钮原地切换，点错了能马上收藏回来；刷新后取消的项才消失。
 * - HIDDEN（被作者撤回或平台下架）：只有 id、state、favoriteTime，不能点进详情；
 *   取消收藏后从列表移除（它现在收藏不回来，留着没有意义）。
 * 已删除的图纸后端已过滤。
 */
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listFavoritePatterns, unfavoritePattern } from '@/api/pattern'
import type { FavoriteItem, FavoriteResult } from '@/types/api'
import { formatTime } from '@/utils/format'
import PatternCard from '@/components/PatternCard.vue'
import FavoriteButton from '@/components/FavoriteButton.vue'

const route = useRoute()
const router = useRouter()
const PAGE_SIZE = 12

/** 列表项加上本页里的收藏状态（取消后按钮变成未收藏，但卡片先留着） */
type Row = FavoriteItem & { favorited: boolean }

const items = ref<Row[]>([])
const total = ref(0)
const loading = ref(false)
const removingId = ref<number | null>(null)

const page = computed(() => Math.max(1, Number(route.query.page) || 1))

async function load() {
  loading.value = true
  try {
    const res = await listFavoritePatterns({ page: page.value, size: PAGE_SIZE })
    // 最后一页的项都取消后，回到上一页
    if (res.items.length === 0 && res.total > 0 && page.value > 1) {
      onPage(Math.ceil(res.total / PAGE_SIZE))
      return
    }
    items.value = res.items.map((it) => ({ ...it, favorited: true }))
    total.value = res.total
  } catch {
    items.value = []
  } finally {
    loading.value = false
  }
}

watch(() => route.query.page, load, { immediate: true })

function onPage(p: number) {
  router.push({ query: { ...route.query, page: p > 1 ? String(p) : undefined } })
}

function onFavorite(row: Row, res: FavoriteResult) {
  if (row.state !== 'VISIBLE') return
  row.favorited = res.favorited
  row.favorites = res.favorites
  total.value += res.favorited ? 1 : -1
}

async function removeHidden(row: Row) {
  const ok = await ElMessageBox.confirm('这张图纸现在看不到，取消后就没法再收藏回来了（除非作者重新发布）。', '取消收藏', {
    confirmButtonText: '取消收藏',
    cancelButtonText: '保留',
    type: 'warning',
  }).catch(() => false)
  if (!ok) return
  removingId.value = row.id
  try {
    await unfavoritePattern(row.id)
    items.value = items.value.filter((x) => x.id !== row.id)
    total.value = Math.max(0, total.value - 1)
    ElMessage.success('已取消收藏')
    if (items.value.length === 0) load()
  } catch {
    // 拦截器已提示
  } finally {
    removingId.value = null
  }
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h1>我的收藏</h1>
      <span class="muted">共 {{ total }} 张</span>
    </div>

    <div v-loading="loading" class="grid">
      <template v-for="row in items" :key="row.id">
        <PatternCard v-if="row.state === 'VISIBLE'" :pattern="row" :time="`收藏于 ${formatTime(row.favoriteTime)}`">
          <template #actions>
            <FavoriteButton
              :pattern-id="row.id"
              :favorited="row.favorited"
              :favorites="row.favorites"
              @change="(res) => onFavorite(row, res)"
            />
          </template>
        </PatternCard>

        <div v-else class="card panel hidden-card">
          <div class="placeholder">
            <span class="icon" aria-hidden="true">⊘</span>
            <span>图纸暂不可见</span>
            <span class="muted small">可能被作者撤回了</span>
          </div>
          <div class="meta muted">收藏于 {{ formatTime(row.favoriteTime) }}</div>
          <div class="foot">
            <el-button size="small" :loading="removingId === row.id" @click="removeHidden(row)">取消收藏</el-button>
          </div>
        </div>
      </template>
    </div>
    <el-empty v-if="!loading && items.length === 0" description="还没有收藏的图纸">
      <el-button type="primary" @click="router.push('/patterns')">去图纸广场看看</el-button>
    </el-empty>

    <div v-if="total > PAGE_SIZE" class="pager">
      <el-pagination layout="prev, pager, next" :total="total" :page-size="PAGE_SIZE" :current-page="page" @current-change="onPage" />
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

.hidden-card {
  padding: 12px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.placeholder {
  aspect-ratio: 4 / 3;
  border-radius: 8px;
  background: repeating-linear-gradient(45deg, #f1eee8 0 10px, #ebe7df 10px 20px);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  color: var(--app-text-2);
  font-weight: 600;
}

.icon {
  font-size: 22px;
}

.small {
  font-size: 12px;
  font-weight: 400;
}

.meta {
  font-size: 13px;
  margin-top: 4px;
}

.foot {
  display: flex;
  justify-content: flex-end;
  margin-top: auto;
}

@media (max-width: 640px) {
  .grid {
    grid-template-columns: repeat(2, 1fr);
    gap: 10px;
  }
  .hidden-card {
    padding: 8px;
  }
}
</style>
