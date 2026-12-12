// 后端接口的数据类型，字段和 api/ 里的 record 一一对应。
// 时间字段都是带 Z 的 UTC ISO 8601 字符串，显示时用 utils/format.ts 转成本地时区。

/** RFC 9457 ProblemDetail，后端所有错误响应的格式 */
export interface ProblemDetail {
  type?: string
  title?: string
  status: number
  detail?: string
  instance?: string
  /** 业务错误码；框架自身的错误（405、415 等）没有这个字段 */
  code?: string
  /** 字段校验错误，只有 @Valid 校验失败时才有 */
  errors?: FieldError[]
}

export interface FieldError {
  field: string
  message: string
}

/** 本项目用到的业务错误码。前端只按 code 分支，不解析 detail 文字 */
export type ErrorCode =
  | 'BAD_REQUEST'
  | 'UNAUTHORIZED'
  | 'FORBIDDEN'
  | 'NOT_FOUND'
  | 'TOO_MANY_REQUESTS'
  | 'INTERNAL_ERROR'
  | 'USER_CODE_INVALID'
  | 'USER_NOT_FOUND'
  | 'USER_FOLLOW_SELF'
  | 'PATTERN_NOT_FOUND'
  | 'PATTERN_FORBIDDEN'
  | 'PATTERN_VERSION_CONFLICT'
  | 'PATTERN_STATUS_INVALID'
  | 'PATTERN_EMPTY'
  | 'PATTERN_GRID_INVALID'
  | 'PATTERN_PALETTE_INVALID'
  | 'POST_NOT_FOUND'
  | 'POST_FORBIDDEN'
  | 'POST_FIELDS_INVALID'
  | 'POST_PATTERN_INVALID'
  | 'POST_SHOP_INVALID'
  | 'POST_IMAGES_INVALID'
  | 'COMMENT_NOT_FOUND'
  | 'COMMENT_FORBIDDEN'
  | 'UPLOAD_FILE_INVALID'

export interface PageResult<T> {
  items: T[]
  total: number
}

/** 滚动分页（关注 Feed）。下一页把 minTime 作为 max、offset 原样带上；只有 minTime 为 0 才表示没有更多 */
export interface ScrollResult<T> {
  /** 可能为空但后面还有：这一页的帖子全被过滤掉了（已删除或已取关） */
  items: T[]
  minTime: number
  offset: number
}

export interface ScrollQuery {
  /** 第一页不传 */
  max?: number
  /** 第一页不传 */
  offset?: number
  size?: number
}

export interface PageQuery {
  /** 从 1 开始 */
  page?: number
  /** 默认 20，最大 50 */
  size?: number
}

// ---------- 用户 ----------

export interface SendCodeRequest {
  phone: string
}

export interface LoginRequest {
  phone: string
  code: string
}

export interface LoginResponse {
  token: string
}

export interface Me {
  id: number
  nickName: string
  icon: string
  role: number
}

export interface UserBrief {
  id: number
  nickName: string
  icon: string
}

/** GET /users/{id}，用户主页顶部 */
export interface UserProfile extends UserBrief {
  introduce: string
  fanCount: number
  followeeCount: number
  /** 当前访问者是否关注了他；匿名、看自己时为 false */
  followed: boolean
}

/** 关注列表、粉丝列表、共同关注的一项 */
export interface UserCard extends UserBrief {
  /** 当前访问者是否关注了这个人，不是对方是否关注了我；匿名、列表里是自己时为 false */
  followed: boolean
}

/** 关注 / 取关的结果 */
export interface FollowResult {
  followed: boolean
  /** 对方最新的粉丝数 */
  fanCount: number
}

// ---------- 色卡 ----------

export interface BeadColor {
  id: number
  code: string
  /** 形如 #FAF4C8 */
  hex: string
  /** 深色豆子，上面的文字用白色 */
  isDark: boolean
  /** 1 是基础系列；图纸详情的 palette 里可能为 null */
  series?: number | null
}

/** 第一期只有 MARD */
export type Brand = 'MARD'

export interface BeadColorQuery {
  brand: Brand
  /** 1 只返回基础系列（221 色）；不传返回全部（291 色） */
  series?: 1
}

// ---------- 图纸 ----------

export type PatternStatus = 'DRAFT' | 'PUBLISHED' | 'OFF_SHELF'
export type BeadSize = 'MINI' | 'STANDARD'
export type PatternStyle = 'UNCATEGORIZED'

/** POST /patterns 的请求体 */
export interface PatternContent {
  title: string
  width: number
  height: number
  beadSize?: BeadSize
  brand: Brand
  style?: PatternStyle
  /** bead_color.id 数组，1~255 个，不重复，顺序有意义：格子值 v 对应 palette[v - 1] */
  palette: number[]
  /** width × height 字节，行优先，Base64 编码 */
  grid: string
}

/** PUT /patterns/{id} 的请求体 */
export interface UpdatePatternRequest extends PatternContent {
  /** 上次读到的版本号（乐观锁） */
  version: number
}

/** 图纸详情：GET /patterns/{id}，以及新建、保存、发布、撤回的响应 */
export interface PatternDetail {
  id: number
  title: string
  width: number
  height: number
  beadSize: BeadSize
  brand: Brand
  style: PatternStyle
  status: PatternStatus
  version: number
  beadCount: number
  colorCount: number
  favorites: number
  refCount: number
  thumbnailUrl: string
  author: UserBrief
  /** 已展开成色号详情，顺序和存储一致 */
  palette: BeadColor[]
  /** Base64 */
  grid: string
  /** 当前用户是否收藏过，匿名为 false */
  favorited: boolean
  /** 首次发布时间；从没发布过的草稿为 null，撤回后保留、再发布不变 */
  publishTime: string | null
  createTime: string
  updateTime: string
}

/** 「我的图纸」列表项 */
export interface PatternSummary {
  id: number
  title: string
  width: number
  height: number
  beadCount: number
  colorCount: number
  favorites: number
  refCount: number
  status: PatternStatus
  thumbnailUrl: string
  updateTime: string
}

/** 公开列表和热门榜的一项：没有 status（一定是已发布），多了 author、publishTime、favorited */
export interface PatternListItem {
  id: number
  title: string
  width: number
  height: number
  beadCount: number
  colorCount: number
  favorites: number
  refCount: number
  thumbnailUrl: string
  /** 首次发布时间，列表里一定不为 null；公开列表按它倒序 */
  publishTime: string
  createTime: string
  updateTime: string
  author: UserBrief
  /** 当前用户是否收藏过，匿名为 false */
  favorited: boolean
}

/** 收藏 / 取消收藏的结果 */
export interface FavoriteResult {
  favorited: boolean
  favorites: number
}

/**
 * 「我的收藏」的一项。按 state 判断：HIDDEN（被撤回或平台下架）只有 id、state、favoriteTime；
 * 已删除的图纸后端已过滤。
 */
export type FavoriteItem =
  | {
      id: number
      state: 'VISIBLE'
      title: string
      width: number
      height: number
      beadCount: number
      colorCount: number
      favorites: number
      refCount: number
      thumbnailUrl: string
      author: UserBrief
      favoriteTime: string
    }
  | { id: number; state: 'HIDDEN'; favoriteTime: string }

export interface MinePatternQuery extends PageQuery {
  status?: PatternStatus
}

/** GET /patterns/{id}/colors */
export interface ColorUsage {
  beadCount: number
  items: ColorUsageItem[]
}

export interface ColorUsageItem {
  colorId: number
  code: string
  hex: string
  /** 实际用量 */
  count: number
  /** 建议采购量 = ceil(count × 1.05) */
  purchase: number
}

// ---------- 上传 ----------

export interface UploadedImage {
  /** 相对路径，带 /api，直接放进 img src，发帖时原样放进 images */
  url: string
}

// ---------- 店铺 ----------

export interface ShopBrief {
  id: number
  name: string
  /** 商圈，如「五角场」 */
  area: string
}

// ---------- 帖子 ----------

/** PATTERN_SHARE 发布图纸、SHOWCASE 晒成品、SHOP_VISIT 探店打卡 */
export type PostType = 'PATTERN_SHARE' | 'SHOWCASE' | 'SHOP_VISIT'

/** 帖子里引用的图纸对当前访问者的状态 */
export type PatternRefState = 'VISIBLE' | 'HIDDEN' | 'DELETED'

/**
 * 帖子里的图纸卡片。按 state 判断显示什么，不要按有没有 title 判断：
 * HIDDEN / DELETED 时只有 id 和 state。
 */
export type PatternRef =
  | {
      id: number
      state: 'VISIBLE'
      title: string
      width: number
      height: number
      beadCount: number
      colorCount: number
      thumbnailUrl: string
    }
  | { id: number; state: 'HIDDEN' | 'DELETED' }

/** 帖子详情，也是列表的每一项 */
export interface Post {
  id: number
  type: PostType
  title: string
  content: string
  images: string[]
  author: UserBrief
  /** 没有关联图纸时为 null */
  pattern: PatternRef | null
  /** 没有关联店铺时为 null */
  shop: ShopBrief | null
  likeCount: number
  commentCount: number
  /** 当前用户是否点过赞，匿名为 false */
  liked: boolean
  createTime: string
}

/** POST /posts。字段规则随 type 变化，见 POST_TYPE_RULES */
export interface NewPostRequest {
  type: PostType
  title: string
  content?: string
  images?: string[]
  patternId?: number | null
  shopId?: number | null
}

export interface PostListQuery extends PageQuery {
  type?: PostType
  authorId?: number
}

/** 点赞 / 取消点赞的结果 */
export interface LikeResult {
  liked: boolean
  likeCount: number
}

export interface Comment {
  id: number
  content: string
  author: UserBrief
  createTime: string
}

export interface NewCommentRequest {
  content: string
}
