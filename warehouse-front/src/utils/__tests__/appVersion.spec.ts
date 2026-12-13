import { describe, it, expect } from 'vitest'
import {
  APP_VERSION_PLACEHOLDER,
  UNRESOLVED_VERSION,
  parsePomVersion,
  resolveAppVersion,
  injectVersionIntoHtml,
  assertVersionInHtml
} from '@/utils/appVersion'

/**
 * v1.8.83 / 版本串可核验性修复的前端断言。
 *
 * <p>期望值全部由测试独立给出（样本 pom 按真实 warehouse-back/pom.xml 的结构手写，
 * 版本号与当前交付版无耦合），不从实现反推，避免恒真断言。
 *
 * <p>覆盖两类历史坑：
 * ① 取到 spring-boot-starter-parent 的版本（v1.8.61）——靠"剔除 <parent> 块"防回归；
 * ② 读不到版本时静默回落 0.0.0（v1.8.61 的 fail-open）——靠 fail-closed 防回归。
 */

/** 与真实 pom 同构：parent 在前并带版本，项目版本在后 */
const POM_WITH_PARENT = `<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>3.5.5</version>
    <relativePath/>
  </parent>
  <groupId>com.sunlee</groupId>
  <artifactId>warehouse</artifactId>
  <version>1.8.83</version>
  <name>warehouse</name>
</project>`

/** 只有 parent、没有项目自身 version 的残缺 pom */
const POM_PARENT_ONLY = `<project>
  <parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>3.5.5</version>
  </parent>
  <artifactId>warehouse</artifactId>
</project>`

describe('parsePomVersion', () => {
  it('取项目自身版本，而不是 parent 的版本', () => {
    expect(parsePomVersion(POM_WITH_PARENT)).toBe('1.8.83')
  })

  it('只有 parent 时返回 null（不得把 3.5.5 当成应用版本）', () => {
    expect(parsePomVersion(POM_PARENT_ONLY)).toBeNull()
  })

  it('空文本 / 无 version 标签时返回 null', () => {
    expect(parsePomVersion('')).toBeNull()
    expect(parsePomVersion('<project><artifactId>warehouse</artifactId></project>')).toBeNull()
  })

  it('去掉 version 标签内空白（制表符/换行）', () => {
    expect(parsePomVersion('<project>\n\t<version>\t9.9.9 \n</version></project>')).toBe('9.9.9')
  })
})

describe('resolveAppVersion', () => {
  it('正常 pom 返回版本号', () => {
    expect(resolveAppVersion(POM_WITH_PARENT)).toBe('1.8.83')
  })

  it('解析不到版本时抛错（禁静默产出）', () => {
    expect(() => resolveAppVersion(POM_PARENT_ONLY, 'warehouse-back/pom.xml')).toThrow(
      /无法从 warehouse-back\/pom\.xml 解析/
    )
  })

  it('版本为哨兵值 0.0.0 时抛错（v1.8.61 的 fail-open 回退口子已封）', () => {
    expect(() => resolveAppVersion('<project><version>0.0.0</version></project>')).toThrow(
      new RegExp(UNRESOLVED_VERSION.replace(/\./g, '\\.'))
    )
  })
})

describe('injectVersionIntoHtml', () => {
  const HTML = `<head>
  <meta name="theme-color" content="#2563eb">
  <meta name="app-version" content="${APP_VERSION_PLACEHOLDER}" />
</head>`

  it('占位符被替换为真实版本，且不残留占位符', () => {
    const out = injectVersionIntoHtml(HTML, '1.8.83')
    expect(out).toContain('name="app-version" content="1.8.83"')
    expect(out).not.toContain(APP_VERSION_PLACEHOLDER)
    // 其余 meta 不受影响
    expect(out).toContain('name="theme-color" content="#2563eb"')
  })

  it('多处 meta 占位符全部替换', () => {
    const out = injectVersionIntoHtml(
      `<meta name="app-version" content="${APP_VERSION_PLACEHOLDER}" /><meta name="app-version" content="${APP_VERSION_PLACEHOLDER}" />`,
      '2.0.1'
    )
    expect(out).toBe('<meta name="app-version" content="2.0.1" /><meta name="app-version" content="2.0.1" />')
  })

  it('缺少 meta 时抛错（防有人删掉 meta 退回旧状态）', () => {
    expect(() => injectVersionIntoHtml('<head></head>', '1.8.83')).toThrow(
      /缺少 <meta name="app-version" content="%APP_VERSION%">/
    )
  })

  it('只有注释里出现占位符、没有 meta 时也抛错（v1.8.83 拦截实验实测的掩盖口子）', () => {
    expect(() =>
      injectVersionIntoHtml(`<!-- 版本占位 ${APP_VERSION_PLACEHOLDER} 由构建期替换 -->\n<head></head>`, '1.8.83')
    ).toThrow(/缺少 <meta name="app-version"/)
  })
})

describe('assertVersionInHtml', () => {
  const OK_HTML = '<meta name="app-version" content="1.8.83" />'

  it('带正确版本串时通过', () => {
    expect(() => assertVersionInHtml(OK_HTML, '1.8.83')).not.toThrow()
  })

  it('缺 meta 时抛错', () => {
    expect(() => assertVersionInHtml('<head></head>', '1.8.83')).toThrow(/缺少 name="app-version"/)
  })

  it('版本串不符时抛错（防止拿到旧构建产物）', () => {
    expect(() => assertVersionInHtml('<meta name="app-version" content="1.8.82" />', '1.8.83')).toThrow(
      /未注入版本串 1\.8\.83/
    )
  })
})
