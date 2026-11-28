import type { PatternStatus } from '@/types/api'

const dateTimeFormat = new Intl.DateTimeFormat('zh-CN', {
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  hour12: false,
})

/** 后端返回 UTC（带 Z），按浏览器本地时区显示 */
export function formatTime(iso: string | null | undefined): string {
  if (!iso) return '-'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  return dateTimeFormat.format(d).replace(/\//g, '-')
}

export const STATUS_TEXT: Record<PatternStatus, string> = {
  DRAFT: '草稿',
  PUBLISHED: '已发布',
  OFF_SHELF: '已下架',
}

export const STATUS_TAG: Record<PatternStatus, 'info' | 'success' | 'danger'> = {
  DRAFT: 'info',
  PUBLISHED: 'success',
  OFF_SHELF: 'danger',
}
