import { defineStore } from 'pinia'
import { login as loginApi, currentUser as currentUserApi, logout as logoutApi } from '@/api/login'
import type { User } from '@/types/user'
import type { TreeNode } from '@/types/api'

export const useAuthStore = defineStore('auth', {
  state: () => ({
    user: null as User | null,
    menus: [] as TreeNode[],
    permissions: [] as string[],
    isLoggedIn: false
  }),
  actions: {
    async login(loginname: string, pwd: string) {
      const res: any = await loginApi({ loginname, pwd })
      if (res.code === 200) {
        await this.fetchCurrentUser()
      }
      return res
    },
    async fetchCurrentUser() {
      try {
        // 2026-09-02 B4: 该接口常用于"未登录探测登录态"，未登录返回 code=-1 属预期分支，
        // 标记 skipErrorMsg 避免被全局拦截器弹窗（仍会 reject，由路由守卫 catch 后跳登录页）。
        const res: any = await currentUserApi({ skipErrorMsg: true })
        if (res && res.code === 200) {
          this.user = res.user || null
          this.menus = res.menus || []
          this.permissions = res.permissions || []
          this.isLoggedIn = true
        } else {
          console.error('currentUser返回异常:', res)
          throw new Error(res?.msg || '获取用户信息失败')
        }
      } catch (e) {
        console.warn('fetchCurrentUser失败(未登录属常态):', e)
        this.user = null
        this.menus = []
        this.permissions = []
        this.isLoggedIn = false
        throw e
      }
    },
    async logout() {
      try {
        await logoutApi()
      } finally {
        this.user = null
        this.menus = []
        this.permissions = []
        this.isLoggedIn = false
      }
    }
  }
})
