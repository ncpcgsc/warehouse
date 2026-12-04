<template>
  <div class="dashboard">
    <div class="welcome-banner animate-fade-in-up">
      <div class="banner-pattern"></div>
      <div class="banner-mesh-overlay"></div>
      <div class="welcome-content">
        <p class="welcome-greeting">{{ greeting }}</p>
        <h2 class="welcome-title">{{ authStore.user?.name || '管理员' }}</h2>
        <p class="welcome-desc">备品备件库存管理系统 · 实时数据概览</p>
      </div>
      <div class="welcome-decoration">
        <div class="deco-shape deco-1"></div>
        <div class="deco-shape deco-2"></div>
        <div class="deco-shape deco-3"></div>
        <div class="deco-ring deco-4"></div>
        <div class="deco-ring deco-5"></div>
      </div>
    </div>

    <!-- 库存总览统计卡片：库存总量 / 商品总数 / 库存预警数 / 今日入库 / 今日出库 -->
    <div class="stats-row animate-fade-in-up delay-100">
      <div class="stat-card stat-total">
        <div class="stat-icon-wrap stat-icon-total">
          <el-icon class="stat-icon"><Box /></el-icon>
        </div>
        <div class="stat-info">
          <span class="stat-number">{{ fmtNum(stockTotal) }}</span>
          <span class="stat-label">库存总量</span>
        </div>
      </div>
      <div class="stat-card stat-goods">
        <div class="stat-icon-wrap stat-icon-goods">
          <el-icon class="stat-icon"><Files /></el-icon>
        </div>
        <div class="stat-info">
          <span class="stat-number">{{ fmtNum(goodsTotal) }}</span>
          <span class="stat-label">商品总数</span>
        </div>
      </div>
      <div class="stat-card stat-warning" :class="{ 'stat-alert': warningCount > 0 }">
        <div class="stat-icon-wrap stat-icon-warning">
          <el-icon class="stat-icon"><WarningFilled /></el-icon>
          <span v-if="warningCount > 0" class="alert-dot"></span>
        </div>
        <div class="stat-info">
          <span class="stat-number stat-number-danger">{{ fmtNum(warningCount) }}</span>
          <span class="stat-label">
            库存预警
            <el-tag v-if="outOfStockCount > 0" type="danger" size="small" effect="dark" round class="alert-tag">
              含缺货 {{ outOfStockCount }}
            </el-tag>
          </span>
        </div>
      </div>
      <div class="stat-card stat-inport">
        <div class="stat-icon-wrap stat-icon-inport">
          <el-icon class="stat-icon"><Download /></el-icon>
        </div>
        <div class="stat-info">
          <span class="stat-number">{{ fmtNum(todayInport) }}</span>
          <span class="stat-label">今日入库</span>
        </div>
      </div>
      <div class="stat-card stat-outbound">
        <div class="stat-icon-wrap stat-icon-outbound">
          <el-icon class="stat-icon"><Upload /></el-icon>
        </div>
        <div class="stat-info">
          <span class="stat-number">{{ fmtNum(todayOutbound) }}</span>
          <span class="stat-label">今日出库</span>
        </div>
      </div>
    </div>

    <!-- 库存状态可视化：状态分布饼图 + 近 7 日出入库趋势 -->
    <el-row :gutter="16" class="chart-row">
      <el-col :xs="24" :lg="10">
        <el-card class="dashboard-card chart-card animate-fade-in-up delay-200" shadow="hover">
          <template #header>
            <div class="card-header">
              <div class="card-header-left">
                <div class="header-icon-wrap status-icon-wrap">
                  <el-icon class="header-icon"><PieChart /></el-icon>
                </div>
                <div class="header-text-group">
                  <span class="header-title">库存状态分布</span>
                  <span class="header-subtitle">正常 / 低库存 / 缺货</span>
                </div>
              </div>
            </div>
          </template>
          <div ref="statusChartRef" class="chart-container"></div>
        </el-card>
      </el-col>
      <el-col :xs="24" :lg="14">
        <el-card class="dashboard-card chart-card animate-fade-in-up delay-200" shadow="hover">
          <template #header>
            <div class="card-header">
              <div class="card-header-left">
                <div class="header-icon-wrap trend-icon-wrap">
                  <el-icon class="header-icon"><TrendCharts /></el-icon>
                </div>
                <div class="header-text-group">
                  <span class="header-title">近 7 日出入库趋势</span>
                  <span class="header-subtitle">按天聚合数量</span>
                </div>
              </div>
            </div>
          </template>
          <div ref="trendChartRef" class="chart-container"></div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 低库存/缺货预警列表 + 最近出入库记录概览 -->
    <el-row :gutter="16">
      <el-col :xs="24" :lg="13">
        <el-card class="dashboard-card warning-card animate-fade-in-up delay-300" shadow="hover">
          <template #header>
            <div class="card-header">
              <div class="card-header-left">
                <div class="header-icon-wrap warning-icon-wrap">
                  <el-icon class="header-icon"><Warning /></el-icon>
                </div>
                <div class="header-text-group">
                  <span class="header-title">低库存 / 缺货预警</span>
                  <span class="header-subtitle">低于安全库存的商品，缺货优先展示</span>
                </div>
              </div>
              <el-tag v-if="warningTotal > 0" :type="outOfStockCount > 0 ? 'danger' : 'warning'" size="small" class="count-tag" effect="dark" round>
                {{ warningTotal }} 项预警
              </el-tag>
              <!-- v1.8.19：预警表限量渲染；v1.8.60 / PERF-01 改为服务端 TopN，
                   角标与「查看全部」判定改用服务端总数 warningTotal（不再是已加载行数）。 -->
              <el-button v-if="warningTotal > WARNING_DISPLAY_LIMIT" link type="primary" size="small" class="count-tag" @click="router.push('/business/goods')">
                查看全部
              </el-button>
            </div>
          </template>
          <div v-if="warningGoods.length === 0" class="empty-state">
            <div class="empty-icon-wrap empty-icon-success">
              <el-icon class="empty-icon"><CircleCheck /></el-icon>
            </div>
            <span class="empty-text">暂无预警</span>
            <span class="empty-sub-text">所有商品库存均处于安全水平</span>
          </div>
          <el-table
            v-else
            :data="displayedWarningGoods"
            size="small"
            stripe
            class="warning-table"
            :row-class-name="warningRowClass"
            :header-cell-style="{ background: 'var(--bg-secondary)', color: 'var(--text-primary)', fontWeight: '600' }"
          >
            <el-table-column prop="goodsname" label="商品名称" min-width="110">
              <template #default="{ row }">
                <div class="goods-name">
                  <el-icon class="goods-icon"><Goods /></el-icon>
                  {{ row.goodsname }}
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="providername" label="供应商" min-width="90" show-overflow-tooltip />
            <el-table-column prop="number" label="当前库存" width="90" align="center">
              <template #default="{ row }">
                <el-tag :type="numVal(row.number) <= 0 ? 'danger' : 'warning'" size="small" effect="dark" round>
                  {{ row.number }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="dangernum" label="预警值" width="70" align="center">
              <template #default="{ row }">
                <span class="danger-num">{{ row.dangernum }}</span>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="86" align="center">
              <template #default="{ row }">
                <el-tag v-if="numVal(row.number) <= 0" type="danger" size="small" effect="dark" round class="blink-tag">缺货</el-tag>
                <el-tag v-else type="warning" size="small" effect="plain" round>低库存</el-tag>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-col>
      <el-col :xs="24" :lg="11">
        <el-card class="dashboard-card ops-card animate-fade-in-up delay-300" shadow="hover">
          <template #header>
            <div class="card-header">
              <div class="card-header-left">
                <div class="header-icon-wrap ops-icon-wrap">
                  <el-icon class="header-icon"><List /></el-icon>
                </div>
                <div class="header-text-group">
                  <span class="header-title">最近出入库记录</span>
                  <span class="header-subtitle">入库、出库、退库退货动态</span>
                </div>
              </div>
              <el-tag v-if="recentOps.length > 0" type="info" size="small" class="count-tag" effect="plain" round>
                {{ recentOps.length }} 条
              </el-tag>
            </div>
          </template>
          <div v-if="recentOps.length === 0" class="empty-state">
            <div class="empty-icon-wrap">
              <el-icon class="empty-icon"><DocumentRemove /></el-icon>
            </div>
            <span class="empty-text">暂无出入库记录</span>
          </div>
          <div v-else class="ops-list">
            <div v-for="(op, idx) in recentOps" :key="idx" class="ops-item">
              <el-tag :type="op.typeTag || 'info'" size="small" effect="dark" round class="ops-type">{{ op.type }}</el-tag>
              <div class="ops-main">
                <span class="ops-goods">{{ op.goodsname }}</span>
                <span class="ops-meta">
                  <b class="ops-qty">{{ op.number }}</b>
                  <span class="ops-person">{{ op.operateperson }}</span>
                </span>
              </div>
              <span class="ops-time">{{ fmtTime(op.time) }}</span>
            </div>
          </div>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { useDashboard } from '@/composables/useDashboard'
import {
  Box, Files, WarningFilled, Download, Upload,
  PieChart, TrendCharts, Warning, CircleCheck, List, DocumentRemove, Goods
} from '@element-plus/icons-vue'

const authStore = useAuthStore()
const router = useRouter()

// v1.8.38 L1：脚本逻辑全部抽到 useDashboard composable，此处仅解构模板所需绑定。
const {
  WARNING_DISPLAY_LIMIT,
  stockTotal,
  goodsTotal,
  warningCount,
  outOfStockCount,
  todayInport,
  todayOutbound,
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
} = useDashboard()
</script>

<style scoped>
.dashboard {
  padding: var(--spacing-xs);
}

.welcome-banner {
  background: linear-gradient(135deg, #1e3a8a 0%, #2563eb 40%, #0ea5e9 100%);
  border-radius: var(--border-radius-xl);
  padding: var(--spacing-2xl) var(--spacing-xl);
  margin-bottom: var(--spacing-lg);
  position: relative;
  overflow: hidden;
  color: #fff;
  min-height: 160px;
  display: flex;
  align-items: center;
}

.banner-pattern {
  position: absolute;
  inset: 0;
  background-image:
    radial-gradient(circle at 20% 50%, rgba(255, 255, 255, 0.06) 1px, transparent 1px),
    radial-gradient(circle at 80% 20%, rgba(255, 255, 255, 0.04) 1px, transparent 1px);
  background-size: 32px 32px, 48px 48px;
  z-index: 1;
}

.banner-mesh-overlay {
  position: absolute;
  inset: 0;
  background:
    radial-gradient(ellipse at 10% 20%, rgba(var(--brand-accent-rgb), 0.3) 0%, transparent 50%),
    radial-gradient(ellipse at 90% 80%, rgba(var(--primary-rgb), 0.25) 0%, transparent 50%),
    radial-gradient(ellipse at 50% 50%, rgba(var(--brand-accent-rgb), 0.15) 0%, transparent 60%);
  z-index: 1;
}

.welcome-content {
  position: relative;
  z-index: 2;
}

.welcome-greeting {
  font-size: var(--font-size-sm);
  color: rgba(255, 255, 255, 0.7);
  margin: 0 0 var(--spacing-xs);
  letter-spacing: 1px;
  text-transform: uppercase;
  font-weight: 500;
}

.welcome-title {
  font-size: var(--font-size-4xl);
  font-weight: 700;
  margin: 0 0 var(--spacing-sm);
  color: #fff;
  letter-spacing: var(--letter-spacing-tight);
  line-height: var(--line-height-tight);
}

.welcome-desc {
  font-size: var(--font-size-base);
  color: rgba(255, 255, 255, 0.65);
  margin: 0;
  letter-spacing: 0.5px;
}

/* v1.8.19 治理：deco 装饰元素原带 float transform 无限动画（6~12s infinite）。
   与 banner 多重渐变背景叠加后在软件渲染/无 GPU 远程桌面现场每帧主线程重绘，
   实测「首页→商品管理」菜单切换 12~15s（A/B：禁全部动画后 1.8s）。
   装饰浮动幅度仅 6~12px，静态化视觉损失极小。 */
.welcome-decoration {
  position: absolute;
  top: 0;
  right: 0;
  bottom: 0;
  width: 55%;
  overflow: hidden;
  z-index: 2;
}

.deco-shape {
  position: absolute;
  border-radius: 50%;
  /* v1.8.19：移除 backdrop-filter: blur(8px)——软件渲染下每帧全量模糊重绘，
     与 float 动画叠加是「首页→商品 13.7s」的放大器；半透明背景视觉效果等价。 */
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid rgba(255, 255, 255, 0.12);
}

.deco-1 {
  width: 200px;
  height: 200px;
  top: -50px;
  right: -30px;
}

.deco-2 {
  width: 140px;
  height: 140px;
  bottom: -40px;
  right: 120px;
}

.deco-3 {
  width: 90px;
  height: 90px;
  top: 20px;
  right: 240px;
}

.deco-ring {
  position: absolute;
  border-radius: 50%;
  border: 2px solid rgba(255, 255, 255, 0.1);
}

.deco-4 {
  width: 160px;
  height: 160px;
  top: -20px;
  right: 160px;
}

.deco-5 {
  width: 100px;
  height: 100px;
  bottom: -10px;
  right: 30px;
  border-width: 1px;
}

/* ---- 统计卡片：响应式栅格（<1100px 自动换行，<640px 单列） ---- */
.stats-row {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: var(--spacing-md);
  margin-bottom: var(--spacing-lg);
}

@media (max-width: 1100px) {
  .stats-row { grid-template-columns: repeat(3, 1fr); }
}

@media (max-width: 640px) {
  .stats-row { grid-template-columns: repeat(2, 1fr); }
  .welcome-banner { min-height: 120px; padding: var(--spacing-lg) var(--spacing-md); }
  .welcome-title { font-size: var(--font-size-2xl); }
  .welcome-decoration { display: none; }
}

.stat-card {
  background: var(--bg-primary);
  border-radius: var(--border-radius-lg);
  padding: var(--spacing-lg);
  display: flex;
  align-items: center;
  gap: var(--spacing-md);
  border: 1px solid var(--border-light);
  transition: all var(--transition-base);
  position: relative;
  overflow: hidden;
}

.stat-card::before {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  border-radius: var(--border-radius-lg) var(--border-radius-lg) 0 0;
}

/* v1.8.61：五张统计卡的色相全部收敛到品牌色板（原 #8b5cf6 紫、#059669 深绿均不在色板内） */
.stat-total::before { background: var(--primary-gradient); }
.stat-goods::before { background: linear-gradient(135deg, #0ea5e9, #38bdf8); }
.stat-warning::before { background: linear-gradient(135deg, #f59e0b, #ef4444); }
.stat-inport::before { background: linear-gradient(135deg, #10b981, #34d399); }
.stat-outbound::before { background: linear-gradient(135deg, #6366f1, #4f46e5); }

.stat-card:hover {
  transform: translateY(-3px);
  box-shadow: var(--shadow-md);
}

.stat-icon-wrap {
  width: 48px;
  height: 48px;
  border-radius: var(--border-radius-md);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  position: relative;
}

.stat-icon-total { background: rgba(var(--primary-rgb), 0.1); color: var(--primary-color); }
.stat-icon-goods { background: rgba(var(--brand-accent-rgb), 0.1); color: var(--brand-accent); }
.stat-icon-warning { background: rgba(var(--accent-rgb), 0.1); color: var(--accent-color); }
.stat-icon-inport { background: rgba(16, 185, 129, 0.1); color: var(--success-color); }
.stat-icon-outbound { background: rgba(99, 102, 241, 0.1); color: var(--info-color); }

.stat-icon { font-size: 22px; }

/* 预警卡片醒目态：静态高亮（v1.8.19 治理：原 alertGlow box-shadow 2.4s infinite
   呼吸动画在软件渲染/无 GPU 远程桌面现场每帧重绘整卡，实测致「首页→商品管理」
   菜单切换 13.7s；A/B 对照禁动画后 1.2s。改静态阴影，视觉保留、零重绘成本。 */
.stat-card.stat-alert {
  border-color: rgba(var(--danger-rgb), 0.45);
  background: linear-gradient(180deg, rgba(var(--danger-rgb), 0.04), var(--bg-primary));
  box-shadow: 0 0 0 1px rgba(var(--danger-rgb), 0.18);
}

.alert-dot {
  position: absolute;
  top: -4px;
  right: -4px;
  width: 12px;
  height: 12px;
  border-radius: 50%;
  background: var(--danger-color);
  border: 2px solid var(--bg-primary);
  animation: pulseDot 1.6s ease-in-out infinite;
}

.alert-tag { margin-left: 4px; }

.stat-number-danger { color: var(--danger-color); }

.stat-info {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.stat-number {
  font-size: var(--font-size-3xl);
  font-weight: 700;
  color: var(--text-primary);
  line-height: 1.1;
  letter-spacing: var(--letter-spacing-tight);
  white-space: nowrap;
}

.stat-label {
  font-size: var(--font-size-sm);
  color: var(--text-secondary);
  font-weight: 500;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
}

@keyframes pulseDot {
  0%, 100% { transform: scale(1); opacity: 1; }
  50% { transform: scale(1.35); opacity: 0.75; }
}

@keyframes blinkTag {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.55; }
}

/* ---- 图表区 ---- */
.chart-row { margin-bottom: var(--spacing-sm); }


.chart-container {
  width: 100%;
  height: 280px;
}

@media (max-width: 640px) {
  .chart-container { height: 230px; }
}

.dashboard-card {
  border-radius: var(--border-radius-lg);
  overflow: hidden;
  transition: all var(--transition-base);
}

.dashboard-card:hover {
  transform: translateY(-4px);
  box-shadow: var(--shadow-lg);
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-sm);
}

.card-header-left {
  display: flex;
  align-items: center;
  gap: var(--spacing-md);
}

.header-icon-wrap {
  width: 40px;
  height: 40px;
  border-radius: var(--border-radius-md);
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.status-icon-wrap {
  background: linear-gradient(135deg, rgba(16, 185, 129, 0.15), rgba(59, 130, 246, 0.15));
  color: var(--success-color);
}

.trend-icon-wrap {
  background: linear-gradient(135deg, rgba(99, 102, 241, 0.15), rgba(139, 92, 246, 0.15));
  color: var(--info-color);
}

.ops-icon-wrap {
  background: linear-gradient(135deg, rgba(var(--primary-rgb), 0.15), rgba(99, 102, 241, 0.15));
  color: var(--primary-color);
}

.warning-icon-wrap {
  background: linear-gradient(135deg, rgba(var(--accent-rgb), 0.15), rgba(239, 68, 68, 0.12));
  color: var(--accent-color);
}

.header-icon { font-size: 20px; }

.header-text-group {
  display: flex;
  flex-direction: column;
  gap: 1px;
}

.header-title {
  font-weight: 600;
  font-size: var(--font-size-lg);
  color: var(--text-primary);
  line-height: 1.3;
}

.header-subtitle {
  font-size: var(--font-size-xs);
  color: var(--text-placeholder);
  font-weight: 400;
}

.count-tag {
  font-weight: 600;
  letter-spacing: 0.3px;
  flex-shrink: 0;
}

/* ---- 预警表 ---- */
.warning-table {
  border-radius: var(--border-radius-md);
  overflow: hidden;
}

.goods-name {
  display: flex;
  align-items: center;
  gap: var(--spacing-sm);
}

.goods-icon {
  color: var(--primary-color);
  font-size: 16px;
}

.danger-num {
  color: var(--danger-color);
  font-weight: 600;
}

.blink-tag { animation: blinkTag 1.8s ease-in-out infinite; }

:deep(.warning-row-out) {
  background: rgba(239, 68, 68, 0.05);
}

:deep(.warning-row-out > td) {
  border-bottom: 1px solid rgba(239, 68, 68, 0.12) !important;
}

:deep(.el-table__row) {
  transition: all var(--transition-fast);
}

:deep(.el-table__row:hover > td) {
  background-color: rgba(var(--primary-rgb), 0.04) !important;
}

/* ---- 最近出入库记录 ---- */
.ops-list {
  display: flex;
  flex-direction: column;
  max-height: 320px;
  overflow-y: auto;
}

.ops-item {
  display: flex;
  align-items: center;
  gap: var(--spacing-sm);
  padding: var(--spacing-sm) var(--spacing-xs);
  border-bottom: 1px dashed var(--border-light);
  transition: background var(--transition-fast);
}

.ops-item:last-child { border-bottom: none; }

.ops-item:hover { background: rgba(var(--primary-rgb), 0.04); }

.ops-type { flex-shrink: 0; width: 66px; justify-content: center; }

.ops-main {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-sm);
}

.ops-goods {
  font-size: var(--font-size-sm);
  color: var(--text-primary);
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ops-meta {
  display: flex;
  align-items: center;
  gap: var(--spacing-sm);
  flex-shrink: 0;
}

.ops-qty {
  color: var(--primary-color);
  font-size: var(--font-size-sm);
}

.ops-person {
  font-size: var(--font-size-xs);
  color: var(--text-secondary);
}

.ops-time {
  font-size: var(--font-size-xs);
  color: var(--text-placeholder);
  flex-shrink: 0;
  width: 84px;
  text-align: right;
}

/* ---- 空状态 ---- */
.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: var(--spacing-2xl) var(--spacing-lg);
  gap: var(--spacing-sm);
}

.empty-icon-wrap {
  width: 72px;
  height: 72px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(var(--primary-rgb), 0.06);
  margin-bottom: var(--spacing-xs);
}

.empty-icon-wrap.empty-icon-success {
  background: rgba(16, 185, 129, 0.08);
}

.empty-icon {
  font-size: 32px;
  color: var(--text-placeholder);
  opacity: 0.6;
}

.empty-icon-wrap.empty-icon-success .empty-icon {
  color: var(--success-color);
  opacity: 0.8;
}

.empty-text {
  font-size: var(--font-size-base);
  color: var(--text-secondary);
  font-weight: 500;
}

.empty-sub-text {
  font-size: var(--font-size-xs);
  color: var(--text-placeholder);
}

:deep(.el-card__header) {
  background: var(--bg-primary);
  border-bottom: 1px solid var(--border-light);
  padding: var(--spacing-md) var(--spacing-lg);
}

:deep(.el-card__body) {
  padding: var(--spacing-md) var(--spacing-lg);
}
</style>
