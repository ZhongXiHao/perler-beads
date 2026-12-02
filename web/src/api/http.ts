import axios, { AxiosError, type InternalAxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus'
import type { ErrorCode, FieldError, ProblemDetail } from '@/types/api'
import { getToken } from '@/utils/token'

declare module 'axios' {
  interface AxiosRequestConfig {
    /**
     * 不弹出错误提示。true 表示所有错误都不提示；数组表示这些业务错误码不提示，
     * 由调用方自己处理（例如编辑器对 PATTERN_VERSION_CONFLICT 弹对话框）。
     */
    quiet?: boolean | ErrorCode[]
    /** 收到 401 时是否提示并跳转登录页，默认 true。启动时静默检查登录态用 false */
    authRedirect?: boolean
  }
}

/** 所有接口失败都会 reject 成 ApiError，调用方只看 status 和 code */
export class ApiError extends Error {
  readonly status: number
  readonly code?: string
  readonly detail: string
  readonly errors: FieldError[]

  constructor(status: number, detail: string, code?: string, errors: FieldError[] = []) {
    super(detail)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.detail = detail
    this.errors = errors
  }

  is(code: ErrorCode): boolean {
    return this.code === code
  }

  /** 给用户看的提示：detail 加上字段错误 */
  get userMessage(): string {
    if (this.errors.length === 0) return this.detail
    return `${this.detail}：${this.errors.map((e) => `${e.field} ${e.message}`).join('；')}`
  }
}

export function isApiError(e: unknown): e is ApiError {
  return e instanceof ApiError
}

export function hasCode(e: unknown, code: ErrorCode): e is ApiError {
  return e instanceof ApiError && e.code === code
}

/** 401 时的处理：redirect 为 true 时跳转登录页。由 main.ts 注册，避免这里直接 import router 造成循环依赖 */
type UnauthorizedHandler = (redirect: boolean) => void
let unauthorizedHandler: UnauthorizedHandler = () => {}

export function onUnauthorized(handler: UnauthorizedHandler) {
  unauthorizedHandler = handler
}

export const http = axios.create({
  baseURL: '/api',
  timeout: 15000,
})

http.interceptors.request.use((config: InternalAxiosRequestConfig) => {
  const token = getToken()
  if (token) config.headers.set('Authorization', `Bearer ${token}`)
  return config
})

function isProblemDetail(data: unknown): data is ProblemDetail {
  return typeof data === 'object' && data !== null && 'status' in data
}

/**
 * 框架自身返回的错误没有 code，title 是英文（如 Payload Too Large），按状态码给中文提示。
 * 带 code 的业务错误仍然用后端的 detail。
 */
const STATUS_MESSAGES: Record<number, string> = {
  405: '请求方法不支持',
  413: '文件太大了，图片不能超过 5MB',
  415: '请求格式不支持',
  429: '操作太频繁，请稍后再试',
}

function toApiError(err: AxiosError): ApiError {
  const res = err.response
  if (!res) {
    if (err.code === AxiosError.ECONNABORTED) return new ApiError(0, '请求超时，请稍后重试')
    return new ApiError(0, '网络错误，请检查后端服务是否已启动')
  }
  const data: unknown = res.data
  const statusMessage = STATUS_MESSAGES[res.status]
  if (isProblemDetail(data)) {
    if (!data.code && statusMessage) return new ApiError(res.status, statusMessage, undefined, data.errors ?? [])
    return new ApiError(res.status, data.detail || data.title || `请求失败（${res.status}）`, data.code, data.errors ?? [])
  }
  if (statusMessage) return new ApiError(res.status, statusMessage)
  // 后端没起来时 Vite 代理返回的 5xx 不是 ProblemDetail
  if (res.status >= 500) return new ApiError(res.status, `服务器错误（${res.status}），请检查后端服务`)
  return new ApiError(res.status, `请求失败（${res.status}）`)
}

let lastUnauthorizedToast = 0

http.interceptors.response.use(
  (res) => res,
  (err: unknown) => {
    if (!axios.isAxiosError(err)) return Promise.reject(err)
    const apiError = toApiError(err)
    const config = err.config

    if (apiError.status === 401) {
      const redirect = config?.authRedirect !== false
      // 并发的多个请求同时 401 时只提示一次
      if (redirect && Date.now() - lastUnauthorizedToast > 2000) {
        lastUnauthorizedToast = Date.now()
        ElMessage.warning('登录已过期，请重新登录')
      }
      unauthorizedHandler(redirect)
      return Promise.reject(apiError)
    }

    const quiet = config?.quiet
    const silenced =
      quiet === true || (Array.isArray(quiet) && apiError.code !== undefined && (quiet as string[]).includes(apiError.code))
    if (!silenced) ElMessage.error(apiError.userMessage)
    return Promise.reject(apiError)
  },
)
