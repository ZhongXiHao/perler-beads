<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import { deletePattern, listMyPatterns, publishPattern, unpublishPattern } from '@/api/pattern'
import { hasCode } from '@/api/http'
import type { PatternStatus, PatternSummary } from '@/types/api'
import { formatTime, STATUS_TAG, STATUS_TEXT } from '@/utils/format'
import { useMediaQuery } from '@/utils/useMediaQuery'
import PatternRowActions from '@/components/PatternRowActions.vue'

const route = useRoute()
const router = useRouter()
const PAGE_SIZE = 10
const isMobile = useMediaQuery('(max-width: 640px)')
const STATUSES: PatternStatus[] = ['DRAFT', 'PUBLISHED', 'OFF_SHELF']

const items = ref<PatternSummary[]>([])
const total = ref(0)
const loading = ref(false)
/** 正在操作的图纸 id，防止重复点击 */
const busyId = ref<number | null>(null)

const page = computed(() => Math.max(1, Number(route.query.page) || 1))
const status = computed<PatternStatus | ''>(() => {
  const s = route.query.status
  return typeof s === 'string' && (STATUSES as string[]).includes(s) ? (s as PatternStatus) : ''
})

async function load() {
  loading.value = true
  try {
    const res = await listMyPatterns({ page: page.value, size: PAGE_SIZE, status: status.value || undefined })
    // 删除最后一页的最后一条后，自动回到上一页
    if (res.items.length === 0 && res.total > 0 && page.value > 1) {
      setQuery({ page: Math.ceil(res.total / PAGE_SIZE) })
      return
    }
    items.value = res.items
    total.value = res.total
  } catch {
    items.value = []
  } finally {
    loading.value = false
  }
}

watch(() => [route.query.page, route.query.status], load, { immediate: true })

function setQuery(q: { page?: number; status?: PatternStatus | '' }) {
  const next = { page: q.page ?? page.value, status: q.status ?? status.value }
  router.push({
    query: {
      page: next.page > 1 ? String(next.page) : undefined,
      status: next.status || undefined,
    },
  })
}

function onStatusChange(v: string | number | boolean | undefined) {
  setQuery({ page: 1, status: (v as PatternStatus | '') ?? '' })
}

function replaceRow(id: number, patch: Partial<PatternSummary>) {
  const row = items.value.find((r) => r.id === id)
  if (row) Object.assign(row, patch)
}

async function onPublish(row: PatternSummary) {
  busyId.value = row.id
  try {
    const res = await publishPattern(row.id, { quiet: ['PATTERN_EMPTY'] })
    ElMessage.success('已发布，图纸广场里所有人都能看到了')
    replaceRow(row.id, { status: res.status, updateTime: res.updateTime })
    if (status.value) load()
  } catch (e) {
    if (hasCode(e, 'PATTERN_EMPTY')) {
      ElMessage.warning('这张图纸还是空的，先在编辑器里画几颗豆子再发布')
    }
  } finally {
    busyId.value = null
  }
}

async function onUnpublish(row: PatternSummary) {
  const ok = await ElMessageBox.confirm(`撤回后「${row.title}」只有你自己能看到，可以继续修改后再发布。`, '撤回图纸', {
    confirmButtonText: '撤回',
    cancelButtonText: '取消',
    type: 'warning',
  }).catch(() => false)
  if (!ok) return
  busyId.value = row.id
  try {
    const res = await unpublishPattern(row.id)
    ElMessage.success('已撤回为草稿')
    replaceRow(row.id, { status: res.status, updateTime: res.updateTime })
    if (status.value) load()
  } catch {
    // 拦截器已提示
  } finally {
    busyId.value = null
  }
}

async function onDelete(row: PatternSummary) {
  const ok = await ElMessageBox.confirm(`确定删除「${row.title}」吗？删除后无法在这里恢复。`, '删除图纸', {
    confirmButtonText: '删除',
    cancelButtonText: '取消',
    type: 'warning',
    confirmButtonClass: 'el-button--danger',
  }).catch(() => false)
  if (!ok) return
  busyId.value = row.id
  try {
    await deletePattern(row.id, { quiet: ['PATTERN_NOT_FOUND'] })
    ElMessage.success('已删除')
  } catch (e) {
    // 重复删除返回 404：已经不存在了，按删除成功处理
    if (!hasCode(e, 'PATTERN_NOT_FOUND')) return
  } finally {
    busyId.value = null
  }
  load()
}
</script>

<template>
  <div class="page">
    <div class="page-head">
      <h1>我的图纸</h1>
      <el-button type="primary" :icon="Plus" @click="router.push({ name: 'editor' })">新建图纸</el-button>
    </div>

    <div class="panel body">
      <div class="toolbar">
        <el-radio-group :model-value="status" @change="onStatusChange">
          <el-radio-button value="">全部</el-radio-button>
          <el-radio-button v-for="s in STATUSES" :key="s" :value="s">{{ STATUS_TEXT[s] }}</el-radio-button>
        </el-radio-group>
        <span class="muted">共 {{ total }} 张</span>
      </div>

      <!-- 电脑：表格；手机：卡片（表格的操作列在窄屏上会挤掉标题） -->
      <el-table v-if="!isMobile" v-loading="loading" :data="items" row-key="id" empty-text="还没有图纸，点右上角新建一张吧">
        <el-table-column label="标题" min-width="200">
          <template #default="{ row }">
            <RouterLink :to="{ name: 'editor', params: { id: row.id } }" class="title-link">{{ row.title }}</RouterLink>
          </template>
        </el-table-column>
        <el-table-column label="尺寸" width="110">
          <template #default="{ row }">{{ row.width }} × {{ row.height }}</template>
        </el-table-column>
        <el-table-column label="豆子 / 颜色" width="120">
          <template #default="{ row }">{{ row.beadCount }} / {{ row.colorCount }}</template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="STATUS_TAG[row.status as PatternStatus]" size="small">
              {{ STATUS_TEXT[row.status as PatternStatus] }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="更新时间" width="160">
          <template #default="{ row }">{{ formatTime(row.updateTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="260" fixed="right">
          <template #default="{ row }">
            <PatternRowActions
              :row="row"
              :busy="busyId === row.id"
              @publish="onPublish(row)"
              @unpublish="onUnpublish(row)"
              @delete="onDelete(row)"
            />
          </template>
        </el-table-column>
      </el-table>

      <div v-else v-loading="loading" class="cards">
        <div v-for="row in items" :key="row.id" class="card">
          <div class="card-head">
            <RouterLink :to="{ name: 'editor', params: { id: row.id } }" class="title-link">{{ row.title }}</RouterLink>
            <el-tag :type="STATUS_TAG[row.status]" size="small">{{ STATUS_TEXT[row.status] }}</el-tag>
          </div>
          <div class="card-meta muted">
            <span>{{ row.width }} × {{ row.height }}</span>
            <span>{{ row.beadCount }} 颗 · {{ row.colorCount }} 色</span>
            <span>{{ formatTime(row.updateTime) }}</span>
          </div>
          <PatternRowActions
            :row="row"
            :busy="busyId === row.id"
            @publish="onPublish(row)"
            @unpublish="onUnpublish(row)"
            @delete="onDelete(row)"
          />
        </div>
        <el-empty v-if="!loading && items.length === 0" description="还没有图纸，点右上角新建一张吧" :image-size="80" />
      </div>

      <div v-if="total > PAGE_SIZE" class="pager">
        <el-pagination
          layout="total, prev, pager, next"
          :total="total"
          :page-size="PAGE_SIZE"
          :current-page="page"
          @current-change="(p: number) => setQuery({ page: p })"
        />
      </div>
    </div>
  </div>
</template>

<style scoped>
.body {
  padding: 16px 20px 20px;
}

.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}

.title-link {
  font-weight: 600;
}

.title-link:hover {
  color: var(--el-color-primary);
}

.cards {
  display: flex;
  flex-direction: column;
  min-height: 80px;
}

.card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 12px 0;
  border-top: 1px solid var(--app-border);
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.card-head .title-link {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.card-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}

@media (max-width: 640px) {
  .body {
    padding: 12px 14px 8px;
  }
}
</style>
