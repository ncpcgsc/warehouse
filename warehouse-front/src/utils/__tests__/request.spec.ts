import { describe, it, expect, vi, beforeEach } from 'vitest'

/**
 * v1.8.75 / P1-2：`utils/request.ts` 拦截器行为基线。
 *
 * <p>为什么先测这里：这是前端**所有** API 调用的唯一出口，承载 6 类关键语义
 * （POST 自动转表单、blob 直返、业务失败 code=-1、401 跳登录与去重、HTTP 错误友好文案、
 * skipErrorMsg 静默）。此前前端零自动化测试，这六条语义只能靠人工点页面验证。
 *
 * <p>断言纪律：期望值由测试独立给出，不断言"实现等于实现"。
 */

const messageError = vi.fn()
const messageWarning = vi.fn()
const routerReplace = vi.fn()
const authReset = vi.fn()
const routeState = { path: '/dashboard' }

vi.mock('element-plus', () => ({
  ElMessage: {
    error: (...args: unknown[]) => messageError(...args),
    warning: (...args: unknown[]) => messageWarning(...args)
  }
}))

vi.mock('@/router', () => ({
  default: {
    currentRoute: { value: routeState },
    replace: (...args: unknown[]) => routerReplace(...args)
  }
}))

vi.mock('@/stores/auth', () => ({
  useAuthStore: () => ({ $reset: () => authReset() })
}))

type Adapter = (config: any) => Promise<any>

let service: any

async function loadService() {
  vi.resetModules()
  const mod = await import('@/utils/request')
  service = mod.default
  return service
}

/** 成功响应 adapter：回显 config 以便断言请求侧转换结果。 */
function okAdapter(data: unknown, captured?: any[]) {
  const adapter: Adapter = async (config: any) => {
    captured?.push(config)
    return {
      data,
      status: 200,
      statusText: 'OK',
      headers: {},
      config
    }
  }
  return adapter
}

/** 错误响应 adapter：直接 reject，模拟 axios 的 error 分支。 */
function errAdapter(status: number, body: unknown) {
  const adapter: Adapter = async (config: any) => {
    const error: any = new Error(`Request failed with status code ${status}`)
    error.config = config
    error.isAxiosError = true
    error.response = {
      status,
      statusText: 'Error',
      headers: {},
      config,
      data: body
    }
    return Promise.reject(error)
  }
  return adapter
}

beforeEach(async () => {
  messageError.mockClear()
  messageWarning.mockClear()
  routerReplace.mockClear()
  authReset.mockClear()
  routeState.path = '/dashboard'
  await loadService()
})

describe('请求拦截器：POST 自动转表单', () => {
  // 注意：拦截器把对象转成 URLSearchParams 后，axios 的 transformRequest 会再序列化成
  // query string 才交给 adapter。因此断言统一用 URLSearchParams 解析 adapter 收到的字符串，
  // 这与后端实际收到的表单内容等价。
  it('★ 普通对象会被转成表单（后端用 VO 接收表单参数）', async () => {
    const captured: any[] = []
    service.defaults.adapter = okAdapter({ code: 200, msg: 'ok' }, captured)

    await service.post('/goods/addGoods', { goodsname: '轴承', number: 3 })

    const sent = new URLSearchParams(captured[0].data)
    expect(sent.get('goodsname')).toBe('轴承')
    expect(sent.get('number')).toBe('3')
    // 反向断言：不能是 JSON（否则后端 VO 绑定不到）
    expect(String(captured[0].data)).not.toContain('{')
  })

  it('★ null / undefined 字段不写入表单', async () => {
    const captured: any[] = []
    service.defaults.adapter = okAdapter({ code: 200 }, captured)

    await service.post('/goods/addGoods', { a: 1, b: null, c: undefined, d: 'x' })

    const sent = new URLSearchParams(captured[0].data)
    expect(sent.has('b')).toBe(false)
    expect(sent.has('c')).toBe(false)
    expect(sent.get('a')).toBe('1')
    expect(sent.get('d')).toBe('x')
  })

  it('★ 显式 Content-Type: application/json 时不转换（保持 JSON 体）', async () => {
    const captured: any[] = []
    service.defaults.adapter = okAdapter({ code: 200 }, captured)

    await service.post('/x', { a: 1 }, { headers: { 'Content-Type': 'application/json' } })

    expect(captured[0].data).not.toBeInstanceOf(URLSearchParams)
    expect(JSON.parse(String(captured[0].data))).toEqual({ a: 1 })
  })

  it('★ FormData 原样透传（文件上传不被转表单）', async () => {
    const captured: any[] = []
    service.defaults.adapter = okAdapter({ code: 200 }, captured)

    const fd = new FormData()
    fd.append('file', 'x')
    await service.post('/file/upload', fd)

    expect(captured[0].data).toBeInstanceOf(FormData)
  })

  it('★ GET 请求不做转换', async () => {
    const captured: any[] = []
    service.defaults.adapter = okAdapter({ code: 0, data: [] }, captured)

    await service.get('/goods/loadAllGoods', { params: { page: 1 } })

    expect(captured[0].data).toBeUndefined()
  })
})

describe('响应拦截器：成功分支', () => {
  it('★ blob 响应直接返回 data（验证码等二进制）', async () => {
    service.defaults.adapter = okAdapter(new Blob(['img']))

    const res = await service.get('/captcha', { responseType: 'blob' })

    expect(res).toBeInstanceOf(Blob)
  })

  it('★ DataGridView（code=0）原样返回整个业务体', async () => {
    const body = { code: 0, msg: '', count: 2, data: [{ id: 1 }, { id: 2 }] }
    service.defaults.adapter = okAdapter(body)

    const res = await service.get('/goods/loadAllGoods')

    expect(res).toEqual(body)
    expect(messageError).not.toHaveBeenCalled()
  })

  it('★ code=-1 视为业务失败：弹错误并 reject', async () => {
    service.defaults.adapter = okAdapter({ code: -1, msg: '库存不足' })

    await expect(service.post('/outbound/addOutbound', { a: 1 })).rejects.toThrow('库存不足')
    expect(messageError).toHaveBeenCalledWith('库存不足')
  })

  it('★ code=-1 且未带 msg 时使用兜底文案', async () => {
    service.defaults.adapter = okAdapter({ code: -1 })

    await expect(service.post('/x', {})).rejects.toThrow()
    expect(messageError).toHaveBeenCalledWith('操作失败')
  })

  it('★ skipErrorMsg 时业务失败不弹窗但仍 reject', async () => {
    service.defaults.adapter = okAdapter({ code: -1, msg: '未登录' })

    await expect(
      service.get('/login/currentUser', { skipErrorMsg: true } as any)
    ).rejects.toThrow('未登录')
    expect(messageError).not.toHaveBeenCalled()
  })
})

describe('响应拦截器：错误分支', () => {
  it('★ 401：重置登录态并跳转登录页', async () => {
    service.defaults.adapter = errAdapter(401, { code: -1, msg: '未登录' })

    await expect(service.get('/goods/loadAllGoods')).rejects.toBeTruthy()

    expect(authReset).toHaveBeenCalledTimes(1)
    expect(routerReplace).toHaveBeenCalledWith('/login')
    expect(messageWarning).toHaveBeenCalledWith('登录已过期，请重新登录')
  })

  it('★ 401 去重：连续两次只跳转一次（避免重复弹窗与路由抖动）', async () => {
    service.defaults.adapter = errAdapter(401, { msg: '未登录' })

    await expect(service.get('/a')).rejects.toBeTruthy()
    await expect(service.get('/b')).rejects.toBeTruthy()

    expect(routerReplace).toHaveBeenCalledTimes(1)
    expect(messageWarning).toHaveBeenCalledTimes(1)
    expect(authReset).toHaveBeenCalledTimes(2)
  })

  it('★ 成功响应会复位 401 去重标记（重新登录后再次过期仍要提示）', async () => {
    service.defaults.adapter = errAdapter(401, { msg: '未登录' })
    await expect(service.get('/a')).rejects.toBeTruthy()
    expect(routerReplace).toHaveBeenCalledTimes(1)

    service.defaults.adapter = okAdapter({ code: 0, data: [] })
    await service.get('/b')

    service.defaults.adapter = errAdapter(401, { msg: '未登录' })
    await expect(service.get('/c')).rejects.toBeTruthy()

    expect(routerReplace).toHaveBeenCalledTimes(2)
  })

  it('★ 已在登录页时不再 replace（避免路由循环）', async () => {
    routeState.path = '/login'
    service.defaults.adapter = errAdapter(401, { msg: '未登录' })

    await expect(service.get('/a')).rejects.toBeTruthy()

    expect(routerReplace).not.toHaveBeenCalled()
  })

  it('★ 401 且 skipErrorMsg：不弹过期提示', async () => {
    service.defaults.adapter = errAdapter(401, { msg: '未登录' })

    await expect(service.get('/a', { skipErrorMsg: true } as any)).rejects.toBeTruthy()

    expect(messageWarning).not.toHaveBeenCalled()
  })

  it('★ 500 优先显示服务端可读文案', async () => {
    service.defaults.adapter = errAdapter(500, { code: -1, msg: '库存流水写入失败' })

    await expect(service.post('/x', {})).rejects.toBeTruthy()

    expect(messageError).toHaveBeenCalledWith('库存流水写入失败')
  })

  it('★ 500 无服务端文案时回落友好文案（不把 axios 原文抛给用户）', async () => {
    service.defaults.adapter = errAdapter(500, {})

    await expect(service.post('/x', {})).rejects.toBeTruthy()

    expect(messageError).toHaveBeenCalledWith('服务暂时不可用，请稍后重试')
  })

  it('★ 403 / 404 / 405 各有独立友好文案', async () => {
    const cases: Array<[number, string]> = [
      [403, '权限不足，请联系管理员'],
      [404, '请求的资源不存在'],
      [405, '请求方式不正确']
    ]
    for (const [status, expected] of cases) {
      messageError.mockClear()
      service.defaults.adapter = errAdapter(status, {})
      await expect(service.get('/x')).rejects.toBeTruthy()
      expect(messageError).toHaveBeenCalledWith(expected)
    }
  })

  it('★ skipErrorMsg 时非 401 错误不弹窗但仍 reject', async () => {
    service.defaults.adapter = errAdapter(500, { msg: 'boom' })

    await expect(service.get('/x', { skipErrorMsg: true } as any)).rejects.toBeTruthy()

    expect(messageError).not.toHaveBeenCalled()
  })
})
