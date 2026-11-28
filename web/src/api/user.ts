import { http } from './http'
import type { LoginRequest, LoginResponse, Me, SendCodeRequest } from '@/types/api'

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
