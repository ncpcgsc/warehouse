import request from '@/utils/request'

export function login(data: { loginname: string; pwd: string }) {
  return request.post('/login/login', data)
}

// 2026-09-02 B4: 透传 axios config，供调用方标记 skipErrorMsg（未登录探测不弹窗）
export function currentUser(config?: Record<string, any>) {
  return request.get('/login/currentUser', config)
}

export function logout() {
  return request.post('/login/logout')
}
