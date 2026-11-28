// grid / palette 的纯函数。约定见 docs 接口文档「palette 与 grid」：
// grid 是 width × height 个字节，行优先，index = y * width + x；
// 0 是空格子，v ≥ 1 对应 palette[v - 1]，所以 palette 最多 255 色。

export const MAX_PALETTE = 255
export const MIN_SIZE = 1
export const MAX_SIZE = 256

/** Base64 → Uint8Array（Jackson 对 byte[] 的默认序列化是标准 Base64） */
export function decodeGrid(base64: string): Uint8Array {
  const bin = atob(base64)
  const out = new Uint8Array(bin.length)
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i)
  return out
}

/** Uint8Array → Base64。分块拼字符串，避免 String.fromCharCode(...大数组) 爆栈 */
export function encodeGrid(grid: Uint8Array): string {
  let bin = ''
  const CHUNK = 0x8000
  for (let i = 0; i < grid.length; i += CHUNK) {
    bin += String.fromCharCode(...grid.subarray(i, i + CHUNK))
  }
  return btoa(bin)
}

/** 每个格子值的出现次数，counts[v]；counts[0] 是空格子数 */
export function countValues(grid: Uint8Array): Uint32Array {
  const counts = new Uint32Array(256)
  for (let i = 0; i < grid.length; i++) counts[grid[i]!]!++
  return counts
}

export function beadCount(grid: Uint8Array): number {
  let n = 0
  for (let i = 0; i < grid.length; i++) if (grid[i] !== 0) n++
  return n
}

/**
 * 去掉 palette 里没用到的颜色，并重新映射格子值。
 * 保留下来的颜色保持原来的相对顺序（palette 顺序有意义）。
 * 返回新的 palette 和 grid，不修改入参。
 */
export function compactPalette<T>(palette: readonly T[], grid: Uint8Array): { palette: T[]; grid: Uint8Array } {
  const counts = countValues(grid)
  const remap = new Uint8Array(256) // 旧值 → 新值，0 仍是 0
  const next: T[] = []
  for (let i = 0; i < palette.length; i++) {
    if (counts[i + 1]! > 0) {
      next.push(palette[i]!)
      remap[i + 1] = next.length
    }
  }
  if (next.length === palette.length) return { palette: next, grid: grid.slice() }
  const out = new Uint8Array(grid.length)
  for (let i = 0; i < grid.length; i++) out[i] = remap[grid[i]!]!
  return { palette: next, grid: out }
}

/**
 * 两张图的每个格子颜色是否完全相同。比较的是格子对应的色号 id，而不是下标：
 * palette 顺序不同、或者多了没用到的颜色，只要画面一样就算相同。
 * 两个 grid 的长度要和同一个 width × height 对应，调用方先比较宽高。
 */
export function sameCells(
  aGrid: Uint8Array,
  aPaletteIds: readonly number[],
  bGrid: Uint8Array,
  bPaletteIds: readonly number[],
): boolean {
  if (aGrid.length !== bGrid.length) return false
  for (let i = 0; i < aGrid.length; i++) {
    const a = aGrid[i]!
    const b = bGrid[i]!
    if (a === 0 && b === 0) continue
    if (a === 0 || b === 0 || aPaletteIds[a - 1] !== bPaletteIds[b - 1]) return false
  }
  return true
}

/** 改尺寸：以左上角为锚点，多出来的部分裁掉，不够的补 0 */
export function resizeGrid(grid: Uint8Array, w: number, h: number, nw: number, nh: number): Uint8Array {
  const out = new Uint8Array(nw * nh)
  const cw = Math.min(w, nw)
  const ch = Math.min(h, nh)
  for (let y = 0; y < ch; y++) {
    out.set(grid.subarray(y * w, y * w + cw), y * nw)
  }
  return out
}

/** 改尺寸会丢掉多少颗豆子 */
export function beadsLostByResize(grid: Uint8Array, w: number, h: number, nw: number, nh: number): number {
  let lost = 0
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      if ((x >= nw || y >= nh) && grid[y * w + x] !== 0) lost++
    }
  }
  return lost
}

/** 4 邻接的油漆桶填充，原地修改，返回改动的格子数 */
export function floodFill(grid: Uint8Array, w: number, h: number, x: number, y: number, value: number): number {
  const start = y * w + x
  const target = grid[start]
  if (target === undefined || target === value) return 0
  const stack = [start]
  let changed = 0
  while (stack.length > 0) {
    const i = stack.pop()!
    if (grid[i] !== target) continue
    grid[i] = value
    changed++
    const cx = i % w
    const cy = (i - cx) / w
    if (cx > 0) stack.push(i - 1)
    if (cx < w - 1) stack.push(i + 1)
    if (cy > 0) stack.push(i - w)
    if (cy < h - 1) stack.push(i + w)
  }
  return changed
}

/** 两个格子之间的直线（Bresenham），鼠标移动很快时补上中间跳过的格子 */
export function lineCells(x0: number, y0: number, x1: number, y1: number): Array<[number, number]> {
  const cells: Array<[number, number]> = []
  const dx = Math.abs(x1 - x0)
  const dy = -Math.abs(y1 - y0)
  const sx = x0 < x1 ? 1 : -1
  const sy = y0 < y1 ? 1 : -1
  let err = dx + dy
  let x = x0
  let y = y0
  for (;;) {
    cells.push([x, y])
    if (x === x1 && y === y1) break
    const e2 = 2 * err
    if (e2 >= dy) {
      err += dy
      x += sx
    }
    if (e2 <= dx) {
      err += dx
      y += sy
    }
  }
  return cells
}
