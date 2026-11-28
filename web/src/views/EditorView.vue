<script setup lang="ts">
/**
 * 图纸编辑器（新建 / 编辑共用，路由 /editor 和 /editor/:id）。
 *
 * 数据模型和后端完全一致：palette 是 BeadColor 数组，grid 是 Uint8Array，
 * 格子值 0 = 空，v ≥ 1 = palette[v - 1]。grid 用 shallowRef 存放、原地修改，改完 revision + 1 通知画布。
 *
 * palette 策略：
 * - 在色卡里选中一个 palette 里没有的颜色时，立即追加到 palette 末尾（已有的颜色下标不变）。
 * - palette 满 255 色时，先自动移除没用到的颜色再追加；仍然满了才提示。
 * - 保存时去掉没用到的颜色并重新映射格子值（保留剩下颜色的相对顺序），保存成功后以服务器返回的为准。
 * - 空图纸也要传至少 1 个颜色（后端要求 palette 为 1~255 个），这时保留当前颜色。
 *
 * 是否有修改：加载和保存成功后，把服务器上的内容记成基准快照（baseline）。
 * 「未保存」标记和保存按钮都和基准对比，而不是「改过就算」：撤销回原样就不算修改，
 * 内容没变时保存不发请求，version 不会白白加 1，也不会让另一个窗口误报冲突。
 */
import { computed, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Back, RefreshLeft, RefreshRight, View } from '@element-plus/icons-vue'
import { createPattern, getPattern, publishPattern, unpublishPattern, updatePattern } from '@/api/pattern'
import { hasCode } from '@/api/http'
import type { BeadColor, BeadSize, Brand, PatternContent, PatternDetail, PatternStatus } from '@/types/api'
import {
  beadsLostByResize,
  compactPalette,
  countValues,
  decodeGrid,
  encodeGrid,
  floodFill,
  MAX_PALETTE,
  MAX_SIZE,
  MIN_SIZE,
  resizeGrid,
  sameCells,
} from '@/utils/grid'
import { STATUS_TAG, STATUS_TEXT } from '@/utils/format'
import { useAuthStore } from '@/stores/auth'
import { useBeadColorStore } from '@/stores/beadColors'
import PatternCanvas from '@/components/PatternCanvas.vue'
import ColorPanel from '@/components/ColorPanel.vue'

type Tool = 'brush' | 'eraser' | 'fill' | 'picker'

const TOOLS: Array<{ key: Tool; name: string; shortcut: string }> = [
  { key: 'brush', name: '画笔', shortcut: 'B' },
  { key: 'eraser', name: '橡皮', shortcut: 'E' },
  { key: 'fill', name: '油漆桶', shortcut: 'G' },
  { key: 'picker', name: '吸管', shortcut: 'I' },
]
const CURSORS: Record<Tool, string> = { brush: 'crosshair', eraser: 'cell', fill: 'copy', picker: 'alias' }
const DEFAULT_SIZE = 29 // 常见的方形钉板是 29 × 29
const BRAND: Brand = 'MARD'
const UNDO_LIMIT = 100

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const colorStore = useBeadColorStore()

// ---------- 图纸状态 ----------

const patternId = ref<number | null>(null)
const version = ref(0)
const status = ref<PatternStatus>('DRAFT')
const title = ref('')
const beadSize = ref<BeadSize>('STANDARD')
const width = ref(DEFAULT_SIZE)
const height = ref(DEFAULT_SIZE)
const grid = shallowRef<Uint8Array>(new Uint8Array(DEFAULT_SIZE * DEFAULT_SIZE))
const palette = shallowRef<BeadColor[]>([])
/** grid 原地修改后加 1，通知画布重绘、用量重新统计 */
const revision = ref(0)
/** 内容修改计数：保存请求期间用户继续画时，响应回来不能覆盖本地内容 */
let editSeq = 0
/** 和基准快照相比有没有修改 */
const dirty = ref(false)

/** 服务器上的内容（新建时是空白初始状态），用来判断有没有修改 */
interface Baseline {
  title: string
  width: number
  height: number
  beadSize: BeadSize
  paletteIds: number[]
  grid: Uint8Array
}
let baseline: Baseline | null = null

function baselineOf(p: PatternDetail): Baseline {
  return {
    title: p.title,
    width: p.width,
    height: p.height,
    beadSize: p.beadSize,
    paletteIds: p.palette.map((c) => c.id),
    grid: decodeGrid(p.grid),
  }
}

function baselineOfCurrent(): Baseline {
  return {
    title: title.value.trim(),
    width: width.value,
    height: height.value,
    beadSize: beadSize.value,
    paletteIds: palette.value.map((c) => c.id),
    grid: grid.value.slice(),
  }
}

/** 当前内容和基准是否不同。最大 256 × 256，逐格比较不到 1ms，每笔画完比一次没有压力 */
function hasChanges(): boolean {
  const b = baseline
  if (!b) return true
  if (title.value.trim() !== b.title || beadSize.value !== b.beadSize) return true
  if (width.value !== b.width || height.value !== b.height) return true
  return !sameCells(
    grid.value,
    palette.value.map((c) => c.id),
    b.grid,
    b.paletteIds,
  )
}

function refreshDirty() {
  dirty.value = hasChanges()
}

const loading = ref(false)
const loadError = ref<'not-found' | 'forbidden' | null>(null)
const saving = ref(false)
const statusBusy = ref(false)

// ---------- 编辑器状态 ----------

const tool = ref<Tool>('brush')
const current = ref<BeadColor | null>(null)
const showGrid = ref(true)
const showCodes = ref(false)
const basicOnly = ref(true)
const colors = ref<BeadColor[]>([])
const colorsLoading = ref(false)
const hover = ref<{ x: number; y: number } | null>(null)
const sizeInput = ref({ w: DEFAULT_SIZE, h: DEFAULT_SIZE })

const counts = computed(() => {
  void revision.value
  void palette.value
  return countValues(grid.value)
})
const beadTotal = computed(() => grid.value.length - counts.value[0]!)
const usedColorCount = computed(() => palette.value.filter((_, i) => counts.value[i + 1]! > 0).length)
const hoverColor = computed(() => {
  void revision.value
  if (!hover.value) return null
  const v = grid.value[hover.value.y * width.value + hover.value.x] ?? 0
  return v === 0 ? null : (palette.value[v - 1] ?? null)
})

// ---------- 撤销 / 重做 ----------

interface Snapshot {
  width: number
  height: number
  grid: Uint8Array
  palette: BeadColor[]
}
const undoStack: Snapshot[] = []
const redoStack: Snapshot[] = []
const undoCount = ref(0)
const redoCount = ref(0)

function snapshot(): Snapshot {
  return { width: width.value, height: height.value, grid: grid.value.slice(), palette: palette.value.slice() }
}

function syncStackCounts() {
  undoCount.value = undoStack.length
  redoCount.value = redoStack.length
}

function pushUndo(s: Snapshot) {
  undoStack.push(s)
  if (undoStack.length > UNDO_LIMIT) undoStack.shift()
  redoStack.length = 0
  syncStackCounts()
}

function restore(s: Snapshot) {
  width.value = s.width
  height.value = s.height
  sizeInput.value = { w: s.width, h: s.height }
  grid.value = s.grid
  palette.value = s.palette
  markChanged()
}

function undo() {
  const s = undoStack.pop()
  if (!s) return
  redoStack.push(snapshot())
  restore(s)
  syncStackCounts()
}

function redo() {
  const s = redoStack.pop()
  if (!s) return
  undoStack.push(snapshot())
  restore(s)
  syncStackCounts()
}

function clearHistory() {
  undoStack.length = 0
  redoStack.length = 0
  syncStackCounts()
}

function markChanged() {
  revision.value++
  editSeq++
  refreshDirty()
}

// ---------- palette ----------

/** 返回颜色在 palette 里的格子值（下标 + 1），不在就追加；满了返回 null */
function ensureInPalette(c: BeadColor): number | null {
  const idx = palette.value.findIndex((p) => p.id === c.id)
  if (idx >= 0) return idx + 1
  if (palette.value.length >= MAX_PALETTE) {
    // 满了先自动移除没用到的颜色（不影响画面，撤销记录里的快照各自带着自己的 palette，也不受影响）
    const compacted = compactPalette(palette.value, grid.value)
    if (compacted.palette.length >= MAX_PALETTE) {
      ElMessage.warning(`一张图纸最多使用 ${MAX_PALETTE} 种颜色，请先把某种颜色全部擦掉或替换掉`)
      return null
    }
    ElMessage.info(`已自动移除 ${palette.value.length - compacted.palette.length} 种没用到的颜色`)
    palette.value = compacted.palette
    grid.value = compacted.grid
    revision.value++
  }
  palette.value = [...palette.value, c]
  return palette.value.length
}

function selectColor(c: BeadColor) {
  if (ensureInPalette(c) === null) return
  current.value = c
  if (tool.value === 'eraser' || tool.value === 'picker') tool.value = 'brush'
}

// ---------- 绘制 ----------

let strokeBefore: Snapshot | null = null
let strokeChanged = false
let strokeValue = 0

/** 当前工具要写入的格子值；没选颜色时返回 null */
function toolValue(): number | null {
  if (tool.value === 'eraser') return 0
  if (!current.value) {
    ElMessage.warning('先在右侧色卡里选一个颜色')
    return null
  }
  return ensureInPalette(current.value)
}

function setCell(x: number, y: number) {
  const i = y * width.value + x
  if (grid.value[i] === strokeValue) return
  grid.value[i] = strokeValue
  strokeChanged = true
  revision.value++
}

function onStrokeStart(x: number, y: number) {
  if (tool.value === 'picker') {
    const v = grid.value[y * width.value + x]!
    if (v === 0) {
      ElMessage.info('这是空格子')
      return
    }
    current.value = palette.value[v - 1] ?? null
    tool.value = 'brush'
    return
  }
  const before = snapshot()
  const v = toolValue()
  if (v === null) return
  strokeValue = v
  strokeBefore = before
  strokeChanged = false
  if (tool.value === 'fill') {
    strokeChanged = floodFill(grid.value, width.value, height.value, x, y, v) > 0
    revision.value++
    finishStroke()
  } else {
    setCell(x, y)
  }
}

function onStrokeMove(x: number, y: number) {
  if (strokeBefore && (tool.value === 'brush' || tool.value === 'eraser')) setCell(x, y)
}

function finishStroke() {
  if (strokeBefore && strokeChanged) {
    pushUndo(strokeBefore)
    markChanged()
  }
  strokeBefore = null
  strokeChanged = false
}

// ---------- 尺寸 ----------

async function applyResize() {
  const { w, h } = sizeInput.value
  if (!Number.isInteger(w) || !Number.isInteger(h) || w < MIN_SIZE || h < MIN_SIZE || w > MAX_SIZE || h > MAX_SIZE) {
    ElMessage.warning(`宽和高都要是 ${MIN_SIZE}~${MAX_SIZE} 的整数`)
    return
  }
  if (w === width.value && h === height.value) return
  const lost = beadsLostByResize(grid.value, width.value, height.value, w, h)
  if (lost > 0) {
    const ok = await ElMessageBox.confirm(`缩小后会裁掉右侧和下方的 ${lost} 颗豆子（可以撤销）。`, '调整尺寸', {
      confirmButtonText: '确定裁剪',
      cancelButtonText: '取消',
      type: 'warning',
    }).catch(() => false)
    if (!ok) return
  }
  pushUndo(snapshot())
  grid.value = resizeGrid(grid.value, width.value, height.value, w, h)
  width.value = w
  height.value = h
  markChanged()
}

// ---------- 加载 ----------

function applyDetail(p: PatternDetail) {
  patternId.value = p.id
  version.value = p.version
  status.value = p.status
  title.value = p.title
  beadSize.value = p.beadSize
  width.value = p.width
  height.value = p.height
  sizeInput.value = { w: p.width, h: p.height }
  palette.value = p.palette
  grid.value = decodeGrid(p.grid)
  revision.value++
}

function resetNew() {
  patternId.value = null
  version.value = 0
  status.value = 'DRAFT'
  title.value = '未命名图纸'
  beadSize.value = 'STANDARD'
  width.value = DEFAULT_SIZE
  height.value = DEFAULT_SIZE
  sizeInput.value = { w: DEFAULT_SIZE, h: DEFAULT_SIZE }
  palette.value = []
  grid.value = new Uint8Array(DEFAULT_SIZE * DEFAULT_SIZE)
  revision.value++
  loadError.value = null
  baseline = baselineOfCurrent()
  dirty.value = false
  clearHistory()
}

async function loadPattern(id: number) {
  loading.value = true
  loadError.value = null
  try {
    const [p, me] = await Promise.all([getPattern(id, { quiet: ['PATTERN_NOT_FOUND'] }), auth.ensureMe()])
    if (me && p.author.id !== me.id) {
      loadError.value = 'forbidden'
      return
    }
    applyDetail(p)
    baseline = baselineOf(p)
    dirty.value = false
    clearHistory()
    // 默认选中第一个颜色，打开就能接着画
    if (!current.value || !p.palette.some((c) => c.id === current.value!.id)) current.value = p.palette[0] ?? null
  } catch (e) {
    if (hasCode(e, 'PATTERN_NOT_FOUND')) loadError.value = 'not-found'
  } finally {
    loading.value = false
  }
}

/** 自己保存后把 /editor 换成 /editor/:id 时不触发离开确认，也不重新加载 */
let internalNav = false

watch(
  () => route.params.id,
  (raw) => {
    const id = typeof raw === 'string' && raw ? Number(raw) : null
    if (id !== null && id === patternId.value) return
    if (id === null) resetNew()
    else loadPattern(id)
  },
  { immediate: true },
)

async function loadColors() {
  colorsLoading.value = true
  try {
    colors.value = await colorStore.load(BRAND, basicOnly.value)
  } catch {
    colors.value = []
  } finally {
    colorsLoading.value = false
  }
}
watch(basicOnly, loadColors, { immediate: true })

// ---------- 保存 ----------

function buildContent(): PatternContent | null {
  const t = title.value.trim()
  if (!t) {
    ElMessage.warning('请填写标题')
    return null
  }
  if (t.length > 64) {
    ElMessage.warning('标题最多 64 个字')
    return null
  }
  // 去掉没用到的颜色，重新映射格子值
  const compacted = compactPalette(palette.value, grid.value)
  let ids = compacted.palette.map((c) => c.id)
  if (ids.length === 0) {
    // 空图纸：后端要求 palette 至少 1 个颜色，保留当前颜色
    const keep = current.value ?? palette.value[0] ?? colors.value[0]
    if (!keep) {
      ElMessage.error('色卡还没加载出来，请稍后再试')
      return null
    }
    ids = [keep.id]
  }
  return {
    title: t,
    width: width.value,
    height: height.value,
    beadSize: beadSize.value,
    brand: BRAND,
    style: 'UNCATEGORIZED',
    palette: ids,
    grid: encodeGrid(compacted.grid),
  }
}

async function save(): Promise<boolean> {
  if (saving.value) return false
  const isNew = patternId.value === null
  // 和服务器上的内容一样就不发请求，version 不变
  if (!isNew && !hasChanges()) {
    dirty.value = false
    ElMessage.info('没有修改，不需要保存')
    return true
  }
  const body = buildContent()
  if (!body) return false
  saving.value = true
  const seqAtStart = editSeq
  try {
    const res = isNew
      ? await createPattern(body)
      : await updatePattern(
          patternId.value!,
          { ...body, version: version.value },
          { quiet: ['PATTERN_VERSION_CONFLICT', 'PATTERN_EMPTY'] },
        )
    baseline = baselineOf(res)
    if (editSeq === seqAtStart) {
      // 请求期间没有新的修改：以服务器返回的内容为准（palette 已经压缩过）
      applyDetail(res)
      dirty.value = false
    } else {
      // 请求期间又画了几笔：只更新 id / 版本 / 状态，本地内容保留，和新的基准对比决定是否未保存
      patternId.value = res.id
      version.value = res.version
      status.value = res.status
      refreshDirty()
    }
    if (isNew) {
      ElMessage.success('已创建草稿')
      internalNav = true
      await router.replace({ name: 'editor', params: { id: res.id } })
      internalNav = false
    } else {
      ElMessage.success(`已保存（版本 ${res.version}）`)
    }
    return true
  } catch (e) {
    if (hasCode(e, 'PATTERN_VERSION_CONFLICT')) onConflict()
    else if (hasCode(e, 'PATTERN_EMPTY')) {
      ElMessageBox.alert('已发布的图纸不能保存成空图纸。想清空的话，请先撤回为草稿。', '无法保存', { type: 'warning' })
    }
    return false
  } finally {
    saving.value = false
  }
}

async function onConflict() {
  const reload = await ElMessageBox.confirm(
    `这张图纸已经在其他窗口或设备上被保存过，你这里的版本（v${version.value}）已经过期。` +
      '载入最新版本会丢掉这里未保存的修改；也可以先不刷新，自己记下改动后再刷新。',
    '保存冲突',
    { confirmButtonText: '载入最新版本', cancelButtonText: '暂不刷新', type: 'warning' },
  ).catch(() => false)
  if (reload && patternId.value !== null) await loadPattern(patternId.value)
}

// ---------- 发布 / 撤回 ----------

async function publish() {
  if (beadTotal.value === 0) {
    ElMessage.warning('空图纸不能发布，先画几颗豆子吧')
    return
  }
  // 发布的是服务器上的内容，有未保存的修改要先保存
  if (patternId.value === null || dirty.value) {
    if (!(await save())) return
  }
  statusBusy.value = true
  try {
    const res = await publishPattern(patternId.value!, { quiet: ['PATTERN_EMPTY'] })
    status.value = res.status
    ElMessage.success('已发布到图纸广场')
  } catch (e) {
    if (hasCode(e, 'PATTERN_EMPTY')) ElMessage.warning('空图纸不能发布，先画几颗豆子并保存')
  } finally {
    statusBusy.value = false
  }
}

async function unpublish() {
  const ok = await ElMessageBox.confirm('撤回后图纸只有你自己能看到，可以继续修改后再发布。', '撤回图纸', {
    confirmButtonText: '撤回',
    cancelButtonText: '取消',
    type: 'warning',
  }).catch(() => false)
  if (!ok || patternId.value === null) return
  statusBusy.value = true
  try {
    const res = await unpublishPattern(patternId.value)
    status.value = res.status
    ElMessage.success('已撤回为草稿')
  } catch {
    // 拦截器已提示
  } finally {
    statusBusy.value = false
  }
}

// ---------- 离开确认 / 快捷键 ----------

async function confirmLeave(): Promise<boolean> {
  if (!dirty.value || internalNav) return true
  return ElMessageBox.confirm('有未保存的修改，离开后会丢失。确定离开吗？', '未保存', {
    confirmButtonText: '离开',
    cancelButtonText: '留下',
    type: 'warning',
  })
    .then(() => true)
    .catch(() => false)
}

onBeforeRouteLeave(confirmLeave)
onBeforeRouteUpdate(confirmLeave)

function onBeforeUnload(e: BeforeUnloadEvent) {
  if (dirty.value) e.preventDefault()
}

function onKeyDown(e: KeyboardEvent) {
  const mod = e.ctrlKey || e.metaKey
  if (mod && e.key.toLowerCase() === 's') {
    e.preventDefault()
    save()
    return
  }
  const t = e.target as HTMLElement | null
  if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable)) return
  if (mod && e.key.toLowerCase() === 'z') {
    e.preventDefault()
    if (e.shiftKey) redo()
    else undo()
    return
  }
  if (mod && e.key.toLowerCase() === 'y') {
    e.preventDefault()
    redo()
    return
  }
  if (mod || e.altKey) return
  const found = TOOLS.find((x) => x.shortcut.toLowerCase() === e.key.toLowerCase())
  if (found) tool.value = found.key
}

onMounted(() => {
  window.addEventListener('beforeunload', onBeforeUnload)
  window.addEventListener('keydown', onKeyDown)
})
onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', onBeforeUnload)
  window.removeEventListener('keydown', onKeyDown)
})

function onTitleInput() {
  editSeq++
  refreshDirty()
}

function onBeadSizeChange() {
  editSeq++
  refreshDirty()
}
</script>

<template>
  <div class="editor">
    <el-result v-if="loadError === 'not-found'" icon="info" title="图纸不存在" sub-title="它可能已被删除">
      <template #extra>
        <el-button type="primary" @click="router.push('/mine')">回到我的图纸</el-button>
      </template>
    </el-result>
    <el-result v-else-if="loadError === 'forbidden'" icon="warning" title="只能编辑自己的图纸">
      <template #extra>
        <el-button type="primary" @click="router.push(`/patterns/${route.params.id}`)">查看这张图纸</el-button>
      </template>
    </el-result>

    <template v-else>
      <!-- 顶部：标题、尺寸、保存发布 -->
      <div class="topbar">
        <el-button :icon="Back" text @click="router.push('/mine')">我的图纸</el-button>
        <el-input
          v-model="title"
          class="title-input"
          maxlength="64"
          placeholder="图纸标题"
          @input="onTitleInput"
        />
        <el-tag :type="STATUS_TAG[status]" size="small">{{ STATUS_TEXT[status] }}</el-tag>
        <span v-if="patternId !== null" class="muted small" title="乐观锁版本号，每次保存加 1">v{{ version }}</span>
        <span v-if="dirty" class="dirty">● 未保存</span>

        <div class="spacer" />

        <div class="size">
          <el-input-number v-model="sizeInput.w" :min="MIN_SIZE" :max="MAX_SIZE" size="small" controls-position="right" />
          <span>×</span>
          <el-input-number v-model="sizeInput.h" :min="MIN_SIZE" :max="MAX_SIZE" size="small" controls-position="right" />
          <el-button
            size="small"
            :disabled="sizeInput.w === width && sizeInput.h === height"
            @click="applyResize"
          >
            改尺寸
          </el-button>
        </div>
        <el-select v-model="beadSize" size="small" class="bead-size" @change="onBeadSizeChange">
          <el-option value="STANDARD" label="标准 5mm" />
          <el-option value="MINI" label="迷你 2.6mm" />
        </el-select>
        <el-select :model-value="BRAND" size="small" class="brand" disabled title="第一期只支持 MARD">
          <el-option value="MARD" label="MARD" />
        </el-select>

        <el-button v-if="patternId !== null" :icon="View" size="small" @click="router.push(`/patterns/${patternId}`)">
          详情
        </el-button>
        <el-button type="primary" size="small" :loading="saving" @click="save">保存 (Ctrl+S)</el-button>
        <el-button
          v-if="status === 'DRAFT'"
          type="success"
          size="small"
          :loading="statusBusy"
          :disabled="saving"
          @click="publish"
        >
          发布
        </el-button>
        <el-button v-else-if="status === 'PUBLISHED'" type="warning" size="small" plain :loading="statusBusy" @click="unpublish">
          撤回
        </el-button>
        <el-tooltip v-else content="平台下架的图纸不能自己重新发布" placement="bottom">
          <el-button size="small" disabled>发布</el-button>
        </el-tooltip>
      </div>

      <div v-loading="loading" class="workspace">
        <!-- 左侧：工具 -->
        <div class="toolbar">
          <el-tooltip v-for="t in TOOLS" :key="t.key" :content="`${t.name} (${t.shortcut})`" placement="right">
            <button class="tool" :class="{ active: tool === t.key }" :aria-label="t.name" @click="tool = t.key">
              <svg v-if="t.key === 'brush'" viewBox="0 0 24 24"><path d="M4 20c2.5 0 4-1.5 4-4a2.5 2.5 0 0 1 2.6-2.5L19 5l-2-2-8.5 8.4A2.5 2.5 0 0 1 6 14c-2 0-2 3-2 6z" /></svg>
              <svg v-else-if="t.key === 'eraser'" viewBox="0 0 24 24"><path d="M16 3l5 5-10 10H6l-3-3L16 3zM9 18h12" /><path d="M8 9l7 7" /></svg>
              <svg v-else-if="t.key === 'fill'" viewBox="0 0 24 24"><path d="M5 11l7-7 7 7-7 7-7-7z" /><path d="M5 11h14" /><path d="M20 15s2 2.5 2 4a2 2 0 0 1-4 0c0-1.5 2-4 2-4z" /></svg>
              <svg v-else viewBox="0 0 24 24"><path d="M14 4l6 6-2 2-6-6 2-2z" /><path d="M13 9l-8 8v3h3l8-8" /></svg>
            </button>
          </el-tooltip>
          <div class="divider" />
          <el-tooltip content="撤销 (Ctrl+Z)" placement="right">
            <button class="tool" :disabled="undoCount === 0" aria-label="撤销" @click="undo">
              <el-icon :size="18"><RefreshLeft /></el-icon>
            </button>
          </el-tooltip>
          <el-tooltip content="重做 (Ctrl+Y)" placement="right">
            <button class="tool" :disabled="redoCount === 0" aria-label="重做" @click="redo">
              <el-icon :size="18"><RefreshRight /></el-icon>
            </button>
          </el-tooltip>
          <div class="divider" />
          <el-tooltip content="网格线" placement="right">
            <button class="tool text" :class="{ active: showGrid }" @click="showGrid = !showGrid">#</button>
          </el-tooltip>
          <el-tooltip content="显示色号（放大后可见）" placement="right">
            <button class="tool text" :class="{ active: showCodes }" @click="showCodes = !showCodes">A1</button>
          </el-tooltip>
        </div>

        <!-- 中间：画布 -->
        <div class="stage">
          <PatternCanvas
            :width="width"
            :height="height"
            :grid="grid"
            :palette="palette"
            :revision="revision"
            :show-grid="showGrid"
            :show-codes="showCodes"
            :cursor="CURSORS[tool]"
            editable
            @stroke-start="onStrokeStart"
            @stroke-move="onStrokeMove"
            @stroke-end="finishStroke"
            @hover="(c) => (hover = c)"
          />
          <div class="statusbar">
            <span>{{ width }} × {{ height }}</span>
            <span>{{ beadTotal }} 颗 · {{ usedColorCount }} 色</span>
            <span v-if="hover">
              ({{ hover.x + 1 }}, {{ hover.y + 1 }})
              <template v-if="hoverColor">
                <span class="swatch mini" :style="{ background: hoverColor.hex }" /> {{ hoverColor.code }}
              </template>
              <template v-else>空</template>
            </span>
            <span class="muted hint">滚轮缩放 · 空格 / 右键拖动平移</span>
          </div>
        </div>

        <!-- 右侧：颜色 -->
        <aside class="side">
          <ColorPanel
            v-model:basic-only="basicOnly"
            :palette="palette"
            :counts="counts"
            :current="current"
            :colors="colors"
            :colors-loading="colorsLoading"
            @select="selectColor"
          />
        </aside>
      </div>
    </template>
  </div>
</template>

<style scoped>
.editor {
  height: 100%;
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.topbar {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 14px;
  background: var(--app-surface);
  border-bottom: 1px solid var(--app-border);
  flex-wrap: wrap;
}

.title-input {
  width: 220px;
}

.small {
  font-size: 12px;
}

.dirty {
  font-size: 12px;
  color: var(--el-color-warning);
}

.spacer {
  flex: 1;
}

.size {
  display: flex;
  align-items: center;
  gap: 4px;
}

.size .el-input-number {
  width: 84px;
}

.bead-size {
  width: 110px;
}

.brand {
  width: 84px;
}

.workspace {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 52px minmax(0, 1fr) 320px;
}

.toolbar {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 10px 0;
  background: var(--app-surface);
  border-right: 1px solid var(--app-border);
}

.tool {
  width: 36px;
  height: 36px;
  border-radius: 8px;
  border: 1px solid transparent;
  background: transparent;
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  color: var(--app-text);
}

.tool svg {
  width: 20px;
  height: 20px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.7;
  stroke-linejoin: round;
  stroke-linecap: round;
}

.tool:hover:not(:disabled) {
  background: #f2efe9;
}

.tool.active {
  background: var(--el-color-primary-light-9);
  border-color: var(--el-color-primary-light-5);
  color: var(--el-color-primary);
}

.tool:disabled {
  opacity: 0.35;
  cursor: not-allowed;
}

.tool.text {
  font: 700 13px ui-monospace, Consolas, monospace;
}

.divider {
  width: 24px;
  height: 1px;
  background: var(--app-border);
  margin: 4px 0;
}

.stage {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
}

.stage > :first-child {
  flex: 1;
  min-height: 0;
}

.statusbar {
  display: flex;
  align-items: center;
  gap: 18px;
  height: 30px;
  padding: 0 12px;
  font-size: 12px;
  background: var(--app-surface);
  border-top: 1px solid var(--app-border);
  font-variant-numeric: tabular-nums;
}

.statusbar .hint {
  margin-left: auto;
}

.swatch.mini {
  width: 12px;
  height: 12px;
}

.side {
  background: var(--app-surface);
  border-left: 1px solid var(--app-border);
  min-height: 0;
  overflow: hidden;
}

@media (max-width: 1000px) {
  .workspace {
    grid-template-columns: 52px minmax(0, 1fr) 260px;
  }
}
</style>
