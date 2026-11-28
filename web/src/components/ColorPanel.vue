<script setup lang="ts">
/** 编辑器右侧：当前颜色、本图用色（palette）、色卡 */
import { computed, ref } from 'vue'
import { Search } from '@element-plus/icons-vue'
import type { BeadColor } from '@/types/api'
import { MAX_PALETTE } from '@/utils/grid'

const props = defineProps<{
  /** 图纸的 palette，顺序就是存储顺序 */
  palette: readonly BeadColor[]
  /** counts[v]：格子值 v 的数量 */
  counts: Uint32Array
  current: BeadColor | null
  /** 色卡 */
  colors: readonly BeadColor[]
  colorsLoading: boolean
}>()

const basicOnly = defineModel<boolean>('basicOnly', { required: true })

const emit = defineEmits<{ select: [color: BeadColor] }>()

const keyword = ref('')

const visibleColors = computed(() => {
  const k = keyword.value.trim().toUpperCase()
  return k ? props.colors.filter((c) => c.code.toUpperCase().includes(k)) : props.colors
})

const paletteIds = computed(() => new Set(props.palette.map((c) => c.id)))
const unusedCount = computed(() => props.palette.filter((_, i) => props.counts[i + 1] === 0).length)
</script>

<template>
  <div class="color-panel">
    <section class="current">
      <div class="big-swatch" :style="{ background: current?.hex ?? 'transparent' }" :class="{ empty: !current }">
        <span v-if="current" :style="{ color: current.isDark ? '#fff' : '#2b2a28' }">{{ current.code }}</span>
      </div>
      <div>
        <div class="label">当前颜色</div>
        <div v-if="current" class="cur-code">{{ current.code }} <span class="muted">{{ current.hex }}</span></div>
        <div v-else class="muted">从下方色卡选一个颜色</div>
      </div>
    </section>

    <section>
      <div class="section-head">
        <span class="label">本图用色</span>
        <span class="muted small" :class="{ warn: palette.length >= MAX_PALETTE }">{{ palette.length }} / {{ MAX_PALETTE }}</span>
      </div>
      <div v-if="palette.length" class="chips">
        <button
          v-for="(c, i) in palette"
          :key="c.id"
          class="chip"
          :class="{ active: current?.id === c.id, unused: counts[i + 1] === 0 }"
          :title="`${c.code}：${counts[i + 1]} 颗${counts[i + 1] === 0 ? '（未使用，保存时移除）' : ''}`"
          @click="emit('select', c)"
        >
          <span class="swatch" :style="{ background: c.hex }" />
          <span class="chip-code">{{ c.code }}</span>
          <span class="chip-count">{{ counts[i + 1] }}</span>
        </button>
      </div>
      <p v-else class="muted small">还没有颜色，选中色卡里的颜色会加进来</p>
      <p v-if="unusedCount > 0" class="muted small">{{ unusedCount }} 种颜色未使用，保存时会自动移除</p>
    </section>

    <section class="catalog">
      <div class="section-head">
        <span class="label">色卡 · MARD</span>
        <el-radio-group v-model="basicOnly" size="small">
          <el-radio-button :value="true">基础 221</el-radio-button>
          <el-radio-button :value="false">全部 291</el-radio-button>
        </el-radio-group>
      </div>
      <el-input v-model="keyword" size="small" :prefix-icon="Search" placeholder="搜索色号，如 A1、H7" clearable />
      <div v-loading="colorsLoading" class="swatches">
        <button
          v-for="c in visibleColors"
          :key="c.id"
          class="bead"
          :class="{ active: current?.id === c.id, inPalette: paletteIds.has(c.id) }"
          :style="{ background: c.hex, color: c.isDark ? '#fff' : '#2b2a28' }"
          :title="`${c.code} ${c.hex}`"
          @click="emit('select', c)"
        >
          {{ c.code }}
        </button>
        <p v-if="!colorsLoading && visibleColors.length === 0" class="muted small">没有匹配的色号</p>
      </div>
    </section>
  </div>
</template>

<style scoped>
.color-panel {
  display: flex;
  flex-direction: column;
  gap: 16px;
  height: 100%;
  min-height: 0;
  padding: 14px;
}

section {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.label {
  font-size: 13px;
  font-weight: 600;
}

.small {
  font-size: 12px;
  margin: 0;
}

.warn {
  color: var(--el-color-danger);
  font-weight: 600;
}

.current {
  flex-direction: row;
  align-items: center;
  gap: 12px;
}

.big-swatch {
  width: 52px;
  height: 52px;
  border-radius: 10px;
  border: 1px solid rgba(0, 0, 0, 0.15);
  display: flex;
  align-items: center;
  justify-content: center;
  font: 600 13px ui-monospace, Consolas, monospace;
  flex: none;
}

.big-swatch.empty {
  background-image: repeating-linear-gradient(45deg, #eee 0 6px, #fff 6px 12px) !important;
}

.cur-code {
  font-family: ui-monospace, Consolas, monospace;
  margin-top: 2px;
}

.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.chips {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  max-height: 150px;
  overflow-y: auto;
}

.chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 6px 2px 3px;
  border: 1px solid var(--app-border);
  border-radius: 999px;
  background: #fff;
  cursor: pointer;
  font-size: 12px;
}

.chip .swatch {
  width: 14px;
  height: 14px;
}

.chip-code {
  font-family: ui-monospace, Consolas, monospace;
}

.chip-count {
  color: var(--app-text-2);
  font-variant-numeric: tabular-nums;
}

.chip.unused {
  opacity: 0.5;
  border-style: dashed;
}

.chip.active {
  border-color: var(--el-color-primary);
  box-shadow: 0 0 0 1px var(--el-color-primary);
}

.catalog {
  flex: 1;
  min-height: 0;
}

.swatches {
  flex: 1;
  min-height: 120px;
  overflow-y: auto;
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(40px, 1fr));
  gap: 4px;
  align-content: start;
  padding: 2px;
}

.bead {
  height: 28px;
  border: 1px solid rgba(0, 0, 0, 0.12);
  border-radius: 6px;
  font: 600 11px ui-monospace, Consolas, monospace;
  cursor: pointer;
  position: relative;
  padding: 0;
}

.bead:hover {
  transform: scale(1.08);
  z-index: 1;
}

.bead.inPalette::after {
  content: '';
  position: absolute;
  top: 2px;
  right: 2px;
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: currentColor;
  opacity: 0.8;
}

.bead.active {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 1px;
  z-index: 1;
}
</style>
