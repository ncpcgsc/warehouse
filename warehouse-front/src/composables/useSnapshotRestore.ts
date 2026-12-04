import { ref, computed, watch, type Ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listSnapshots, createRestorePlan, executeRestore, deleteSnapshots } from '@/api/backup'
import { CHART_COLORS } from '@/composables/useECharts'

/** 快照行基础字段（后端 BackupRestoreService 输出） */
interface BackupRow {
  name: string
  size: number
  sizeMB: number
  lastModified: string
}

/** v1.8.26：快照行（含后端内容预检结果与风险判定） */
interface SnapshotRow extends BackupRow {
  /** 关键表行数：bus_goods / bus_inport / bus_sales / bus_stock；null = 未预检（文件过大） */
  rows: Record<string, number> | null
  /** 来源分类：purge / import / restore / test / other */
  kind: string
  kindNote: string
  precheckNote: string
  /** high = 数据将大幅缩水（恢复它必须显式确认风险） */
  risk: string
  riskNote: string
  /** v1.8.28：能否被整理删除（服务端判定，前端只读不改） */
  deletable?: boolean
  /** 不可删的具体原因（如「这是唯一一份完整备份」），用于悬停提示 */
  deletableNote?: string
}

/**
 * v1.8.27：快照日期索引行（一级列表）。
 * 由 snapshotRows 按 lastModified 的日期部分聚合而来；点该行进入二级页看该日期下的全部文件。
 */
interface SnapshotDateRow {
  /** yyyy-MM-dd（分组键，同时作为二级页路由 query.date） */
  date: string
  /** 该日期下的快照文件数 */
  count: number
  /** 该日期下全部快照的合计大小（MB，保留 2 位） */
  sizeMB: number
  /** 该日期下最晚的一份备份时间（yyyy-MM-dd HH:mm:ss） */
  latest: string
  /** 该日期出现过的来源分类（已按 清空前 > 导入前 > 恢复前 > 其它 > 测试态 排序） */
  kinds: string[]
  /** 该日期下被判 high 的文件数 */
  highRisk: number
  /** v1.8.28：该日期下「可整理删除」的份数（测试态或数据缩水，且服务端判定可删） */
  tidyable: number
}

/** 预检列定义：与后端 ExcelDataSchema.PRECHECK_TABLES 一一对应（仅用于表格展示） */
const precheckCols = [
  { key: 'bus_goods', label: '产品' },
  { key: 'bus_inport', label: '入库' },
  { key: 'bus_sales', label: '出库' },
  { key: 'bus_stock', label: '结存' }
]

/**
 * 「从快照恢复 + 整理快照」composable（v1.8.38 L1 渐进拆分）。
 *
 * 从 system/data-recovery/index.vue 抽出全部快照相关状态与方法：日期索引 / 二级页、
 * 内容预检展示、三道闸门恢复流程、快照整理删除。页面的清空数据 / 连接配置 / Excel
 * 备份导入仍留在原组件，仅把三个跨区块共享的依赖注入进来：
 * {@code ensurePasswordVerified}（高危操作前置门）、{@code planExpireSeconds}（确认码
 * 有效期，与清空共用同一 ref）、{@code loadDbConfig}（恢复完成后刷新连接配置）。
 */
export function useSnapshotRestore(deps: {
  ensurePasswordVerified: () => Promise<boolean>
  planExpireSeconds: Ref<number>
  loadDbConfig: () => Promise<void>
}) {
  const { ensurePasswordVerified, planExpireSeconds, loadDbConfig } = deps

  const snapshotRows = ref<SnapshotRow[]>([])
  const snapshotLoading = ref(false)
  /** 恢复执行中（禁用恢复按钮，避免并发触发两次覆盖） */
  const restoring = ref(false)
  /** 当前库关键表行数（表名 → 行数），与快照行数并排展示 */
  const snapshotCurrent = ref<Record<string, number>>({})
  /** 列表级提示（例如某份文件过大未做预检） */
  const snapshotNote = ref('')

  // ---------- v1.8.27 快照日期索引 ↔ 二级页（某日期的全部快照文件）----------
  /**
   * 二级页状态直接取自路由 query.date（而非组件内 ref）：
   * ① 浏览器前进/后退、刷新页面都能回到同一层级；
   * ② 路径仍是 /system/data-recovery，因此沿用路由守卫里已登记的 backup:view 权限，
   *    **不需要新增路由与权限条目**（新增子路由会因 ROUTE_PERMISSION 是按 to.path 精确匹配而变成 fail-open）。
   */
  const route = useRoute()
  const router = useRouter()

  /** 当前二级页的日期（yyyy-MM-dd）；空串 = 停留在一级日期索引 */
  const activeDate = computed(() => {
    const q = route.query.date
    return typeof q === 'string' ? q : ''
  })

  /** 来源展示优先级：完整备份类排在「测试态」之前，与"优先选清空前"的注意事项一致 */
  const KIND_ORDER = ['purge', 'import', 'restore', 'other', 'test']

  /** 一级列表：把 snapshotRows 按日期聚合（日期倒序，最新在前） */
  const snapshotDates = computed<SnapshotDateRow[]>(() => {
    const map = new Map<string, SnapshotDateRow>()
    for (const r of snapshotRows.value) {
      const date = (r.lastModified || '').slice(0, 10)
      if (!date) continue
      let g = map.get(date)
      if (!g) {
        g = { date, count: 0, sizeMB: 0, latest: '', kinds: [], highRisk: 0, tidyable: 0 }
        map.set(date, g)
      }
      g.count += 1
      g.sizeMB += r.sizeMB || 0
      if (r.lastModified > g.latest) g.latest = r.lastModified
      if (r.kind && !g.kinds.includes(r.kind)) g.kinds.push(r.kind)
      if (r.risk === 'high') g.highRisk += 1
      // 可整理 = 「测试态 / 数据缩水」且服务端判定可删（deletable 由后端给，前端不自行推算）
      if (r.deletable !== false && (r.kind === 'test' || r.risk === 'high')) g.tidyable += 1
    }
    return Array.from(map.values())
      .map((g) => ({
        ...g,
        sizeMB: Math.round(g.sizeMB * 100) / 100,
        kinds: g.kinds.sort((a, b) => {
          const ia = KIND_ORDER.indexOf(a)
          const ib = KIND_ORDER.indexOf(b)
          return (ia < 0 ? KIND_ORDER.length : ia) - (ib < 0 ? KIND_ORDER.length : ib)
        })
      }))
      .sort((a, b) => (a.date < b.date ? 1 : a.date > b.date ? -1 : 0))
  })

  /** 二级列表：当前日期的全部快照文件（保持后端已按备份时间倒序的顺序） */
  const activeFiles = computed(() =>
    snapshotRows.value.filter((r) => (r.lastModified || '').slice(0, 10) === activeDate.value)
  )

  const activeSizeMB = computed(() =>
    Math.round(activeFiles.value.reduce((s, r) => s + (r.sizeMB || 0), 0) * 100) / 100
  )
  const activeHighRisk = computed(() => activeFiles.value.filter((r) => r.risk === 'high').length)

  /** 进入二级页：把日期写进 query，保持同一路由（权限口径不变） */
  const openDate = (date: string) => {
    router.push({ path: '/system/data-recovery', query: { date } })
  }

  /** 返回一级日期索引：清空 query.date */
  const closeDate = () => {
    router.push({ path: '/system/data-recovery' })
  }

  // ---------- v1.8.28 快照整理（删除不必要的快照文件）----------
  /** 二级页表格实例：智能勾选需要按行对象反查并调用 toggleRowSelection */
  const snapshotTableRef = ref()
  /** 当前勾选的行（表格 selection-change 事件回填） */
  const selectedRows = ref<SnapshotRow[]>([])
  /** 整理执行中（禁用按钮，避免并发触发两次删除） */
  const tidying = ref(false)

  const selectedMB = computed(
    () => Math.round(selectedRows.value.reduce((s, r) => s + (r.sizeMB || 0), 0) * 100) / 100
  )

  /** 选中项里属于「完整备份」（清空前 / 导入前 / 恢复前）的份数 —— 确认弹窗要单独警示 */
  const selectedFullCount = computed(
    () => selectedRows.value.filter((r) => ['purge', 'import', 'restore'].includes(r.kind)).length
  )

  // 切换日期时清空勾选：选中项必须始终属于当前二级页，否则「已选 N 份」会跨日期串味
  watch(activeDate, () => {
    selectedRows.value = []
  })

  const handleSelectionChange = (rows: SnapshotRow[]) => {
    selectedRows.value = rows
  }

  /** 服务端判定为不可删的行（唯一快照 / 唯一完整备份）禁止勾选，避免「勾了再被拒」 */
  const isRowSelectable = (row: SnapshotRow) => row.deletable !== false

  const clearSelection = () => {
    snapshotTableRef.value?.clearSelection()
  }

  /**
   * 智能勾选「测试态 / 数据缩水」的快照。
   *
   * 条件与后端 classify()/applyRisk() 同源（kind === 'test' 或 risk === 'high'），
   * 但**不自己判「能不能删」** —— 可删性一律读服务端返回的 deletable，
   * 避免前后端各推一套口径（同一口径只允许一处实现）。
   */
  const selectTidyCandidates = () => {
    const table = snapshotTableRef.value
    if (!table) return
    let picked = 0
    let skipped = 0
    for (const r of activeFiles.value) {
      if (r.kind !== 'test' && r.risk !== 'high') continue
      if (r.deletable === false) {
        skipped += 1
        continue
      }
      table.toggleRowSelection(r, true)
      picked += 1
    }
    if (picked === 0) {
      ElMessage.info(
        skipped > 0
          ? `本日期没有可清理的快照（${skipped} 份符合条件但受服务端守卫保护，必须保留）`
          : '本日期没有「测试态 / 数据缩水」的快照需要清理'
      )
      return
    }
    ElMessage.success(
      `已勾选 ${picked} 份可清理快照${skipped > 0 ? `（另有 ${skipped} 份符合条件但必须保留）` : ''}`
    )
  }

  /** 整理删除：列出待删清单 → 确认 → 调用接口 → 刷新并按需退回日期索引 */
  const handleTidy = async () => {
    const rows = selectedRows.value
    if (rows.length === 0) return
    const names = rows.map((r) => r.name)
    const testCount = rows.filter((r) => r.kind === 'test').length
    const riskCount = rows.filter((r) => r.risk === 'high').length
    const fullCount = selectedFullCount.value
    const listed = rows
      .slice(0, 30)
      .map((r) => `· ${r.name}（${r.sizeMB} MB / ${kindLabel(r.kind)}${r.risk === 'high' ? ' / 数据缩水' : ''}）`)
      .join('\n')
    const more = rows.length > 30 ? `\n… 另有 ${rows.length - 30} 份未逐条列出` : ''
    try {
      await ElMessageBox.confirm(
        `将永久删除以下 ${rows.length} 份快照文件（不进回收站，删除后无法找回）：\n\n${listed}${more}\n\n` +
          `合计释放 ${selectedMB.value.toFixed(2)} MB —— 测试态 ${testCount} 份、数据缩水 ${riskCount} 份、完整备份 ${fullCount} 份。\n\n` +
          (fullCount > 0 ? `⚠ 选中项含 ${fullCount} 份「完整备份」，删除后这些回退点即消失。\n\n` : '') +
          `服务端仍会校验：备份目录必须至少留下一份快照、且至少留下一份完整备份。`,
        '永久删除快照文件',
        {
          confirmButtonText: `确认删除 ${rows.length} 份`,
          cancelButtonText: '取消',
          type: 'error',
          showClose: false,
          customClass: 'purge-confirm-box'
        }
      )
    } catch {
      return // 用户取消
    }

    tidying.value = true
    try {
      const res: any = await deleteSnapshots(names)
      if (res?.code !== 200) {
        // 一份都没删掉（例如文件正被 Excel / 恢复流程占用）：先刷新回真实状态再让拦截器提示
        await loadSnapshots()
        return
      }
      const d = res.data || {}
      const msg = d.message || '整理完成'
      // 部分失败时用 warning：msg 里已写明哪几份失败、为什么，成功与失败不允许混为一谈
      if (Array.isArray(d.failed) && d.failed.length > 0) {
        ElMessage.warning({ message: msg, duration: 10000, showClose: true })
      } else {
        ElMessage.success({ message: msg, duration: 8000, showClose: true })
      }
      await loadSnapshots()
      // 该日期文件被清空后自动退回日期索引，避免停在空页面（与恢复成功后的处理一致）
      if (activeDate.value && activeFiles.value.length === 0) closeDate()
    } catch {
      // 拦截器已提示错误
    } finally {
      tidying.value = false
    }
  }

  /** 当前库行数文案（表格副行） */
  const currentText = (table: string): string => {
    const n = snapshotCurrent.value[table]
    return n === undefined ? '当前 ?' : `当前 ${n}`
  }

  /**
   * 快照行数文案。row.rows === null 表示后端未做预检（文件过大），显示「未预检」而非 0
   * —— 显示 0 会让操作者误以为"这份快照是空的"。
   */
  const precheckText = (row: SnapshotRow, table: string): string => {
    if (!row.rows) return '—'
    const n = row.rows[table]
    return n === undefined ? '—' : String(n)
  }

  /** 单格是否"缩水"：与后端 applyRisk 同一口径（不足当前 1/10 且至少少 10 行） */
  const isShrink = (row: SnapshotRow, table: string): boolean => {
    if (!row.rows) return false
    const snap = row.rows[table]
    const cur = snapshotCurrent.value[table]
    if (snap === undefined || cur === undefined || cur <= 0 || snap >= cur) return false
    return cur - snap >= 10 && snap * 10 < cur
  }

  const precheckStyle = (row: SnapshotRow, table: string) => {
    if (!row.rows) return { color: '#909399' }
    return isShrink(row, table)
      ? { color: CHART_COLORS.danger, fontWeight: 700 }
      : { color: 'var(--text-primary)' }
  }

  /** 整行标红：被判为高风险时整行淡红底，扫一眼就能定位 */
  const snapshotRowClass = ({ row }: { row: SnapshotRow }) => (row.risk === 'high' ? 'snapshot-risk-row' : '')

  /** 来源短标签（完整说明在 kindNote 里，用 tooltip 展示） */
  const kindLabel = (kind: string): string => {
    switch (kind) {
      case 'purge':
        return '清空前'
      case 'import':
        return '导入前'
      case 'restore':
        return '恢复前'
      case 'test':
        return '测试态'
      default:
        return '其它'
    }
  }

  const kindTagType = (kind: string) => {
    switch (kind) {
      case 'purge':
      case 'import':
      case 'restore':
        return 'success'
      case 'test':
        return 'danger'
      default:
        return 'info'
    }
  }

  /** 读取快照列表 + 内容预检（页面打开与手动刷新时调用） */
  const loadSnapshots = async () => {
    snapshotLoading.value = true
    try {
      const res: any = await listSnapshots()
      if (res?.code === 200 && res.data) {
        snapshotRows.value = Array.isArray(res.data.rows) ? res.data.rows : []
        snapshotCurrent.value = res.data.current || {}
        const risky = snapshotRows.value.filter((r) => r.risk === 'high').length
        snapshotNote.value = risky > 0
          ? `注意：${risky} 份快照被判定为「数据缩水」（恢复它会大幅减少数据），已在表中标红。`
          : ''
      }
    } catch {
      // 拦截器已提示错误
    } finally {
      snapshotLoading.value = false
    }
  }

  /**
   * v1.8.26：从快照恢复 —— 与「清空数据」同级的三道闸门。
   *
   * <p>与旧实现的区别（旧：密码验证 + 两次普通确认 → 直接调 /sys/backup/restore）：
   * ① 不再用页面级的 passwordVerified 缓存，改为每次都把密码交给服务端校验并换取一次性确认码；
   * ② 必须回填服务端生成的 6 位码（拿不到码就执行不了）；
   * ③ 目标快照被判为「数据缩水」时多一道显式风险确认，并把 ackRisk=true 传给后端。
   */
  const startRestore = async (file: string) => {
    if (!(await ensurePasswordVerified())) return

    // ---------- 第 1 道闸门：登录密码 ----------
    let password = ''
    try {
      const { value } = await ElMessageBox.prompt(
        `即将用快照「${file}」覆盖当前库全部数据，请输入当前账号的登录密码以生成一次性确认码`,
        '身份验证（第 1 道闸门）',
        {
          confirmButtonText: '生成确认码',
          cancelButtonText: '取消',
          inputType: 'password',
          inputPlaceholder: '请输入登录密码',
          showClose: false
        }
      )
      password = value
    } catch {
      return // 用户取消
    }
    if (!password) {
      ElMessage.warning('请输入登录密码')
      return
    }

    let plan: any = null
    try {
      const res: any = await createRestorePlan(password, file)
      if (res?.code === 200) plan = res.data
    } catch {
      return
    }
    if (!plan) return

    planExpireSeconds.value = Number(plan.expireSeconds) || 600
    const target = plan.target || {}
    const current = plan.current || {}
    const highRisk = target.risk === 'high'

    // ---------- 第 2 道闸门：回填 6 位一次性确认码 ----------
    const detail = precheckCols
      .map((c) => {
        const snap = target.rows ? (target.rows[c.key] ?? '-') : '未预检'
        const cur = current[c.key] ?? '-'
        return `· ${c.label}：快照 ${snap} → 当前 ${cur}`
      })
      .join('\n')
    try {
      const { value } = await ElMessageBox.prompt(
        `请准确输入下面展示的 6 位确认码（有效期 ${planExpireSeconds.value / 60} 分钟，仅可使用一次）\n\n` +
          `【确认码】${plan.confirmCode}\n\n` +
          `【目标快照】${file}\n${target.kindNote || ''}\n\n` +
          `【覆盖明细】\n${detail}\n\n` +
          (highRisk ? `【⚠ 风险】${target.riskNote}\n\n` : '') +
          `系统将先生成「恢复前快照」，失败即中止；恢复操作不可撤销。`,
        '危险操作确认（第 2 道闸门）',
        {
          confirmButtonText: '我已了解，执行恢复',
          cancelButtonText: '取消',
          inputType: 'text',
          inputPlaceholder: '请输入 6 位确认码',
          inputPattern: /^\d{6}$/,
          inputErrorMessage: '请输入 6 位数字确认码',
          showClose: false,
          customClass: 'purge-confirm-box'
        }
      )
      if (String(value).trim() !== String(plan.confirmCode)) {
        ElMessage.error('确认码不匹配，已取消')
        return
      }
    } catch {
      return // 用户取消
    }

    // ---------- 风险二次拦截：只在服务端判定为「数据缩水」时出现 ----------
    let ackRisk = false
    if (highRisk) {
      try {
        await ElMessageBox.confirm(
          `${target.riskNote}\n\n` +
            `这通常意味着该文件是测试脚本留下的测试态快照，或它本身就不是完整备份。\n` +
            `若你要恢复的是「清空前的完整数据」，请取消并改选来源为「清空前」的完整快照。`,
          '⛔ 二次拦截：该快照不能用于找回完整数据',
          {
            confirmButtonText: '我已确认风险，继续恢复',
            cancelButtonText: '取消并返回',
            type: 'error',
            showClose: false,
            customClass: 'purge-confirm-box'
          }
        )
        ackRisk = true
      } catch {
        return
      }
    }

    restoring.value = true
    try {
      const res: any = await executeRestore(String(plan.confirmCode), file, ackRisk)
      if (res?.code !== 200) return
      const d = res.data || {}
      const after = d.after || {}
      const summary = precheckCols.map((c) => `${c.label} ${after[c.key] ?? '-'}`).join('，')
      let msg = `恢复成功（当前库：${summary}）`
      if (d.preSnapshot) msg += `；已留恢复前快照 ${d.preSnapshot}`
      ElMessage.success({ message: msg, duration: 8000, showClose: true })
      // v1.8.27：快照清单只剩「从快照恢复」一处，刷新它即可（原 loadBackups 已随上方列表删除）
      await Promise.all([loadSnapshots(), loadDbConfig()])
      // 恢复后当前日期若已无文件（例如该日期只剩被清理的测试文件），自动退回日期索引，避免停在空页面
      if (activeDate.value && activeFiles.value.length === 0) closeDate()
    } catch {
      // 拦截器已提示错误
    } finally {
      restoring.value = false
    }
  }

  /** 列表与恢复卡片上的「恢复」按钮统一入口（统一走三道闸门） */
  const handleRestore = async (row: SnapshotRow) => {
    if (row.risk === 'high') {
      // 提示但不阻断：真正的拦截在确认码之后的「二次拦截」弹窗（后端也会强制要求 ackRisk）
      ElMessage.warning('该快照被判定为「数据缩水」，请务必先核对内容预检行数')
    }
    await startRestore(row.name)
  }

  return {
    precheckCols,
    snapshotRows,
    snapshotLoading,
    restoring,
    snapshotCurrent,
    snapshotNote,
    activeDate,
    snapshotDates,
    activeFiles,
    activeSizeMB,
    activeHighRisk,
    openDate,
    closeDate,
    snapshotTableRef,
    selectedRows,
    tidying,
    selectedMB,
    selectedFullCount,
    handleSelectionChange,
    isRowSelectable,
    clearSelection,
    selectTidyCandidates,
    handleTidy,
    currentText,
    precheckText,
    isShrink,
    precheckStyle,
    snapshotRowClass,
    kindLabel,
    kindTagType,
    loadSnapshots,
    handleRestore
  }
}
