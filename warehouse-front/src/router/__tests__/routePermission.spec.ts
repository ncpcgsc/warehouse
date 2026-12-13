import { describe, it, expect } from 'vitest'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'

/**
 * v1.8.81 / 前端测试补齐（第三层·契约）：ROUTE_PERMISSION 与后端白名单对齐。
 *
 * ★红线背景：历史上多次出现「前端路由漏配 → 页面可进、接口被拦 → 用户看到空白页」
 *   或「前后端都不配 → 整条链路 fail-open」的事故（category、operation-log、
 *   transfer/stocktaking、inventorySnapshot 都是真实案例）。本断言把"前端每条
 *   entity 权限的实体都必须在后端 PERMISSIONED_ENTITIES 白名单里"固化为契约。
 *
 * 口径细节：后端存在"entity 名 ≠ percode 前缀"的特化（loginfo 实体的权限码是 info:*），
 *   这里用 ALLOWED_PERCODE_PREFIX 显式登记，期望值独立给出，不绑定实现细节。
 */
const routerSrc = readFileSync(resolve(__dirname, '../../router/index.ts'), 'utf-8')
const backendMapping = readFileSync(
  resolve(__dirname, '../../../../warehouse-back/src/main/java/com/sunlee/sys/config/RbacPercodeMapping.java'),
  'utf-8',
)

/** 从后端源码提取 PERMISSIONED_ENTITIES 集合（Set.of(...) 内的字符串字面量，注释已剔除） */
const backendEntities = (() => {
  const marker = 'PERMISSIONED_ENTITIES = Set.of('
  const start = backendMapping.indexOf(marker)
  if (start < 0) return new Set<string>()
  const tail = backendMapping.slice(start + marker.length)
  const block = tail.slice(0, tail.indexOf(');')).replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/[^\n]*/g, '')
  return new Set(Array.from(block.matchAll(/"([a-zA-Z][a-zA-Z0-9]*)"/g)).map((m) => m[1]))
})()

/** 从前端源码提取 ROUTE_PERMISSION 表体的真实权限码（逐行、跳过注释行） */
const routePerms = (() => {
  const marker = 'const ROUTE_PERMISSION: Record<string, string> = {'
  const start = routerSrc.indexOf(marker)
  if (start < 0) return [] as string[]
  const tail = routerSrc.slice(start + marker.length)
  const block = tail.slice(0, tail.indexOf('\n}'))
  const out: string[] = []
  for (const line of block.split('\n')) {
    if (line.trim().startsWith('//')) continue
    const m = line.match(/'[^']+':\s*'([^']+)'/)
    if (m) out.push(m[1])
  }
  return out
})()

/** entity 名 → 允许的 percode 前缀特化（后端 loginfo 实体用 info:* 权限码） */
const ALLOWED_PERCODE_PREFIX: Record<string, string> = { loginfo: 'info' }

describe('ROUTE_PERMISSION 契约', () => {
  it('前端权限表非空且后端白名单可解析（活性断言）', () => {
    expect(routePerms.length).toBeGreaterThan(10)
    expect(backendEntities.size).toBeGreaterThan(10)
  })

  it('每条权限码的实体都在后端 PERMISSIONED_ENTITIES 白名单中（含前缀特化）', () => {
    const entityByPrefix = new Map<string, string>()
    for (const e of backendEntities) entityByPrefix.set(ALLOWED_PERCODE_PREFIX[e] ?? e, e)
    const missing = routePerms.filter((code) => {
      const prefix = code.split(':')[0]
      return !entityByPrefix.has(prefix)
    })
    expect(missing, `这些前端权限前缀在后端白名单中无对应实体：${missing.join(', ')}`).toEqual([])
  })

  it('关键历史漏配页面仍在表中（防回退）', () => {
    const requiredRoutes = [
      '/system/operation-log', '/business/category', '/business/transfer',
      '/business/stocktaking', '/business/month-end-snapshot', '/system/data-recovery',
    ]
    for (const r of requiredRoutes) {
      expect(routerSrc, `路由 ${r} 不得从权限表移除`).toContain(`'${r}':`)
    }
  })

  it('报表分析页统一复用 report:view（口径一致）', () => {
    const analysisRoutes = ['/business/inport-analysis', '/business/goods-analysis',
      '/business/monthly-summary', '/business/unified-query']
    for (const r of analysisRoutes) {
      expect(routerSrc).toContain(`'${r}': 'report:view'`)
    }
  })
})
