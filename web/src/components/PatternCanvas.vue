<script setup lang="ts">
/**
 * 图纸画布：原生 Canvas 2D，支持缩放、平移、网格线、色号。
 *
 * 渲染方式：先把整张图按「1 格 = 1 像素」写进离屏 canvas 的 ImageData，
 * 再用 drawImage 放大到屏幕（关闭平滑），256 × 256 也只是一次 putImageData + 一次 drawImage；
 * 网格线和色号只画可见范围内的格子。
 *
 * grid 由父组件原地修改（Uint8Array 不放进响应式），改完把 revision 加 1 通知重绘。
 * editable 时左键绘制，通过 stroke-* 事件把格子坐标交给父组件；
 * 中键、右键或按住空格拖动是平移。只读时左键拖动就是平移。
 */
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { FullScreen, Minus, Plus } from '@element-plus/icons-vue'
import type { BeadColor } from '@/types/api'
import { lineCells } from '@/utils/grid'

const props = withDefaults(
  defineProps<{
    width: number
    height: number
    grid: Uint8Array
    /** palette[i] 对应格子值 i + 1 */
    palette: readonly BeadColor[]
    /** grid 被原地修改后加 1 */
    revision?: number
    showGrid?: boolean
    showCodes?: boolean
    editable?: boolean
    /** editable 时的鼠标样式 */
    cursor?: string
  }>(),
  { revision: 0, showGrid: true, showCodes: false, editable: false, cursor: 'crosshair' },
)

const emit = defineEmits<{
  'stroke-start': [x: number, y: number]
  'stroke-move': [x: number, y: number]
  'stroke-end': []
  hover: [cell: { x: number; y: number } | null]
}>()

const MIN_SCALE = 1
const MAX_SCALE = 80
/** 格子大于这个像素才画网格线 */
const GRID_MIN_SCALE = 5
/** 格子大于这个像素才画色号 */
const CODE_MIN_SCALE = 16

const wrap = ref<HTMLDivElement>()
const canvas = ref<HTMLCanvasElement>()
const zoomText = ref('100%')
const cursorStyle = ref('default')

let ctx: CanvasRenderingContext2D | null = null
let dpr = 1
let cssW = 0
let cssH = 0
/** scale：每格多少 CSS 像素；ox / oy：图纸左上角在画布里的位置 */
const view = { scale: 10, ox: 0, oy: 0 }
let fitted = false

const offscreen = document.createElement('canvas')
const offCtx = offscreen.getContext('2d')!
let rafId = 0
let hover: { x: number; y: number } | null = null

// ---------- 渲染 ----------

function parseHex(hex: string): [number, number, number] {
  const n = parseInt(hex.replace('#', ''), 16)
  return [(n >> 16) & 255, (n >> 8) & 255, n & 255]
}

/** 把 grid 写进离屏 canvas，1 格 1 像素 */
function rebuild() {
  const { width: w, height: h, grid, palette } = props
  if (offscreen.width !== w || offscreen.height !== h) {
    offscreen.width = w
    offscreen.height = h
  }
  const lut = new Uint8Array(256 * 3)
  palette.forEach((c, i) => lut.set(parseHex(c.hex), (i + 1) * 3))
  const img = offCtx.createImageData(w, h)
  const data = img.data
  const n = Math.min(grid.length, w * h)
  for (let i = 0; i < n; i++) {
    const v = grid[i]!
    if (v === 0) continue // 空格子保持透明，露出底色
    const o = i * 4
    const p = v * 3
    data[o] = lut[p]!
    data[o + 1] = lut[p + 1]!
    data[o + 2] = lut[p + 2]!
    data[o + 3] = 255
  }
  offCtx.putImageData(img, 0, 0)
}

function requestDraw() {
  if (rafId) return
  rafId = requestAnimationFrame(() => {
    rafId = 0
    draw()
  })
}

function draw() {
  if (!ctx) return
  const { width: w, height: h, grid, palette } = props
  const { scale: s, ox, oy } = view
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
  ctx.fillStyle = '#f7f5f1'
  ctx.fillRect(0, 0, cssW, cssH)

  const bw = w * s
  const bh = h * s
  // 底板 + 阴影
  ctx.save()
  ctx.shadowColor = 'rgba(0,0,0,0.12)'
  ctx.shadowBlur = 12
  ctx.shadowOffsetY = 2
  ctx.fillStyle = '#ffffff'
  ctx.fillRect(ox, oy, bw, bh)
  ctx.restore()

  // 空格子画浅色棋盘格，和白色豆子区分开
  drawEmptyPattern(ox, oy, bw, bh, s)

  ctx.imageSmoothingEnabled = false
  ctx.drawImage(offscreen, ox, oy, bw, bh)

  // 可见范围内的格子
  const x0 = Math.max(0, Math.floor(-ox / s))
  const y0 = Math.max(0, Math.floor(-oy / s))
  const x1 = Math.min(w, Math.ceil((cssW - ox) / s))
  const y1 = Math.min(h, Math.ceil((cssH - oy) / s))

  if (props.showGrid && s >= GRID_MIN_SCALE && x1 > x0 && y1 > y0) {
    const hair = 1 / dpr
    const snap = (v: number) => Math.round(v * dpr) / dpr + hair / 2
    const minor = new Path2D()
    const major = new Path2D()
    for (let x = x0; x <= x1; x++) {
      const p = x % 10 === 0 ? major : minor
      const px = snap(ox + x * s)
      p.moveTo(px, oy + y0 * s)
      p.lineTo(px, oy + y1 * s)
    }
    for (let y = y0; y <= y1; y++) {
      const p = y % 10 === 0 ? major : minor
      const py = snap(oy + y * s)
      p.moveTo(ox + x0 * s, py)
      p.lineTo(ox + x1 * s, py)
    }
    ctx.lineWidth = hair
    ctx.strokeStyle = 'rgba(0,0,0,0.14)'
    ctx.stroke(minor)
    // 每 10 格一条粗线，方便数格子
    ctx.lineWidth = Math.max(hair, 1.2)
    ctx.strokeStyle = 'rgba(0,0,0,0.38)'
    ctx.stroke(major)
  }

  if (props.showCodes && s >= CODE_MIN_SCALE) {
    ctx.font = `600 ${Math.floor(s * 0.34)}px ui-monospace, Consolas, monospace`
    ctx.textAlign = 'center'
    ctx.textBaseline = 'middle'
    for (let y = y0; y < y1; y++) {
      for (let x = x0; x < x1; x++) {
        const v = grid[y * w + x]!
        if (v === 0) continue
        const c = palette[v - 1]
        if (!c) continue
        ctx.fillStyle = c.isDark ? '#ffffff' : '#2b2a28'
        ctx.fillText(c.code, ox + (x + 0.5) * s, oy + (y + 0.5) * s + 0.5)
      }
    }
  }

  // 边框
  ctx.lineWidth = 1
  ctx.strokeStyle = 'rgba(0,0,0,0.45)'
  ctx.strokeRect(ox - 0.5, oy - 0.5, bw + 1, bh + 1)

  // 悬停格子
  if (props.editable && hover) {
    ctx.lineWidth = 2
    ctx.strokeStyle = '#d94f3a'
    ctx.strokeRect(ox + hover.x * s + 1, oy + hover.y * s + 1, s - 2, s - 2)
  }
}

let checker: CanvasPattern | null = null
function drawEmptyPattern(ox: number, oy: number, bw: number, bh: number, s: number) {
  if (!ctx) return
  if (s < 4) {
    ctx.fillStyle = '#eceae5'
    ctx.fillRect(ox, oy, bw, bh)
    return
  }
  if (!checker) {
    const tile = document.createElement('canvas')
    tile.width = 2
    tile.height = 2
    const t = tile.getContext('2d')!
    t.fillStyle = '#f1efea'
    t.fillRect(0, 0, 2, 2)
    t.fillStyle = '#e6e3dc'
    t.fillRect(0, 0, 1, 1)
    t.fillRect(1, 1, 1, 1)
    checker = ctx.createPattern(tile, 'repeat')
  }
  if (!checker) return
  // 棋盘格的一格 = 图纸的一格
  checker.setTransform(new DOMMatrix([s, 0, 0, s, ox, oy]))
  ctx.imageSmoothingEnabled = false
  ctx.fillStyle = checker
  ctx.fillRect(ox, oy, bw, bh)
}

// ---------- 视图 ----------

function updateZoomText() {
  zoomText.value = `${Math.round(view.scale * 10)}%`
}

function clampScale(s: number) {
  return Math.min(MAX_SCALE, Math.max(MIN_SCALE, s))
}

/** 适应窗口：整张图纸居中显示 */
function fit() {
  if (cssW === 0 || cssH === 0) return
  const pad = 32
  const s = clampScale(Math.min((cssW - pad * 2) / props.width, (cssH - pad * 2) / props.height))
  view.scale = s
  view.ox = Math.round((cssW - props.width * s) / 2)
  view.oy = Math.round((cssH - props.height * s) / 2)
  fitted = true
  updateZoomText()
  requestDraw()
}

/** 以 (cx, cy) 为中心缩放，默认是画布中心 */
function zoomBy(factor: number, cx = cssW / 2, cy = cssH / 2) {
  const s = clampScale(view.scale * factor)
  const k = s / view.scale
  view.ox = cx - (cx - view.ox) * k
  view.oy = cy - (cy - view.oy) * k
  view.scale = s
  updateZoomText()
  requestDraw()
}

defineExpose({ fit, zoomBy })

function resize() {
  const el = wrap.value
  const cv = canvas.value
  if (!el || !cv) return
  const rect = el.getBoundingClientRect()
  cssW = Math.floor(rect.width)
  cssH = Math.floor(rect.height)
  dpr = window.devicePixelRatio || 1
  cv.width = Math.max(1, Math.round(cssW * dpr))
  cv.height = Math.max(1, Math.round(cssH * dpr))
  cv.style.width = `${cssW}px`
  cv.style.height = `${cssH}px`
  if (!fitted) fit()
  else requestDraw()
}

// ---------- 交互 ----------

type Drag =
  | { kind: 'pan'; startX: number; startY: number; ox: number; oy: number }
  | { kind: 'paint'; started: boolean; last: { x: number; y: number } | null }

let drag: Drag | null = null
let spaceDown = false

function localPoint(e: PointerEvent | WheelEvent) {
  const rect = canvas.value!.getBoundingClientRect()
  return { x: e.clientX - rect.left, y: e.clientY - rect.top }
}

function hitCell(px: number, py: number): { x: number; y: number } | null {
  const x = Math.floor((px - view.ox) / view.scale)
  const y = Math.floor((py - view.oy) / view.scale)
  if (x < 0 || y < 0 || x >= props.width || y >= props.height) return null
  return { x, y }
}

function refreshCursor() {
  if (drag?.kind === 'pan') cursorStyle.value = 'grabbing'
  else if (!props.editable || spaceDown) cursorStyle.value = 'grab'
  else cursorStyle.value = props.cursor
}

function onPointerDown(e: PointerEvent) {
  const cv = canvas.value!
  cv.setPointerCapture(e.pointerId)
  const p = localPoint(e)
  const wantPan = !props.editable || e.button === 1 || e.button === 2 || spaceDown
  if (wantPan) {
    drag = { kind: 'pan', startX: p.x, startY: p.y, ox: view.ox, oy: view.oy }
  } else if (e.button === 0) {
    drag = { kind: 'paint', started: false, last: null }
    paintAt(p.x, p.y)
  }
  refreshCursor()
  e.preventDefault()
}

function paintAt(px: number, py: number) {
  if (drag?.kind !== 'paint') return
  const cell = hitCell(px, py)
  if (!cell) {
    // 移出图纸再移回来时不连线
    drag.last = null
    return
  }
  if (!drag.started) {
    drag.started = true
    emit('stroke-start', cell.x, cell.y)
  } else if (drag.last) {
    if (drag.last.x === cell.x && drag.last.y === cell.y) return
    // 鼠标移动快时补上中间的格子
    for (const [x, y] of lineCells(drag.last.x, drag.last.y, cell.x, cell.y).slice(1)) emit('stroke-move', x, y)
  } else {
    emit('stroke-move', cell.x, cell.y)
  }
  drag.last = cell
}

function setHover(cell: { x: number; y: number } | null) {
  if (cell?.x === hover?.x && cell?.y === hover?.y) return
  hover = cell
  emit('hover', cell)
  if (props.editable) requestDraw()
}

function onPointerMove(e: PointerEvent) {
  const p = localPoint(e)
  setHover(hitCell(p.x, p.y))
  if (!drag) return
  if (drag.kind === 'pan') {
    view.ox = drag.ox + (p.x - drag.startX)
    view.oy = drag.oy + (p.y - drag.startY)
    requestDraw()
  } else {
    // 合并事件里的中间点，快速划线不丢格子
    const events = typeof e.getCoalescedEvents === 'function' ? e.getCoalescedEvents() : [e]
    for (const ce of events.length ? events : [e]) {
      const cp = localPoint(ce)
      paintAt(cp.x, cp.y)
    }
  }
}

function onPointerUp(e: PointerEvent) {
  if (canvas.value?.hasPointerCapture(e.pointerId)) canvas.value.releasePointerCapture(e.pointerId)
  if (drag?.kind === 'paint' && drag.started) emit('stroke-end')
  drag = null
  refreshCursor()
}

function onPointerLeave() {
  if (!drag) setHover(null)
}

function onWheel(e: WheelEvent) {
  e.preventDefault()
  const p = localPoint(e)
  // 触控板捏合时 deltaY 很小、带 ctrlKey，统一按指数缩放
  const factor = Math.exp(-e.deltaY * (e.ctrlKey ? 0.01 : 0.0015))
  zoomBy(factor, p.x, p.y)
}

function isTyping(e: KeyboardEvent) {
  const t = e.target as HTMLElement | null
  return !!t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.isContentEditable)
}

function onKeyDown(e: KeyboardEvent) {
  if (e.code === 'Space' && props.editable && !isTyping(e)) {
    if (!spaceDown) {
      spaceDown = true
      refreshCursor()
    }
    e.preventDefault()
  }
}

function onKeyUp(e: KeyboardEvent) {
  if (e.code === 'Space') {
    spaceDown = false
    refreshCursor()
  }
}

// ---------- 生命周期 ----------

let ro: ResizeObserver | null = null

onMounted(() => {
  ctx = canvas.value!.getContext('2d')
  rebuild()
  ro = new ResizeObserver(resize)
  ro.observe(wrap.value!)
  resize()
  refreshCursor()
  canvas.value!.addEventListener('wheel', onWheel, { passive: false })
  window.addEventListener('keydown', onKeyDown)
  window.addEventListener('keyup', onKeyUp)
})

onBeforeUnmount(() => {
  ro?.disconnect()
  cancelAnimationFrame(rafId)
  canvas.value?.removeEventListener('wheel', onWheel)
  window.removeEventListener('keydown', onKeyDown)
  window.removeEventListener('keyup', onKeyUp)
})

watch(
  () => [props.revision, props.palette, props.grid] as const,
  () => {
    rebuild()
    requestDraw()
  },
)

// 尺寸变了重新适应窗口
watch(
  () => [props.width, props.height] as const,
  () => {
    rebuild()
    fit()
  },
)

watch(() => [props.showGrid, props.showCodes] as const, requestDraw)
watch(() => [props.editable, props.cursor] as const, refreshCursor)
</script>

<template>
  <div ref="wrap" class="pattern-canvas">
    <canvas
      ref="canvas"
      :style="{ cursor: cursorStyle }"
      @pointerdown="onPointerDown"
      @pointermove="onPointerMove"
      @pointerup="onPointerUp"
      @pointercancel="onPointerUp"
      @pointerleave="onPointerLeave"
      @contextmenu.prevent
    />
    <div class="zoom">
      <el-button-group size="small">
        <el-button :icon="Minus" title="缩小" @click="zoomBy(1 / 1.25)" />
        <el-button class="zoom-text" title="适应窗口" @click="fit">{{ zoomText }}</el-button>
        <el-button :icon="Plus" title="放大" @click="zoomBy(1.25)" />
        <el-button :icon="FullScreen" title="适应窗口" @click="fit" />
      </el-button-group>
    </div>
  </div>
</template>

<style scoped>
.pattern-canvas {
  position: relative;
  width: 100%;
  height: 100%;
  min-height: 200px;
  overflow: hidden;
  background: #f7f5f1;
}

canvas {
  display: block;
  touch-action: none;
  user-select: none;
}

.zoom {
  position: absolute;
  right: 12px;
  bottom: 12px;
}

.zoom-text {
  min-width: 64px;
  font-variant-numeric: tabular-nums;
}
</style>
