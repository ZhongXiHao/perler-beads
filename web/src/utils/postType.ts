import type { PatternStatus, PostType } from '@/types/api'

/** 发帖时选中的图纸 */
export interface PickedPattern {
  id: number
  title: string
  width: number
  height: number
  beadCount: number
  colorCount: number
  status: PatternStatus
  /** 是不是当前用户自己的图纸 */
  mine: boolean
}

export type FieldRule = 'required' | 'optional' | 'forbidden'

export interface PostTypeMeta {
  label: string
  /** 发帖页的说明 */
  hint: string
  pattern: FieldRule
  shop: FieldRule
  minImages: number
  /** 引用的图纸必须是自己的 */
  patternMustBeOwn: boolean
  tag: 'primary' | 'success' | 'warning'
}

export const MAX_POST_IMAGES = 9

/** 和后端 PostType 的字段规则一一对应，前端先校验一遍，后端仍会返回 POST_FIELDS_INVALID 兜底 */
export const POST_TYPES: Record<PostType, PostTypeMeta> = {
  PATTERN_SHARE: {
    label: '发布图纸',
    hint: '分享自己画的图纸。必须选一张自己的图纸，草稿会在发帖前先发布。',
    pattern: 'required',
    shop: 'forbidden',
    minImages: 0,
    patternMustBeOwn: true,
    tag: 'primary',
  },
  SHOWCASE: {
    label: '晒成品',
    hint: '晒拼好的作品，至少 1 张图片。可以关联照着拼的图纸（别人的也行）。',
    pattern: 'optional',
    shop: 'forbidden',
    minImages: 1,
    patternMustBeOwn: false,
    tag: 'success',
  },
  SHOP_VISIT: {
    label: '探店打卡',
    hint: '在拼豆店里拼豆的打卡。必须选店铺，可以关联图纸。',
    pattern: 'optional',
    shop: 'required',
    minImages: 0,
    patternMustBeOwn: false,
    tag: 'warning',
  },
}

export const POST_TYPE_KEYS = Object.keys(POST_TYPES) as PostType[]

export function isPostType(v: unknown): v is PostType {
  return typeof v === 'string' && v in POST_TYPES
}
