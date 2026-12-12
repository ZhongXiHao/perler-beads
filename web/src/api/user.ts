import type { AxiosRequestConfig } from 'axios'
import { http } from './http'
import type {
  FollowResult,
  LoginRequest,
  LoginResponse,
  Me,
  PageQuery,
  PageResult,
  SendCodeRequest,
  UserCard,
  UserProfile,
} from '@/types/api'

type Opts = Pick<AxiosRequestConfig, 'quiet' | 'authRedirect'>

/** 发送验证码，204。开发阶段验证码打在后端日志里 */
export async function sendCode(body: SendCodeRequest): Promise<void> {
  await http.post('/user/code', body)
}

export async function login(body: LoginRequest): Promise<LoginResponse> {
  const res = await http.post<LoginResponse>('/user/login', body, { quiet: ['USER_CODE_INVALID'] })
  return res.data
}

/** silent：启动时检查登录态，token 过期就静默清掉，不提示也不跳转 */
export async function getMe(silent = false): Promise<Me> {
  const res = await http.get<Me>('/user/me', silent ? { quiet: true, authRedirect: false } : {})
  return res.data
}

export async function logout(): Promise<void> {
  await http.post('/user/logout', null, { quiet: true, authRedirect: false })
}

/** 用户主页信息，公开 */
export async function getUser(id: number, opts: Opts = {}): Promise<UserProfile> {
  const res = await http.get<UserProfile>(`/users/${id}`, opts)
  return res.data
}

/** 关注，幂等 */
export async function followUser(id: number, opts: Opts = {}): Promise<FollowResult> {
  const res = await http.put<FollowResult>(`/users/${id}/follow`, null, opts)
  return res.data
}

/** 取关，幂等 */
export async function unfollowUser(id: number, opts: Opts = {}): Promise<FollowResult> {
  const res = await http.delete<FollowResult>(`/users/${id}/follow`, opts)
  return res.data
}

/** 他关注的人，最近关注的在前，公开 */
export async function listFollowees(id: number, query: PageQuery, opts: Opts = {}): Promise<PageResult<UserCard>> {
  const res = await http.get<PageResult<UserCard>>(`/users/${id}/followees`, { ...opts, params: query })
  return res.data
}

/** 他的粉丝，最近关注的在前，公开 */
export async function listFans(id: number, query: PageQuery, opts: Opts = {}): Promise<PageResult<UserCard>> {
  const res = await http.get<PageResult<UserCard>>(`/users/${id}/fans`, { ...opts, params: query })
  return res.data
}

/** 我和他都关注的人，要登录；不分页，最多 100 个 */
export async function listCommonFollows(id: number, opts: Opts = {}): Promise<UserCard[]> {
  const res = await http.get<UserCard[]>(`/users/${id}/common-follows`, opts)
  return res.data
}
