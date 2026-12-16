import { ref, onMounted, onBeforeUnmount, nextTick, type Ref } from 'vue'
import * as echarts from 'echarts/core'
import { BarChart, LineChart, PieChart } from 'echarts/charts'
import {
  GridComponent,
  TooltipComponent,
  LegendComponent,
  TitleComponent,
  DatasetComponent,
  TransformComponent
} from 'echarts/components'
import { LabelLayout, UniversalTransition } from 'echarts/features'
import { CanvasRenderer } from 'echarts/renderers'
import type { EChartsOption, EChartsType } from 'echarts'

/**
 * 阶段 5 / C3：ECharts 按需引入（取代 `import * as echarts from 'echarts'` 全量包）。
 * 全站实际使用面（2026-12-16 盘点）：series 仅 bar(10) / line(3) / pie(1)；
 * 组件仅 grid / tooltip / legend / title（含 axisPointer 由 TooltipComponent 提供）。
 * 新增图表类型时必须在此登记，否则运行时静默不渲染（ECharts 5 按需模式行为）。
 */
echarts.use([
  BarChart,
  LineChart,
  PieChart,
  GridComponent,
  TooltipComponent,
  LegendComponent,
  TitleComponent,
  DatasetComponent,
  TransformComponent,
  LabelLayout,
  UniversalTransition,
  CanvasRenderer
])

export interface ChartDataset {
  labels: string[]
  values: number[]
}

export interface TimeRange {
  startDate: string
  endDate: string
}

/**
 * 图表语义色（v1.8.61）
 * 背景：审计发现全站图表存在三套互不相干的色系 —— ECharts 默认色板（多数页面）、
 * Element Plus 默认色（#409EFF/#67C23A/#E6A23C，5 个页面硬编码）、本项目主题色，
 * 且「入库/出库」在不同页面被画成不同颜色（首页绿/靛、利润分析橙/绿）。
 * 此处确立唯一真源：同一语义在任何图表中颜色一致。
 */
export const CHART_COLORS = {
  /** 库存 / 净额 / 主序列 */
  stock: '#2563eb',
  /** 入库 / 收入 */
  in: '#0ea5e9',
  /** 出库 / 支出 */
  out: '#f59e0b',
  /** 正常 */
  ok: '#10b981',
  /** 低库存 / 预警 */
  warn: '#f59e0b',
  /** 缺货 / 危险 */
  danger: '#ef4444',
  /** 第四序列（对比项） */
  aux: '#6366f1',
  /** 网格线 */
  grid: '#e2e8f0',
  /** 坐标轴文字 */
  axis: '#94a3b8',
  /** 标签 / 图例文字 */
  label: '#334155'
} as const

/** 未显式指定 series 颜色时使用的色板顺序 */
export const CHART_PALETTE: string[] = [
  CHART_COLORS.stock,
  CHART_COLORS.in,
  CHART_COLORS.out,
  CHART_COLORS.ok,
  CHART_COLORS.aux,
  CHART_COLORS.danger
]

const CHART_FONT_FAMILY =
  "'DM Sans','PingFang SC','Hiragino Sans GB','Microsoft YaHei',system-ui,sans-serif"

const TEXT_BASE = { fontFamily: CHART_FONT_FAMILY, color: CHART_COLORS.label }

const TOOLTIP_BASE = {
  backgroundColor: 'rgba(255, 255, 255, 0.98)',
  borderColor: CHART_COLORS.grid,
  borderWidth: 1,
  textStyle: { color: CHART_COLORS.label, fontSize: 13 },
  extraCssText:
    'border-radius: 8px; box-shadow: 0 10px 25px -5px rgba(15, 23, 42, 0.12), 0 4px 10px -6px rgba(15, 23, 42, 0.08);'
}

const AXIS_BASE = {
  axisLine: { lineStyle: { color: CHART_COLORS.grid } },
  axisTick: { show: false },
  axisLabel: { color: CHART_COLORS.axis }
}

/** 数值轴才补网格线；类目轴补了会出现多余的竖向网格 */
function styleAxis(axis: any): any {
  if (Array.isArray(axis)) return axis.map(styleAxis)
  if (!axis || typeof axis !== 'object') return axis
  return {
    ...AXIS_BASE,
    ...axis,
    axisLine: { ...AXIS_BASE.axisLine, ...(axis.axisLine || {}) },
    axisTick: { ...AXIS_BASE.axisTick, ...(axis.axisTick || {}) },
    axisLabel: { ...AXIS_BASE.axisLabel, ...(axis.axisLabel || {}) },
    ...(axis.type === 'value'
      ? { splitLine: { lineStyle: { color: CHART_COLORS.grid, type: 'dashed' }, ...(axis.splitLine || {}) } }
      : {})
  }
}

/**
 * 叠加品牌主题默认值；调用方显式给出的同名字段一律优先，不覆盖业务语义。
 */
export function applyBrandTheme(option: EChartsOption): EChartsOption {
  const o: any = option || {}
  return {
    ...o,
    color: o.color ?? CHART_PALETTE,
    textStyle: { ...TEXT_BASE, ...(o.textStyle || {}) },
    tooltip: o.tooltip
      ? {
          ...TOOLTIP_BASE,
          ...o.tooltip,
          textStyle: { ...TOOLTIP_BASE.textStyle, ...((o.tooltip as any).textStyle || {}) }
        }
      : TOOLTIP_BASE,
    xAxis: o.xAxis ? styleAxis(o.xAxis) : o.xAxis,
    yAxis: o.yAxis ? styleAxis(o.yAxis) : o.yAxis
  } as EChartsOption
}

/** 十六进制色 + 透明度 → rgba()，供面积图渐变使用 */
export function hexToRgba(hex: string, alpha: number): string {
  const clean = hex.replace('#', '')
  const full = clean.length === 3 ? clean.split('').map(c => c + c).join('') : clean
  const num = parseInt(full, 16)
  const r = (num >> 16) & 255
  const g = (num >> 8) & 255
  const b = num & 255
  return `rgba(${r}, ${g}, ${b}, ${alpha})`
}

export interface UseEChartsReturn {
  chartRef: Ref<HTMLElement | undefined>
  chartInstance: Ref<EChartsType | null>
  initChart: () => void
  setOption: (option: EChartsOption) => void
  showLoading: () => void
  hideLoading: () => void
  dispose: () => void
  handleResize: () => void
}

/**
 * ECharts 通用 composable
 * 提取图表初始化、resize 监听、生命周期管理
 */
export function useECharts(): UseEChartsReturn {
  const chartRef = ref<HTMLElement>()
  const chartInstance = ref<any>(null)

  const initChart = () => {
    if (chartRef.value && !chartInstance.value) {
      chartInstance.value = echarts.init(chartRef.value)
    }
  }

  const setOption = (option: EChartsOption) => {
    // v1.8.61：统一注入品牌色板与坐标轴/提示框样式，页面无需各自硬编码
    chartInstance.value?.setOption(applyBrandTheme(option), true)
  }

  const showLoading = () => {
    chartInstance.value?.showLoading()
  }

  const hideLoading = () => {
    chartInstance.value?.hideLoading()
  }

  const dispose = () => {
    if (chartInstance.value) {
      chartInstance.value.dispose()
      chartInstance.value = null
    }
  }

  const handleResize = () => {
    chartInstance.value?.resize()
  }

  // 防抖：resize 事件高频触发，避免每次都调用 echarts.resize() 造成卡顿
  let resizeTimer: ReturnType<typeof setTimeout> | null = null
  const debouncedResize = () => {
    if (resizeTimer) clearTimeout(resizeTimer)
    resizeTimer = setTimeout(handleResize, 200)
  }

  onMounted(async () => {
    await nextTick()
    initChart()
    window.addEventListener('resize', debouncedResize)
  })

  onBeforeUnmount(() => {
    window.removeEventListener('resize', debouncedResize)
    if (resizeTimer) clearTimeout(resizeTimer)
    dispose()
  })

  return {
    chartRef,
    chartInstance,
    initChart,
    setOption,
    showLoading,
    hideLoading,
    dispose,
    handleResize
  }
}

/**
 * 构建通用柱状图配置
 */
export function buildBarOption(
  title: string,
  labels: string[],
  values: number[],
  color: string = CHART_COLORS.stock,
  options?: {
    tooltipFormatter?: (params: any) => string
    yAxisFormatter?: (v: number) => string
    barMaxWidth?: number
    rotate?: number
  }
): EChartsOption {
  const {
    tooltipFormatter,
    yAxisFormatter,
    barMaxWidth = 40,
    rotate
  } = options || {}

  return {
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'shadow' },
      formatter: tooltipFormatter || ((params: any) => {
        const p = params[0]
        return `${p.name}<br/>金额：<b>¥${p.value.toLocaleString()}</b>`
      })
    },
    grid: { left: '3%', right: '4%', bottom: '3%', containLabel: true },
    xAxis: {
      type: 'category',
      data: labels,
      axisLabel: { rotate: rotate ?? (labels.length > 15 ? 45 : 0) }
    },
    yAxis: {
      type: 'value',
      axisLabel: {
        formatter: yAxisFormatter || ((v: number) => v >= 10000 ? (v / 10000) + '万' : v + '')
      }
    },
    series: [{
      name: title,
      type: 'bar',
      barMaxWidth,
      data: values,
      itemStyle: {
        color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
          { offset: 0, color },
          { offset: 1, color: color + '66' }
        ]),
        borderRadius: [4, 4, 0, 0]
      }
    }]
  }
}

/**
 * 构建通用折线图配置
 */
export function buildLineOption(
  title: string,
  labels: string[],
  values: number[],
  color: string = CHART_COLORS.stock,
  options?: {
    smooth?: boolean
    areaStyle?: boolean
    yAxisFormatter?: (v: number) => string
  }
): EChartsOption {
  const { smooth = true, areaStyle = false, yAxisFormatter } = options || {}

  return {
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'cross' }
    },
    grid: { left: '3%', right: '4%', bottom: '3%', containLabel: true },
    xAxis: {
      type: 'category',
      data: labels,
      axisLabel: { rotate: labels.length > 15 ? 45 : 0 }
    },
    yAxis: {
      type: 'value',
      axisLabel: {
        formatter: yAxisFormatter || ((v: number) => v >= 10000 ? (v / 10000) + '万' : v + '')
      }
    },
    series: [{
      name: title,
      type: 'line',
      smooth,
      data: values,
      lineStyle: { width: 3, color },
      itemStyle: { color },
      ...(areaStyle ? {
        areaStyle: {
          // v1.8.61 修正：原实现用 color.replace(')', ...).replace('rgb','rgba')，
          // 对十六进制色（如 '#2563eb'）不生效 → 渐变两端同为不透明色，面积图会被整块填实。
          color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
            { offset: 0, color: hexToRgba(color, 0.25) },
            { offset: 1, color: hexToRgba(color, 0.02) }
          ])
        }
      } : {})
    }]
  }
}

/**
 * 构建多系列组合图配置（柱状图 + 折线图）
 */
export function buildComboOption(
  labels: string[],
  series: Array<{
    name: string
    type: 'bar' | 'line'
    data: number[]
    color: string
    smooth?: boolean
    areaStyle?: boolean
  }>,
  options?: {
    tooltipFormatter?: (params: any) => string
    legendTop?: number
    gridTop?: number
    yAxisFormatter?: (v: number) => string
  }
): EChartsOption {
  const { tooltipFormatter, legendTop = 0, gridTop = 40, yAxisFormatter } = options || {}

  return {
    tooltip: {
      trigger: 'axis',
      axisPointer: { type: 'cross' },
      formatter: tooltipFormatter || ((params: any) => {
        let html = `<b>${params[0].name}</b><br/>`
        params.forEach((p: any) => {
          const val = Number(p.value).toLocaleString()
          html += `${p.marker} ${p.seriesName}：<b>¥${val}</b><br/>`
        })
        return html
      })
    },
    legend: { data: series.map(s => s.name), top: legendTop },
    grid: { left: '3%', right: '4%', bottom: '3%', containLabel: true, top: gridTop },
    xAxis: {
      type: 'category',
      data: labels,
      axisLabel: { rotate: labels.length > 15 ? 45 : 0 }
    },
    yAxis: {
      type: 'value',
      axisLabel: {
        formatter: yAxisFormatter || ((v: number) => v >= 10000 ? (v / 10000) + '万' : v + '')
      }
    },
    series: series.map(s => ({
      name: s.name,
      type: s.type,
      ...(s.type === 'bar' ? { barMaxWidth: 30 } : {}),
      smooth: s.smooth ?? true,
      data: s.data,
      lineStyle: s.type === 'line' ? { width: 3, color: s.color } : undefined,
      itemStyle: { color: s.color },
      ...(s.type === 'line' && s.areaStyle ? {
        areaStyle: {
          color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
            { offset: 0, color: s.color + '40' },
            { offset: 1, color: s.color + '05' }
          ])
        }
      } : {}),
      ...(s.type === 'bar' ? {
        itemStyle: {
          color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
            { offset: 0, color: s.color },
            { offset: 1, color: s.color + '66' }
          ]),
          borderRadius: [4, 4, 0, 0]
        }
      } : {})
    }))
  }
}

/**
 * 通用日期范围变化处理
 */
export function useDateRange() {
  const queryType = ref('month')
  const dateRange = ref<string[]>([])

  const onTypeChange = (val: string, getDateRange: (type: string) => TimeRange) => {
    if (val !== 'custom') {
      const range = getDateRange(val)
      dateRange.value = [range.startDate, range.endDate]
    }
  }

  const initDateRange = (type: string, getDateRange: (type: string) => TimeRange) => {
    const range = getDateRange(type)
    dateRange.value = [range.startDate, range.endDate]
  }

  return {
    queryType,
    dateRange,
    onTypeChange,
    initDateRange
  }
}
