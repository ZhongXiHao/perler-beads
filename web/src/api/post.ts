import type { AxiosRequestConfig } from 'axios'
import { http } from './http'
import type {
  Comment,
  LikeResult,
  NewCommentRequest,
  NewPostRequest,
  PageQuery,
  PageResult,
  Post,
  PostListQuery,
  ScrollQuery,
  ScrollResult,
  UploadedImage,
  UserBrief,
} from '@/types/api'

type Opts = Pick<AxiosRequestConfig, 'quiet'>

/** 本地先挡一次，省掉一次注定 413 的上传；后端的限制以 application.yaml 为准 */
export const MAX_IMAGE_BYTES = 5 * 1024 * 1024
export const ACCEPTED_IMAGE_TYPES = 'image/jpeg,image/png,image/webp'

/** 上传一张图片，201。multipart，字段名 file；后端按文件头判断格式 */
export async function uploadImage(file: File, opts: Opts = {}): Promise<UploadedImage> {
  const form = new FormData()
  form.append('file', file)
  // 不手动设 Content-Type：浏览器要自己带上 multipart 的 boundary
  const res = await http.post<UploadedImage>('/uploads/images', form, { ...opts, timeout: 60000 })
  return res.data
}

/** 发帖，201，body 就是帖子详情 */
export async function createPost(body: NewPostRequest, opts: Opts = {}): Promise<Post> {
  const res = await http.post<Post>('/posts', body, opts)
  return res.data
}

export async function getPost(id: number, opts: Opts = {}): Promise<Post> {
  const res = await http.get<Post>(`/posts/${id}`, opts)
  return res.data
}

/** 软删除，204 */
export async function deletePost(id: number, opts: Opts = {}): Promise<void> {
  await http.delete(`/posts/${id}`, opts)
}

/** 最新帖子，按 id 倒序，可按类型、作者筛选 */
export async function listPosts(query: PostListQuery): Promise<PageResult<Post>> {
  const res = await http.get<PageResult<Post>>('/posts', { params: query })
  return res.data
}

/** 热门帖子榜 */
export async function listHotPosts(query: PageQuery): Promise<PageResult<Post>> {
  const res = await http.get<PageResult<Post>>('/posts/hot', { params: query })
  return res.data
}

/** 关注的人发的帖子，滚动分页，要登录 */
export async function listFeed(query: ScrollQuery): Promise<ScrollResult<Post>> {
  const res = await http.get<ScrollResult<Post>>('/posts/feed', { params: query })
  return res.data
}

/** 点赞，幂等 */
export async function likePost(id: number, opts: Opts = {}): Promise<LikeResult> {
  const res = await http.put<LikeResult>(`/posts/${id}/like`, null, opts)
  return res.data
}

/** 取消点赞，幂等 */
export async function unlikePost(id: number, opts: Opts = {}): Promise<LikeResult> {
  const res = await http.delete<LikeResult>(`/posts/${id}/like`, opts)
  return res.data
}

/** 最早点赞的 5 个用户 */
export async function listLikers(id: number, opts: Opts = {}): Promise<UserBrief[]> {
  const res = await http.get<UserBrief[]>(`/posts/${id}/likes`, opts)
  return res.data
}

/** 发表一级评论，201，body 是这条评论 */
export async function createComment(postId: number, body: NewCommentRequest, opts: Opts = {}): Promise<Comment> {
  const res = await http.post<Comment>(`/posts/${postId}/comments`, body, opts)
  return res.data
}

/** 评论列表，按时间正序；帖子已删除时 404 */
export async function listComments(postId: number, query: PageQuery, opts: Opts = {}): Promise<PageResult<Comment>> {
  const res = await http.get<PageResult<Comment>>(`/posts/${postId}/comments`, { ...opts, params: query })
  return res.data
}

/** 删除评论（评论作者或帖子作者），204 */
export async function deleteComment(id: number, opts: Opts = {}): Promise<void> {
  await http.delete(`/comments/${id}`, opts)
}
