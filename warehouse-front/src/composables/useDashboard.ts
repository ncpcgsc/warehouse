import { ref, computed, onMounted, onBeforeUnmount, nextTick } from 'vue'
import { loadAllWarningGoods, loadDashboardStats, loadRecentOperations } from '@/api/goods'
import { useECharts, CHART_COLORS } from '@/composables/useECharts'
import { ElMessage } from 'element-plus'
import type { Goods } from '@/types/goods'

/**
 * v1.8.84 / P2-5：仪表盘数据结构类型。
 *
 * <p>替换原先 11 处 `any`。这些字段与后端 DataGridView / 统计接口的 JSON 一一对应，
 * 字段名一旦被后端改名，vue-tsc 在编译期即可发现，而不是等到运行时白屏。
 */
interface DashboardStats {
  stockTotal: number
  goodsTotal: number
  warningCount: number
  outOfStockCount: number
  todayInport: number
  todayOutbound: number
  weekLabels: string[]
  weekInport: number[]
  weekOutbound: number[]
}

/** 预警行：复用 Goods 的库存字段，number/dangernum 在接口返回值中可能为字符串（故放宽） */
type WarningGoodsItem = Pick<Goods, 'id' | 'goodsname' | 'number' | 'dangernum'> & {
  [key: string]: unknown
}

/** 最近出入库记录：后端返回字段较多且随单据类型变化，保留 index signature 但不再是 any */
type RecentOperation = Record<string, unknown>

interface WarningPage {
  data: WarningGoodsItem[]
  count?: number
}

interface OperationPage {
  data: RecentOperation[]
}

/** 趋势图 tooltip 回调参数（本项目实际读取字段） */
interface TrendTooltipParam {
  name: string
  seriesName?: string
  marker?: string
  value: number
}

/**
 * 首页仪表盘 composable（v1.8.38 L1 渐进拆分）。
 *
 * 从 dashboard/index.vue 抽出全部脚本逻辑 —— 统计概览 / 预警列表 / 最近出入库记录的
 * 数据加载、格式化、排序，以及两张 ECharts 的配置与渲染、按分钟刷新的问候语定时器。
 * 页面模板与样式保留在原组件，脚本只做「解构 + 模板绑定」，消除 957 行单文件里
 * 脚本与样式纠缠的 God 组件坏味。
 */
export function useDashboard() {
  /** v1.8.19：预警表限量渲染行数。
      背景：全量预警 1506 行/595KB 首屏全量渲染，主线程渲染积压致「首页→商品管理」
      菜单切换 13s（拦截实验：限量 50 行后 130~501ms）。排序仍基于全量数据，
      保证缺货优先的语义；总数角标与「查看全部」入口保留可查性。
      v1.8.60 / PERF-01：排序与截取改到服务端（loadAllWarningGoods(limit)），
      本常量变为「请求条数」；角标与「查看全部」改用服务端返回的 warningTotal。 */
  const WARNING_DISPLAY_LIMIT = 50

  // ---- 统计概览（数据源：GET /goods/loadDashboardStats，支持后续替换为聚合看板接口）----
  const stockTotal = ref(0)
  const goodsTotal = ref(0)
  const warningCount = ref(0)
  const outOfStockCount = ref(0)
  const todayInport = ref(0)
  const todayOutbound = ref(0)
  const weekLabels = ref<string[]>([])
  const weekInport = ref<number[]>([])
  const weekOutbound = ref<number[]>([])

  // ---- 预警列表（数据源：GET /goods/loadAllWarningGoods）----
  const warningGoods = ref<WarningGoodsItem[]>([])
  /** v1.8.60 / PERF-01：预警总数（服务端 count），用于角标与「查看全部」判定 */
  const warningTotal = ref(0)

  // ---- 最近出入库记录（数据源：GET /goods/loadRecentOperations）----
  const recentOps = ref<RecentOperation[]>([])

  // ---- 图表实例 ----
  const statusChart = useECharts()
  const trendChart = useECharts()
  const statusChartRef = statusChart.chartRef
  const trendChartRef = trendChart.chartRef

  const fmtNum = (v: unknown) => {
    const n = Number(v)
    return Number.isFinite(n) ? n.toLocaleString('zh-CN') : '0'
  }
  const numVal = (v: unknown) => Number(v) || 0

  const fmtTime = (t: unknown) => {
    if (t == null || t === '') return '-'
    if (typeof t === 'number') {
      const d = new Date(t)
      return `${d.getMonth() + 1}-${d.getDate()} ${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
    }
    return String(t).replace('T', ' ').slice(5, 16)
  }

  /** 缺货（number<=0）排前，其余按库存/预警值比值升序。
      v1.8.60 / PERF-01：服务端已按同一口径排序（并追加 id 升序作确定性次级键），
      这里保留为幂等兜底 —— 旧后端/缓存命中旧响应时仍能保证展示顺序，语义不变。 */
  const sortedWarningGoods = computed(() => {
    return [...warningGoods.value].sort((a, b) => {
      const ao = numVal(a.number) <= 0 ? 0 : 1
      const bo = numVal(b.number) <= 0 ? 0 : 1
      if (ao !== bo) return ao - bo
      const ar = numVal(a.dangernum) > 0 ? numVal(a.number) / numVal(a.dangernum) : 0
      const br = numVal(b.dangernum) > 0 ? numVal(b.number) / numVal(b.dangernum) : 0
      return ar - br
    })
  })

  /** v1.8.19：仅渲染前 WARNING_DISPLAY_LIMIT 行（全量 1506 行渲染是首页性能瓶颈） */
  const displayedWarningGoods = computed(() => sortedWarningGoods.value.slice(0, WARNING_DISPLAY_LIMIT))

  function warningRowClass({ row }: { row: WarningGoodsItem }) {
    return numVal(row.number) <= 0 ? 'warning-row-out' : ''
  }

  const getGreeting = () => {
    const hour = new Date().getHours()
    if (hour < 6) return '夜深了，注意休息'
    if (hour < 12) return '早上好 ☀️'
    if (hour < 14) return '中午好 🌤️'
    if (hour < 18) return '下午好 🌅'
    return '晚上好 🌙'
  }
  const greeting = ref(getGreeting())
  let greetingTimer: ReturnType<typeof setInterval> | null = null

  /** 库存状态分布（环形图）：正常 = 商品总数 − 预警数；预警再拆低库存/缺货 */
  function renderStatusChart() {
    const normal = Math.max(numVal(goodsTotal.value) - numVal(warningCount.value), 0)
    const out = numVal(outOfStockCount.value)
    const low = Math.max(numVal(warningCount.value) - out, 0)
    statusChart.setOption({
      tooltip: { trigger: 'item', formatter: '{b}：{c} 项（{d}%）' },
      legend: { bottom: 0, icon: 'circle', itemWidth: 10, itemHeight: 10 },
      series: [
        {
          type: 'pie',
          radius: ['46%', '68%'],
          center: ['50%', '44%'],
          avoidLabelOverlap: true,
          itemStyle: { borderRadius: 6, borderColor: '#fff', borderWidth: 2 },
          label: { show: false },
          emphasis: { label: { show: true, fontSize: 14, fontWeight: 600 } },
          data: [
            { name: '库存正常', value: normal, itemStyle: { color: CHART_COLORS.ok } },
            { name: '低库存', value: low, itemStyle: { color: CHART_COLORS.warn } },
            { name: '缺货', value: out, itemStyle: { color: CHART_COLORS.danger } }
          ]
        }
      ]
    })
  }

  /** 近 7 日出入库趋势（分组柱状图） */
  function renderTrendChart() {
    trendChart.setOption({
      tooltip: {
        trigger: 'axis',
        axisPointer: { type: 'shadow' },
        formatter: (params: unknown) => {
          const items = (Array.isArray(params) ? params : [params]) as TrendTooltipParam[]
          let html = `<b>${items[0].name}</b><br/>`
          items.forEach((p: TrendTooltipParam) => {
            html += `${p.marker} ${p.seriesName}：<b>${Number(p.value).toLocaleString()}</b><br/>`
          })
          return html
        }
      },
      legend: { top: 0, data: ['入库', '出库'] },
      grid: { left: '3%', right: '4%', bottom: '3%', top: 40, containLabel: true },
      xAxis: { type: 'category', data: weekLabels.value },
      yAxis: { type: 'value', axisLabel: { formatter: (v: number) => (v >= 10000 ? v / 10000 + '万' : v + '') } },
      series: [
        {
          name: '入库',
          type: 'bar',
          barMaxWidth: 18,
          data: weekInport.value,
          itemStyle: { color: CHART_COLORS.in, borderRadius: [3, 3, 0, 0] }
        },
        {
          name: '出库',
          type: 'bar',
          barMaxWidth: 18,
          data: weekOutbound.value,
          itemStyle: { color: '#6366f1', borderRadius: [3, 3, 0, 0] }
        }
      ]
    })
  }

  onMounted(async () => {
    greetingTimer = setInterval(() => {
      greeting.value = getGreeting()
    }, 60000)

    await nextTick()
    statusChart.initChart()
    trendChart.initChart()

    // v1.8.60 / PERF-02：三项请求由串行改为并行。
    // 原实现三个 await 依次阻塞，首屏延迟 ≈ 三者耗时之和；并行后 ≈ 最慢的一项。
    // 三者之间没有数据依赖（统计概览 / 预警列表 / 最近操作各自独立），并行不改变任何展示语义。
    const [statsRes, goodsRes, opsRes] = await Promise.allSettled([
      loadDashboardStats(),
      loadAllWarningGoods(WARNING_DISPLAY_LIMIT),
      loadRecentOperations()
    ])

    if (statsRes.status === 'fulfilled' && statsRes.value) {
      const res = statsRes.value as unknown as DashboardStats
      stockTotal.value = numVal(res.stockTotal)
      goodsTotal.value = numVal(res.goodsTotal)
      warningCount.value = numVal(res.warningCount)
      outOfStockCount.value = numVal(res.outOfStockCount)
      todayInport.value = numVal(res.todayInport)
      todayOutbound.value = numVal(res.todayOutbound)
      weekLabels.value = Array.isArray(res.weekLabels) ? res.weekLabels : []
      weekInport.value = (res.weekInport || []).map(numVal)
      weekOutbound.value = (res.weekOutbound || []).map(numVal)
      renderStatusChart()
      renderTrendChart()
    } else {
      ElMessage.warning('统计概览加载失败')
    }

    if (goodsRes.status === 'fulfilled' && goodsRes.value) {
      const res = goodsRes.value as unknown as WarningPage
      if (res.data) {
        warningGoods.value = res.data
      }
      // v1.8.60 / PERF-01：角标与「查看全部」用服务端总数；旧响应无 count 时回落列表长度
      warningTotal.value = res.count != null ? numVal(res.count) : warningGoods.value.length
    } else {
      ElMessage.warning('库存预警加载失败')
    }

    if (opsRes.status === 'fulfilled' && opsRes.value) {
      const res = opsRes.value as unknown as OperationPage
      if (res.data) {
        recentOps.value = res.data
      }
    } else {
      ElMessage.warning('最近出入库记录加载失败')
    }
  })

  onBeforeUnmount(() => {
    if (greetingTimer) clearInterval(greetingTimer)
  })

  return {
    WARNING_DISPLAY_LIMIT,
    stockTotal,
    goodsTotal,
    warningCount,
    outOfStockCount,
    todayInport,
    todayOutbound,
    weekLabels,
    weekInport,
    weekOutbound,
    warningGoods,
    warningTotal,
    recentOps,
    statusChartRef,
    trendChartRef,
    fmtNum,
    numVal,
    fmtTime,
    displayedWarningGoods,
    warningRowClass,
    greeting
  }
}
