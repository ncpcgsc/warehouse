<template>
  <el-card>
    <template #header>
      <div class="card-header">
        <div class="card-header-left">
          <el-icon class="card-header-icon"><DataAnalysis /></el-icon>
          <span>账本重建预检（只读）</span>
        </div>
        <div class="card-header-actions">
          <el-button type="primary" @click="handlePrecheck" :loading="loading">
            <el-icon><Refresh /></el-icon> 执行预检
          </el-button>
        </div>
      </div>
    </template>

    <el-alert
      title="本卡片为只读预检：不写任何业务表、不触发覆盖导入、不消费确认码"
      type="info"
      :closable="false"
      show-icon
      style="margin-bottom: 12px"
    >
      按<b>完整事件口径</b>把全部有效凭证（入库、出库、退货出库、退库、盘点调账、部门调拨）投影成事件序列并回放，
      再与当前账本<b>逐商品、逐仓位</b>比对。领料不单独计数（由其生成的出库单计数）。
      <br />
      <b>当前版本的覆盖导入仍使用「入库−出库」净额重算</b>，本预检仅用于提前验证投影正确性。
    </el-alert>

    <el-empty v-if="!report && !loading" description="点击「执行预检」查看当前账本的事件投影结果" :image-size="80" />

    <div v-if="report" class="precheck-body">
      <el-alert
        :title="report.pass ? '预检通过：完整事件口径与当前账本完全一致' : '预检未通过：存在阻断项，不得执行重建'"
        :type="report.pass ? 'success' : 'error'"
        :closable="false"
        show-icon
        style="margin-bottom: 12px"
      />

      <div class="stat-grid">
        <div class="stat-item">
          <div class="stat-label">全局事件数</div>
          <div class="stat-value">{{ report.globalEventCount }}</div>
        </div>
        <div class="stat-item">
          <div class="stat-label">仓位事件数</div>
          <div class="stat-value">{{ report.custodyEventCount }}</div>
        </div>
        <div class="stat-item">
          <div class="stat-label">投影终态总量</div>
          <div class="stat-value">{{ fmt(report.projectedTotal) }}</div>
        </div>
        <div class="stat-item">
          <div class="stat-label">账面 Σ商品</div>
          <div class="stat-value">{{ fmt(report.bookGoodsSum) }}</div>
        </div>
        <div class="stat-item">
          <div class="stat-label">账面 Σ结存</div>
          <div class="stat-value">{{ fmt(report.bookStockSum) }}</div>
        </div>
        <div class="stat-item" :class="{ 'stat-danger': report.globalDiffCount > 0 }">
          <div class="stat-label">逐商品差异</div>
          <div class="stat-value">{{ report.globalDiffCount }}</div>
        </div>
        <div class="stat-item" :class="{ 'stat-danger': report.custodyDiffCount > 0 }">
          <div class="stat-label">逐仓位差异</div>
          <div class="stat-value">{{ report.custodyDiffCount }}</div>
        </div>
      </div>

      <div v-if="eventTypeRows.length" class="section">
        <div class="section-title">各来源事件数</div>
        <el-tag v-for="r in eventTypeRows" :key="r.type" class="type-tag" size="small">
          {{ r.type }}：{{ r.count }}
        </el-tag>
      </div>

      <div v-if="report.blockers?.length" class="section">
        <div class="section-title section-title-danger">阻断项（{{ report.blockers.length }}）</div>
        <ul class="issue-list">
          <li v-for="(b, i) in report.blockers" :key="'b' + i" class="issue-danger">{{ b }}</li>
        </ul>
      </div>

      <div v-if="report.warnings?.length" class="section">
        <div class="section-title section-title-warning">提示项（{{ report.warnings.length }}）</div>
        <ul class="issue-list">
          <li v-for="(w, i) in report.warnings" :key="'w' + i" class="issue-warning">{{ w }}</li>
        </ul>
      </div>

      <div v-if="report.transientNegativeNotes?.length" class="section">
        <div class="section-title section-title-warning">
          回放途中负余额（{{ report.transientNegativeNotes.length }}，仅提示，终态为准）
        </div>
        <ul class="issue-list">
          <li v-for="(n, i) in report.transientNegativeNotes" :key="'n' + i" class="issue-warning">{{ n }}</li>
        </ul>
      </div>

      <div v-if="report.globalDiffs?.length" class="section">
        <div class="section-title section-title-danger">逐商品差异明细</div>
        <el-table :data="report.globalDiffs" size="small" max-height="260" border>
          <el-table-column prop="goodsId" label="商品ID" width="100" />
          <el-table-column label="事件投影" width="140">
            <template #default="{ row }">{{ fmt(row.projected) }}</template>
          </el-table-column>
          <el-table-column label="账面余额" width="140">
            <template #default="{ row }">{{ fmt(row.book) }}</template>
          </el-table-column>
          <el-table-column label="差额" width="140">
            <template #default="{ row }">{{ fmt(row.diff) }}</template>
          </el-table-column>
          <el-table-column prop="note" label="说明" />
        </el-table>
      </div>

      <div v-if="report.custodyDiffs?.length" class="section">
        <div class="section-title section-title-danger">逐仓位差异明细</div>
        <el-table :data="report.custodyDiffs" size="small" max-height="260" border>
          <el-table-column prop="goodsId" label="商品ID" width="100" />
          <el-table-column prop="customerId" label="仓位ID" width="100" />
          <el-table-column label="事件投影" width="140">
            <template #default="{ row }">{{ fmt(row.projected) }}</template>
          </el-table-column>
          <el-table-column label="账面结存" width="140">
            <template #default="{ row }">{{ fmt(row.book) }}</template>
          </el-table-column>
          <el-table-column label="差额" width="140">
            <template #default="{ row }">{{ fmt(row.diff) }}</template>
          </el-table-column>
          <el-table-column prop="note" label="说明" />
        </el-table>
      </div>

      <div class="section footnote">{{ report.note }}</div>
    </div>
  </el-card>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { DataAnalysis, Refresh } from '@element-plus/icons-vue'
import { precheckLedger } from '@/api/ledger'

const loading = ref(false)
const report = ref<any>(null)

const eventTypeRows = computed(() => {
  const counts = report.value?.eventCounts || {}
  return Object.entries(counts).map(([type, count]) => ({ type, count }))
})

/** 数量按 4 位小数展示（与 decimal(12,4) 口径一致），不改变原值 */
function fmt(v: unknown): string {
  if (v === null || v === undefined || v === '') return '-'
  const n = Number(v)
  return Number.isNaN(n) ? String(v) : n.toFixed(4)
}

async function handlePrecheck() {
  loading.value = true
  try {
    const res: any = await precheckLedger()
    if (res.code !== 200) return
    report.value = res.data || {}
    if (report.value.pass) {
      ElMessage.success('预检通过：事件投影与当前账本一致')
    } else {
      ElMessage.warning('预检未通过：请先处理阻断项')
    }
  } catch {
    // 拦截器已提示错误
  } finally {
    loading.value = false
  }
}
</script>

<style scoped lang="scss">
.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.card-header-left {
  display: flex;
  align-items: center;
  gap: var(--spacing-sm);
  font-weight: 600;
  font-size: var(--font-size-lg);
  color: var(--text-primary);
}

.card-header-icon {
  color: var(--primary-color);
  font-size: 20px;
}

.card-header-actions {
  display: flex;
  gap: var(--spacing-sm);
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(140px, 1fr));
  gap: var(--spacing-sm);
  margin-bottom: var(--spacing-md);
}

.stat-item {
  padding: var(--spacing-sm);
  border: 1px solid var(--border-color, #e5e7eb);
  border-radius: var(--radius-md, 6px);
  background: var(--bg-secondary, #f9fafb);
}

.stat-danger {
  border-color: var(--el-color-danger);
}

.stat-label {
  font-size: var(--font-size-sm);
  color: var(--text-secondary);
  margin-bottom: 4px;
}

.stat-value {
  font-size: var(--font-size-lg);
  font-weight: 600;
  color: var(--text-primary);
  font-variant-numeric: tabular-nums;
}

.section {
  margin-top: var(--spacing-md);
}

.section-title {
  font-weight: 600;
  margin-bottom: var(--spacing-xs);
  color: var(--text-primary);
}

.section-title-danger {
  color: var(--el-color-danger);
}

.section-title-warning {
  color: var(--el-color-warning);
}

.type-tag {
  margin-right: var(--spacing-xs);
  margin-bottom: var(--spacing-xs);
}

.issue-list {
  margin: 0;
  padding-left: 20px;
  font-size: var(--font-size-sm);
  line-height: 1.7;
}

.issue-danger {
  color: var(--el-color-danger);
}

.issue-warning {
  color: var(--el-color-warning);
}

.footnote {
  font-size: var(--font-size-sm);
  color: var(--text-secondary);
}
</style>
