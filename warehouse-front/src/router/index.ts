import { createRouter, createWebHashHistory } from 'vue-router'
import NProgress from 'nprogress'
import 'nprogress/nprogress.css'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { usePermission } from '@/composables/usePermission'

const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    {
      path: '/login',
      name: 'Login',
      component: () => import('@/views/login/index.vue'),
      meta: { title: '登录' }
    },
    {
      path: '/',
      component: () => import('@/layout/index.vue'),
      redirect: '/dashboard',
      children: [
        {
          path: 'dashboard',
          name: 'Dashboard',
          component: () => import('@/views/dashboard/index.vue'),
          meta: { title: '后台首页' }
        },
        {
          path: 'system/user',
          name: 'UserManager',
          component: () => import('@/views/system/user/index.vue'),
          meta: { title: '用户管理' }
        },
        {
          path: 'system/user/profile',
          name: 'UserProfile',
          component: () => import('@/views/system/user/profile.vue'),
          meta: { title: '个人信息' }
        },
        {
          path: 'system/user/changePassword',
          name: 'ChangePassword',
          component: () => import('@/views/system/user/changePassword.vue'),
          meta: { title: '修改密码' }
        },
        {
          path: 'system/role',
          name: 'RoleManager',
          component: () => import('@/views/system/role/index.vue'),
          meta: { title: '角色管理' }
        },
        {
          path: 'system/dept',
          name: 'DeptManager',
          component: () => import('@/views/system/dept/index.vue'),
          meta: { title: '部门管理' }
        },
        {
          path: 'system/menu',
          name: 'MenuManager',
          component: () => import('@/views/system/menu/index.vue'),
          meta: { title: '菜单管理' }
        },
        {
          path: 'system/permission',
          name: 'PermissionManager',
          component: () => import('@/views/system/permission/index.vue'),
          meta: { title: '权限管理' }
        },
        {
          path: 'system/notice',
          name: 'NoticeManager',
          component: () => import('@/views/system/notice/index.vue'),
          meta: { title: '公告管理' }
        },
        {
          path: 'system/loginfo',
          name: 'LoginfoManager',
          component: () => import('@/views/system/loginfo/index.vue'),
          meta: { title: '登录日志' }
        },
        {
          path: 'system/operation-log',
          name: 'OperationLogManager',
          component: () => import('@/views/system/operation-log/index.vue'),
          meta: { title: '操作日志' }
        },
        {
          path: 'system/data-recovery',
          name: 'DataRecovery',
          component: () => import('@/views/system/data-recovery/index.vue'),
          meta: { title: '备份/恢复数据' }
        },
        {
          path: 'system/icon',
          name: 'IconManager',
          component: () => import('@/views/system/icon/index.vue'),
          meta: { title: '图标管理' }
      },
      {
        path: 'business/provider',
          name: 'ProviderManager',
          component: () => import('@/views/business/provider/index.vue'),
          meta: { title: '供应商管理' }
        },
        {
          path: 'business/category',
          name: 'CategoryManager',
          component: () => import('@/views/business/category/index.vue'),
          meta: { title: '备件分类' }
        },
        {
          path: 'business/goods',
          name: 'GoodsManager',
          component: () => import('@/views/business/goods/index.vue'),
          meta: { title: '备品备件管理' }
        },
        {
          path: 'business/customer',
          name: 'CustomerManager',
          component: () => import('@/views/business/customer/index.vue'),
          meta: { title: '客户管理' }
        },
        {
          path: 'business/inport',
          name: 'InportManager',
          component: () => import('@/views/business/inport/index.vue'),
          meta: { title: '入库管理' }
        },
        {
          path: 'business/outport',
          name: 'OutportManager',
          component: () => import('@/views/business/outport/index.vue'),
          meta: { title: '进货退货' }
        },
        {
          path: 'business/outbound',
          name: 'OutboundManager',
          component: () => import('@/views/business/outbound/index.vue'),
          meta: { title: '出库管理' }
        },
        {
          path: 'business/outboundReturn',
          name: 'OutboundReturnManager',
          component: () => import('@/views/business/outboundReturn/index.vue'),
          meta: { title: '出库退货' }
        },
        {
          path: 'business/report',
          name: 'ReportManager',
          component: () => import('@/views/business/report/index.vue'),
          meta: { title: '报表管理' }
        },
        {
          path: 'business/inport-analysis',
          name: 'InportAnalysis',
          component: () => import('@/views/business/inport-analysis/index.vue'),
          meta: { title: '进销金额分析' }
        },
        {
          path: 'business/goods-analysis',
          name: 'GoodsAnalysis',
          component: () => import('@/views/business/goods-analysis/index.vue'),
          meta: { title: '进销商品分析' }
        },
        {
          path: 'business/profit-analysis',
          name: 'ProfitAnalysis',
          component: () => import('@/views/business/profit-analysis/index.vue'),
          meta: { title: '库存情况分析' }
        },
        {
          path: 'business/purchase-summary',
          name: 'PurchaseSummary',
          component: () => import('@/views/business/purchase-summary/index.vue'),
          meta: { title: '供应商采购汇总' }
        },
        {
          path: 'business/stockout-summary',
          name: 'StockoutSummary',
          component: () => import('@/views/business/stockout-summary/index.vue'),
          meta: { title: '部门出库汇总' }
        },
        {
          path: 'business/monthly-summary',
          name: 'MonthlySummary',
          component: () => import('@/views/business/monthly-summary/index.vue'),
          meta: { title: '月度金额汇总' }
        },
        {
          path: 'business/unified-query',
          name: 'UnifiedQuery',
          component: () => import('@/views/business/unified-query/index.vue'),
          meta: { title: '统一万能查询' }
        },
        {
          // v1.8.21：本页原为 business/inventory-snapshot（v1.8.4 由孤儿页面
          // inventory-check 收敛而来），现合二为一升级为「月末库存快照」管理页——
          // 按月份筛选、月度摘要列表、SKU 明细分页、按快照日期删除、手动/自动生成。
          // 旧单日期查看页与路由已删除；菜单侧旧「库存快照」行 282 由迁移置 available=0，
          // 原「月度盘存」残留菜单 275 原位改造为本页入口
          // （见 mysql/update_v1821_month_end_snapshot.sql）。
          path: 'business/month-end-snapshot',
          name: 'MonthEndSnapshot',
          component: () => import('@/views/business/month-end-snapshot/index.vue'),
          meta: { title: '月末库存快照' }
        },
        {
          path: 'business/inventory-report',
          name: 'InventoryReport',
          component: () => import('@/views/business/inventory-report/index.vue'),
          meta: { title: '现有库存报表' }
        },
        {
          path: 'business/requisition/apply',
          name: 'RequisitionApply',
          component: () => import('@/views/business/requisition/apply.vue'),
          meta: { title: '我的申请' }
        },
        {
          path: 'business/requisition/todo',
          name: 'RequisitionTodo',
          component: () => import('@/views/business/requisition/todo.vue'),
          meta: { title: '待办确认' }
        },
        {
          path: 'business/transfer',
          name: 'TransferManager',
          component: () => import('@/views/business/transfer/index.vue'),
          meta: { title: '调拨管理' }
        },
        {
          path: 'business/stocktaking',
          name: 'StocktakingManager',
          component: () => import('@/views/business/stocktaking/index.vue'),
          meta: { title: '盘点管理' }
        },
        // v1.8.6：月度盘存页面与路由已随模块下线移除（菜单/权限行见
        // mysql/update_v186_remove_monthly_stocktake.sql），口径同 v1.8.0 移除批次台账。
        {
          path: '/:pathMatch(.*)*',
          name: 'NotFound',
          component: () => import('@/views/NotFound.vue'),
          meta: { title: '页面不存在' }
        }
      ]
    }
  ]
})

NProgress.configure({ showSpinner: false })

// 路由级权限映射：与后端 RBAC 的 percode（<entity>:<action>）对齐。
// 仅对受保护实体生效；未登记本条目的路径不拦截（放行）。
// 注意：本表与后端 SaTokenConfigure.PERMISSIONED_ENTITIES 必须保持同一张清单——
// 后端未纳管的实体，前端单方收紧只会破坏可用性；前端漏配而后端已纳管的，
// 整条链路仍 fail-open（页面可进、接口被拦，用户看到的是"空页面"）。
const ROUTE_PERMISSION: Record<string, string> = {
  '/system/user': 'user:view',
  '/system/role': 'role:view',
  '/system/dept': 'dept:view',
  '/system/menu': 'menu:view',
  '/system/permission': 'permission:view',
  '/system/notice': 'notice:view',
  '/system/loginfo': 'info:view',
  // 2026-09-12（v1.4.8）：操作日志页此前漏配——后端 /operationLog/** 未纳入白名单
  // （fail-open 放行），前端此处也没有条目，整条链路对任意登录用户敞开。
  // 现与「登录日志」保持一致，均要求 info:view。
  '/system/operation-log': 'info:view',
  // 2026-10-14（v1.8.30）：缓存管理页已整模块下线（后端 CacheController 一并移除），
  // 原 '/system/cache': 'cache:view' 条目随之删除 —— 表中不再有无端点对应的映射。
  '/system/data-recovery': 'backup:view',
  '/business/provider': 'provider:view',
  '/business/goods': 'goods:view',
  // 2026-10-14（v1.8.29）：category 与商品管理同权——后端 /category/** 本版才纳入
  // RBAC 白名单（此前任意登录用户可增删改分类），权限码由
  // mysql/update_v1829_category_rbac.sql 补齐（rid 1/4/8/11），与 goods 口径一致。
  '/business/category': 'category:view',
  // 2026-10-14（v1.8.29）：以下业务流页面此前在此表中全部缺失——后端早已纳入
  // PERMISSIONED_ENTITIES 并对无权限角色返回"权限不足"，前端却放行，表现为
  // "菜单点得进、列表一片空白"。现与后端对齐（授权口径见各实体迁移脚本）：
  //   customer:view → rid 1/11；inport/outport:view → 仅 rid 8；
  //   outbound/outboundReturn:view → rid 1/4/8；report:view → 仅 rid 8。
  '/business/customer': 'customer:view',
  '/business/inport': 'inport:view',
  '/business/outbound': 'outbound:view',
  '/business/outport': 'outport:view',
  '/business/outboundReturn': 'outboundReturn:view',
  // 报表管理及 8 个分析页全部复用 report:view（后端 ReportController 位于 /report/**）。
  '/business/report': 'report:view',
  '/business/inport-analysis': 'report:view',
  '/business/goods-analysis': 'report:view',
  '/business/profit-analysis': 'report:view',
  '/business/purchase-summary': 'report:view',
  '/business/stockout-summary': 'report:view',
  '/business/monthly-summary': 'report:view',
  '/business/unified-query': 'report:view',
  '/business/inventory-report': 'report:view',
  '/business/requisition/apply': 'requisition:apply',
  '/business/requisition/todo': 'requisition:confirm',
  '/business/transfer': 'transfer:view',
  '/business/stocktaking': 'stocktaking:view',
  // v1.8.6：'/business/monthly-stocktake': 'monthlyStocktake:view' 已随模块下线移除。
  // 2026-10-08（v1.8.4 / P3-8）: 库存快照页此前整条链路 fail-open ——
  // 后端 /inventorySnapshot/** 未纳入白名单（任意登录用户可调 generateSnapshot 写库），
  // 前端这里也没有条目。现前后端同时收口：路由要 view，页内按钮分别要 create / export。
  // v1.8.21：页面升级为「月末库存快照」管理页，路由改为 /business/month-end-snapshot；
  //   删除动作要 inventorySnapshot:delete（权限码 286，仅管理员角色）。
  '/business/month-end-snapshot': 'inventorySnapshot:view'
  // 说明：v1.7.0 曾在此登记 '/business/stock-batch': 'stockBatch:view'；
  // 该页面已于 v1.8.0 随 FIFO 分批出库一起移除（菜单权限见 mysql/update_v176_remove_fifo.sql）。
}

router.beforeEach(async (to, _from, next) => {
  NProgress.start()
  document.title = ((to.meta.title as string) || '备品备件库存管理系统') + ' - 备品备件库存管理系统'

  if (to.path === '/login') {
    next()
    return
  }

  const authStore = useAuthStore()

  // 未登录或会话过期时尝试拉取当前用户，确保权限已加载
  if (!authStore.isLoggedIn) {
    try {
      await authStore.fetchCurrentUser()
    } catch (e) {
      console.warn('路由守卫认证失败(未登录跳转登录页):', e)
      next('/login')
      return
    }
  }

  // 路由级接口权限校验
  const required = ROUTE_PERMISSION[to.path]
  if (required) {
    const { hasPermission } = usePermission()
    if (!hasPermission(required)) {
      ElMessage.warning('权限不足，无法访问该页面')
      next('/dashboard')
      return
    }
  }

  next()
})

router.afterEach(() => {
  NProgress.done()
})

export default router
