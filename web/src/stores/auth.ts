import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import * as userApi from '@/api/user'
import type { Me } from '@/types/api'
import { clearToken, getToken, setToken } from '@/utils/token'

export const useAuthStore = defineStore('auth', () => {
  const token = ref<string | null>(getToken())
  const me = ref<Me | null>(null)
  const isLoggedIn = computed(() => token.value !== null)

  let loadingMe: Promise<Me | null> | null = null

  /** 有 token 但还没拿到用户信息时请求一次 /user/me；并发调用共用一个请求 */
  function ensureMe(): Promise<Me | null> {
    if (!token.value) return Promise.resolve(null)
    if (me.value) return Promise.resolve(me.value)
    loadingMe ??= userApi
      .getMe(true)
      .then((m) => (me.value = m))
      .catch(() => null)
      .finally(() => (loadingMe = null))
    return loadingMe
  }

  async function login(phone: string, code: string) {
    const res = await userApi.login({ phone, code })
    setToken(res.token)
    token.value = res.token
    me.value = null
    await ensureMe()
  }

  async function logout() {
    try {
      if (token.value) await userApi.logout()
    } finally {
      clear()
    }
  }

  /** 只清本地登录态（401 时调用） */
  function clear() {
    clearToken()
    token.value = null
    me.value = null
  }

  return { token, me, isLoggedIn, ensureMe, login, logout, clear }
})
