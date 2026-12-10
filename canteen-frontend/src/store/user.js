import { defineStore } from 'pinia'
import { login as loginApi, register as registerApi, getProfile as getProfileApi } from '@/api/auth'
import { getToken, setToken, clearToken } from '@/api/request'

const USER_KEY = 'canteen_user'

/**
 * 读取本地缓存的登录用户。
 * 缓存可能被写坏（写入过程中断、旧版本格式变更、用户手动改动等），
 * 直接在 state 初始化里 JSON.parse 会抛错，导致 Pinia 初始化失败 → 整站白屏。
 * 这里做兜底：解析失败就清掉脏数据并当作未登录处理。
 */
function readSavedUser() {
  try {
    const raw = localStorage.getItem(USER_KEY)
    return raw ? JSON.parse(raw) : null
  } catch {
    localStorage.removeItem(USER_KEY)
    return null
  }
}

export const useUserStore = defineStore('user', {
  state: () => ({
    token: getToken(),
    userInfo: readSavedUser()
  }),

  getters: {
    isLogin: state => !!state.token,
    isAdmin: state => !!state.userInfo && state.userInfo.role === 'ADMIN',
    isMerchant: state => !!state.userInfo && state.userInfo.role === 'MERCHANT',
    userId: state => (state.userInfo ? state.userInfo.id : null),
    nickname: state => (state.userInfo ? state.userInfo.realName : '')
  },

  actions: {
    async login(payload) {
      const body = await loginApi(payload)
      this.token = body.data.token
      this.userInfo = body.data.userInfo
      setToken(this.token)
      localStorage.setItem(USER_KEY, JSON.stringify(this.userInfo))
      return this.userInfo
    },

    async register(payload) {
      await registerApi(payload)
    },

    async fetchProfile() {
      const body = await getProfileApi()
      this.userInfo = body.data
      localStorage.setItem(USER_KEY, JSON.stringify(this.userInfo))
      return this.userInfo
    },

    logout() {
      this.token = ''
      this.userInfo = null
      clearToken()
      localStorage.removeItem(USER_KEY)
    }
  }
})
