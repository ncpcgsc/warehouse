// v1.8.83-fix / R2-1：前端静态检查基线（flat config，ESLint 9 + typescript-eslint 8）
//
// 设计取舍：
// - 只收口 src/**/*.ts（含 api/*.ts、utils/*.ts、composables/*.ts、*.spec.ts）；
//   .vue 需要 vue-eslint-parser + script setup 规则集，留作下一步，避免一次引入大面积噪声。
// - 首轮全部规则为 warn：目标是「让类型债务可见并有数字」，不是让发布闭环突然变红。
//   no-explicit-any 是重点观测项（评估报告统计到约 185 处 any 使用）。
// - 不做 --max-warnings 0 的硬阻断；由 tools/verify_ci.py 保证 lint 步骤不被删。
import js from '@eslint/js'
import tseslint from 'typescript-eslint'

export default tseslint.config(
  {
    ignores: ['dist/**', 'node_modules/**', '**/*.d.ts']
  },
  js.configs.recommended,
  ...tseslint.configs.recommended,
  {
    files: ['src/**/*.ts'],
    languageOptions: {
      ecmaVersion: 2022,
      sourceType: 'module'
    },
    rules: {
      '@typescript-eslint/no-explicit-any': 'warn',
      '@typescript-eslint/no-unused-vars': 'warn',
      '@typescript-eslint/no-empty-object-type': 'warn',
      'no-undef': 'off', // TS 文件由 vue-tsc/tsc 负责作用域检查
      'no-unused-vars': 'off'
    }
  }
)
