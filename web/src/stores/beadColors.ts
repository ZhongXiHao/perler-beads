import { defineStore } from 'pinia'
import { ref } from 'vue'
import { listBeadColors } from '@/api/pattern'
import type { BeadColor, Brand } from '@/types/api'

/** 色卡几乎不变，按「品牌 + 系列」缓存在内存里 */
export const useBeadColorStore = defineStore('beadColors', () => {
  const cache = ref<Record<string, BeadColor[]>>({})
  const pending = new Map<string, Promise<BeadColor[]>>()

  /** basicOnly：true 只要基础系列（MARD 221 色），false 要全部（291 色） */
  function load(brand: Brand, basicOnly: boolean): Promise<BeadColor[]> {
    const key = `${brand}:${basicOnly ? 1 : 'all'}`
    const hit = cache.value[key]
    if (hit) return Promise.resolve(hit)
    let p = pending.get(key)
    if (!p) {
      p = listBeadColors(basicOnly ? { brand, series: 1 } : { brand })
        .then((colors) => {
          cache.value[key] = colors
          return colors
        })
        .finally(() => pending.delete(key))
      pending.set(key, p)
    }
    return p
  }

  return { load }
})
