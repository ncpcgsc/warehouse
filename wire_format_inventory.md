# 响应体 wire format 清单（自动生成，勿手工编辑）

> 由 `tools/verify_wire_format.py --write-inventory` 从 Controller 源码解析生成。
> 登记基线见 `tools/wire_format_manifest.md`；新增端点须登记且 era=new 时必须是 code 信封。

- 映射方法总数：**170**
- code 信封（ResultObj / DataGridView / BatchSaveResult）：**135**
- 裸 JSON / DTO / void：**35**

## 返回类型分布

| 返回类型 | 数量 | 形态 |
|---|---:|---|
| `ResultObj` | 84 | enveloped |
| `DataGridView` | 49 | enveloped |
| `Map<String, Object>` | 12 | plain |
| `void` | 11 | plain |
| `ValueResult<Integer>` | 4 | plain |
| `ValueResult<Boolean>` | 3 | plain |
| `BatchSaveResult` | 2 | enveloped |
| `ResponseEntity<Object>` | 1 | plain |
| `UploadResult` | 1 | plain |
| `ExistsResult` | 1 | plain |
| `ValueResult<String>` | 1 | plain |
| `User` | 1 | plain |

## 裸 JSON / DTO 端点（渐进迁移候选，本轮不改契约）

| Controller | 方法 | 返回类型 |
|---|---|---|
| `DeptController.java` | `checkDeptHasChildrenNode` | `ValueResult<Boolean>` |
| `DeptController.java` | `loadDeptMaxOrderNum` | `ValueResult<Integer>` |
| `FileController.java` | `showImageByPath` | `ResponseEntity<Object>` |
| `FileController.java` | `uploadFile` | `UploadResult` |
| `GoodsController.java` | `checkProductCode` | `ExistsResult` |
| `GoodsController.java` | `exportGoodsTemplate` | `void` |
| `GoodsController.java` | `loadDashboardStats` | `Map<String, Object>` |
| `InportController.java` | `exportInport` | `void` |
| `InportController.java` | `exportInportTemplate` | `void` |
| `InportController.java` | `importInport` | `Map<String, Object>` |
| `InventorySnapshotController.java` | `exportSnapshot` | `void` |
| `LoginController.java` | `currentUser` | `Map<String, Object>` |
| `MenuController.java` | `checkMenuHasChildrenNode` | `ValueResult<Boolean>` |
| `MenuController.java` | `loadMenuMaxOrderNum` | `ValueResult<Integer>` |
| `OutboundController.java` | `exportSales` | `void` |
| `OutboundController.java` | `exportSalesTemplate` | `void` |
| `OutboundController.java` | `importSales` | `Map<String, Object>` |
| `PermissionController.java` | `checkPermissionHasChildrenNode` | `ValueResult<Boolean>` |
| `PermissionController.java` | `loadPermissionMaxOrderNum` | `ValueResult<Integer>` |
| `ProviderController.java` | `exportProviderTemplate` | `void` |
| `ReportController.java` | `deptOutboundSummary` | `Map<String, Object>` |
| `ReportController.java` | `exportDeptOutboundSummary` | `void` |
| `ReportController.java` | `exportInventoryReport` | `void` |
| `ReportController.java` | `exportMonthlySummary` | `void` |
| `ReportController.java` | `exportProviderPurchaseSummary` | `void` |
| `ReportController.java` | `inportAnalysis` | `Map<String, Object>` |
| `ReportController.java` | `monthlySummary` | `Map<String, Object>` |
| `ReportController.java` | `outboundAnalysis` | `Map<String, Object>` |
| `ReportController.java` | `profitAnalysis` | `Map<String, Object>` |
| `ReportController.java` | `providerPurchaseSummary` | `Map<String, Object>` |
| `ReportController.java` | `unifiedQuery` | `Map<String, Object>` |
| `RequisitionController.java` | `loadItemsBatch` | `Map<String, Object>` |
| `UserController.java` | `changeChineseToPinyin` | `ValueResult<String>` |
| `UserController.java` | `getNowUser` | `User` |
| `UserController.java` | `loadUserMaxOrderNum` | `ValueResult<Integer>` |
