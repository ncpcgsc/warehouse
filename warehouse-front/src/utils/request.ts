import axios from 'axios'
import { ElMessage } from 'element-plus'
import router from '@/router'

const service = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL ?? '/api',
  timeout: 15000,
  withCredentials: true
})

// 2026-09-02 B4: 允许单个请求标记 skipErrorMsg=true，跳过全局错误弹窗（如未登录探测 currentUser），
// 避免"未登录"场景被当作异常反复弹窗打扰用户。失败仍会 reject，由调用方自行处理。
declare module 'axios' {
  export interface AxiosRequestConfig {
    skipErrorMsg?: boolean
  }
}

// POST请求自动将JSON转为form表单格式（后端用VO接收表单参数）
// 但如果显式设置了 Content-Type: application/json，则跳过转换
service.interceptors.request.use((config) => {
  if (config.method === 'post' && config.data
    && !(config.data instanceof FormData)
    && !(config.data instanceof URLSearchParams)
    && config.headers['Content-Type'] !== 'application/json') {
    const params = new URLSearchParams()
    for (const [key, value] of Object.entries(config.data)) {
      if (value !== null && value !== undefined) {
        params.append(key, String(value))
      }
    }
    config.data = params
  }
  return config
})

// v1.8.64 / ERR-02：后端把「未登录」从 200+code=-1 改为 HTTP 401。
// 原实现只在 error.response.status === 401 时跳转，但该分支永不触发（后端恒 200），
// 叠加 v1.8.60 的闲置 30 分钟超时后，用户在页面内操作只会反复弹「未登录」而不跳登录页。
let authExpiredHandled = false

function friendlyHttpMessage(status?: number): string {
  switch (status) {
    case 400: return '请求参数有误，请检查后重试'
    case 403: return '权限不足，请联系管理员'
    case 404: return '请求的资源不存在'
    case 405: return '请求方式不正确'
    case 408: return '请求超时，请重试'
    case 500: return '服务暂时不可用，请稍后重试'
    case 502:
    case 503:
    case 504: return '服务暂时不可用，请稍后重试'
    default: return '网络异常，请检查网络后重试'
  }
}

service.interceptors.response.use(
  (response) => {
    // 任一次成功响应都视为会话有效，解除 401 去重标记（重新登录后自动复位）
    authExpiredHandled = false
    // blob 响应直接返回（验证码图片等）
    if (response.config.responseType === 'blob') {
      return response.data
    }
    const res = response.data
    // DataGridView: {code: 0, msg: "", count: N, data: [...]}
    // ResultObj: {code: 200|-1, msg: "..."}
    // 业务校验失败仍保持 HTTP 200（不改 109 个页面的既有语义）
    if (res.code === -1) {
      if (!response.config.skipErrorMsg) {
        ElMessage.error(res.msg || '操作失败')
      }
      return Promise.reject(new Error(res.msg))
    }
    return res
  },
  (error) => {
    const status = error.response?.status
    // 非 2xx 的响应体仍是统一 ResultObj：优先显示服务端可读文案，
    // 不再把 axios 的 "Request failed with status code 400" 直接抛给用户。
    const serverMsg = error.response?.data?.msg
    const msg = serverMsg || friendlyHttpMessage(status) || error.message || '网络错误'

    if (status === 401) {
      // 动态 import 避免 request → stores/auth → api/login → request 的模块循环
      import('@/stores/auth').then(({ useAuthStore }) => useAuthStore().$reset())
      if (!authExpiredHandled) {
        authExpiredHandled = true
        if (!error.config?.skipErrorMsg) {
          ElMessage.warning('登录已过期，请重新登录')
        }
        if (router.currentRoute.value.path !== '/login') {
          router.replace('/login')
        }
      }
      return Promise.reject(error)
    }

    if (!error.config?.skipErrorMsg) {
      ElMessage.error(msg)
    }
    return Promise.reject(error)
  }
)

export default service
