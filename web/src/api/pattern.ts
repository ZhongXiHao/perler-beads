import type { AxiosRequestConfig } from 'axios'
import { http } from './http'
import type {
  BeadColor,
  BeadColorQuery,
  ColorUsage,
  MinePatternQuery,
  PageQuery,
  PageResult,
  PatternContent,
  PatternDetail,
  PatternListItem,
  PatternSummary,
  UpdatePatternRequest,
} from '@/types/api'

type Opts = Pick<AxiosRequestConfig, 'quiet'>

/** 色卡，已按展示顺序排好 */
export async function listBeadColors(query: BeadColorQuery): Promise<BeadColor[]> {
  const res = await http.get<BeadColor[]>('/bead-colors', { params: query })
  return res.data
}

/** 新建草稿，201，body 就是详情（含 id、version） */
export async function createPattern(body: PatternContent, opts: Opts = {}): Promise<PatternDetail> {
  const res = await http.post<PatternDetail>('/patterns', body, opts)
  return res.data
}

export async function getPattern(id: number, opts: Opts = {}): Promise<PatternDetail> {
  const res = await http.get<PatternDetail>(`/patterns/${id}`, opts)
  return res.data
}

/** 整张保存内容，带 version 乐观锁；成功后响应里的 version 已加 1 */
export async function updatePattern(id: number, body: UpdatePatternRequest, opts: Opts = {}): Promise<PatternDetail> {
  const res = await http.put<PatternDetail>(`/patterns/${id}`, body, opts)
  return res.data
}

export async function publishPattern(id: number, opts: Opts = {}): Promise<PatternDetail> {
  const res = await http.post<PatternDetail>(`/patterns/${id}/publish`, null, opts)
  return res.data
}

export async function unpublishPattern(id: number, opts: Opts = {}): Promise<PatternDetail> {
  const res = await http.post<PatternDetail>(`/patterns/${id}/unpublish`, null, opts)
  return res.data
}

/** 软删除，204 */
export async function deletePattern(id: number, opts: Opts = {}): Promise<void> {
  await http.delete(`/patterns/${id}`, opts)
}

export async function getPatternColors(id: number, opts: Opts = {}): Promise<ColorUsage> {
  const res = await http.get<ColorUsage>(`/patterns/${id}/colors`, opts)
  return res.data
}

export async function listMyPatterns(query: MinePatternQuery): Promise<PageResult<PatternSummary>> {
  const res = await http.get<PageResult<PatternSummary>>('/patterns/mine', { params: query })
  return res.data
}

export async function listPublicPatterns(query: PageQuery): Promise<PageResult<PatternListItem>> {
  const res = await http.get<PageResult<PatternListItem>>('/patterns', { params: query })
  return res.data
}
