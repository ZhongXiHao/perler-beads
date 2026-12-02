<script setup lang="ts">
/**
 * 发帖时选图纸的对话框。
 * ownOnly（发布图纸）：只能选自己的图纸，草稿也列出来（发帖前会先发布），平台下架的不能选。
 * 否则（晒成品、探店打卡）：可以选自己已发布的，也可以从图纸广场选别人的。
 */
import { ref, watch } from 'vue'
import { listMyPatterns, listPublicPatterns } from '@/api/pattern'
import { STATUS_TAG, STATUS_TEXT } from '@/utils/format'
import type { PickedPattern } from '@/utils/postType'
import { useAuthStore } from '@/stores/auth'

const props = defineProps<{ ownOnly: boolean; selectedId?: number | null }>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ select: [p: PickedPattern] }>()

const auth = useAuthStore()
const PAGE_SIZE = 8
const tab = ref<'mine' | 'public'>('mine')
const page = ref(1)
const total = ref(0)
const items = ref<PickedPattern[]>([])
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    if (tab.value === 'mine') {
      const res = await listMyPatterns({
        page: page.value,
        size: PAGE_SIZE,
        // 晒成品、探店只能引用已发布的图纸；发布图纸可以选草稿
        status: props.ownOnly ? undefined : 'PUBLISHED',
      })
      items.value = res.items.map((p) => ({ ...p, mine: true }))
      total.value = res.total
    } else {
      const res = await listPublicPatterns({ page: page.value, size: PAGE_SIZE })
      items.value = res.items.map((p) => ({ ...p, status: 'PUBLISHED' as const, mine: p.author.id === auth.me?.id }))
      total.value = res.total
    }
  } catch {
    items.value = []
  } finally {
    loading.value = false
  }
}

watch(visible, (v) => {
  if (!v) return
  tab.value = 'mine'
  page.value = 1
  load()
})

function onTab() {
  page.value = 1
  load()
}

function onPage(p: number) {
  page.value = p
  load()
}

function pick(p: PickedPattern) {
  if (p.status === 'OFF_SHELF') return
  emit('select', p)
  visible.value = false
}
</script>

<template>
  <el-dialog v-model="visible" title="选择图纸" width="560px" class="picker" append-to-body>
    <el-tabs v-model="tab" @tab-change="onTab">
      <el-tab-pane :label="ownOnly ? '我的图纸' : '我的已发布'" name="mine" />
      <el-tab-pane v-if="!ownOnly" label="图纸广场" name="public" />
    </el-tabs>

    <div v-loading="loading" class="list">
      <button
        v-for="p in items"
        :key="p.id"
        class="row"
        :class="{ active: p.id === selectedId, disabled: p.status === 'OFF_SHELF' }"
        :disabled="p.status === 'OFF_SHELF'"
        @click="pick(p)"
      >
        <span class="title">{{ p.title }}</span>
        <span class="muted meta">{{ p.width }} × {{ p.height }} · {{ p.beadCount }} 颗</span>
        <el-tag v-if="p.status !== 'PUBLISHED'" :type="STATUS_TAG[p.status]" size="small">
          {{ STATUS_TEXT[p.status] }}
        </el-tag>
      </button>
      <el-empty
        v-if="!loading && items.length === 0"
        :image-size="60"
        :description="tab === 'mine' ? (ownOnly ? '还没有图纸，先去画一张吧' : '还没有已发布的图纸') : '图纸广场还是空的'"
      />
    </div>
    <p v-if="ownOnly" class="muted note">选草稿也可以，发帖前会先帮你发布它；平台下架的图纸不能选。</p>

    <div v-if="total > PAGE_SIZE" class="pager">
      <el-pagination layout="prev, pager, next" small :total="total" :page-size="PAGE_SIZE" :current-page="page" @current-change="onPage" />
    </div>
  </el-dialog>
</template>

<style scoped>
.list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-height: 120px;
}

.row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  border: 1px solid var(--app-border);
  border-radius: 8px;
  background: #fff;
  cursor: pointer;
  text-align: left;
  font: inherit;
  color: inherit;
}

.row:hover:not(:disabled) {
  border-color: var(--el-color-primary-light-5);
}

.row.active {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}

.row.disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.title {
  flex: 1;
  min-width: 0;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.meta {
  font-size: 12px;
  white-space: nowrap;
}

.note {
  font-size: 12px;
  margin: 10px 0 0;
}

.pager {
  margin-top: 12px;
}
</style>
