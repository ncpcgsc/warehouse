# 依赖版本基线（v1.8.83-fix / R1-2）

> 唯一真源：`warehouse-back/pom.xml` 与 `warehouse-front/package-lock.json`。
> 本文件由 `tools/dependency_audit.py` 生成；不含时间戳，可重复生成逐字一致。

## 一、后端依赖（pom.xml）

| artifactId | 版本 | 来源 |
| --- | --- | --- |
| `caffeine` | (BOM) | Spring Boot BOM |
| `commons-lang3` | (BOM) | Spring Boot BOM |
| `druid-spring-boot-3-starter` | 1.2.27 | property druid.version |
| `hutool-all` | 5.8.42 | property hutool.version |
| `lombok` | (BOM) | Spring Boot BOM |
| `mybatis-plus-spring-boot3-starter` | 3.5.5 | property mybatisplus.version |
| `mysql-connector-j` | 9.5.0 | BOM property override mysql.version |
| `pinyin4j` | 2.5.1 | property pinyin4j.version |
| `poi-ooxml` | 5.4.1 | explicit |
| `sa-token-spring-boot3-starter` | 1.38.0 | property sa-token.version |
| `spring-boot-configuration-processor` | (BOM) | Spring Boot BOM |
| `spring-boot-devtools` | (BOM) | Spring Boot BOM |
| `spring-boot-starter-actuator` | (BOM) | Spring Boot BOM |
| `spring-boot-starter-aop` | (BOM) | Spring Boot BOM |
| `spring-boot-starter-jdbc` | (BOM) | Spring Boot BOM |
| `spring-boot-starter-test` | (BOM) | Spring Boot BOM |
| `spring-boot-starter-web` | (BOM) | Spring Boot BOM |

## 二、前端依赖（package-lock.json）

| 包 | 声明范围 | 锁定版本 |
| --- | --- | --- |
| `@element-plus/icons-vue` | ^2.3.1 | 2.3.2 |
| `axios` | ^1.7.9 | 1.16.1 |
| `echarts` | ^5.5.1 | 5.6.0 |
| `element-plus` | ^2.9.1 | 2.14.0 |
| `nprogress` | ^0.2.0 | 0.2.0 |
| `pinia` | ^2.3.0 | 2.3.1 |
| `vue` | ^3.5.13 | 3.5.34 |
| `vue-router` | ^4.5.0 | 4.6.4 |

## 三、版本红线核对

| artifactId | 期望 | 实际 | 依据 | 结果 |
| --- | --- | --- | --- | --- |
| `poi-ooxml` | 5.4.1 | 5.4.1 | CVE-2025-31672（OOXML 重复 zip 条目掉包） | ✅ |
| `hutool-all` | 5.8.42 | 5.8.42 | v1.8.82 / P2-5 依赖升版 | ✅ |
| `druid-spring-boot-3-starter` | 1.2.27 | 1.2.27 | v1.8.82 / P2-5 依赖升版 | ✅ |
| `mysql-connector-j` | 9.5.0 | 9.5.0 | v1.8.82 / P2-5 显式钉版（防 BOM 漂移） | ✅ |

## 四、漏洞扫描工具状态

- OWASP dependency-check：未配置、未执行（需外部工具与 CVE 数据库下载）。
- `npm audit --json`：未默认执行（需网络）；可在联网环境单独运行并追加结果。
- Dependabot / CI 扫描：未配置。

> ⚠ 本报告**不代表**「无已知漏洞」，只是可复核的版本基线；
> 在线 CVE 匹配能力是后续改进项，结论不得当作扫描通过。
