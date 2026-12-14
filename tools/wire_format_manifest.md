# 响应体 wire format 登记表（v1.8.83-fix / R2-2 基线）

> 唯一登记处，由 `tools/verify_wire_format.py` 双向校验；格式：
> `Controller 文件名|方法名|返回类型|era`
> era=legacy：本轮基线已存在，允许保持当前形态，按模块渐进迁移；
> era=new：此后新增的端点，**返回类型必须带 code 信封**（ResultObj / DataGridView /
> BatchSaveResult），否则门禁 FAIL —— 这就是「新接口统一 JSON」的强制点。
>
> ★ 本表刻意不改动任何现有接口契约：前端 `request.ts` 仍同时支持信封与裸 JSON。
> ★ 升级 pom 版本或新增端点时，同步在此登记；改返回类型同样要改本表。
> ★ 解析口径：类内 `@*Mapping` 后紧跟的 `public <返回类型> <方法名>(`；
>   本轮解析 170 个方法（另有 29 个注解因跨行/多注解形态未被正则覆盖，
>   属已知扫描边界，登记在 wire_format_inventory.md，后续可补解析规则）。

CategoryController.java|addCategory|ResultObj|legacy
CategoryController.java|deleteCategory|ResultObj|legacy
CategoryController.java|loadAllCategory|DataGridView|legacy
CategoryController.java|loadAllCategoryForSelect|DataGridView|legacy
CategoryController.java|updateCategory|ResultObj|legacy
CustomerController.java|addCustomer|ResultObj|legacy
CustomerController.java|deleteCustomer|ResultObj|legacy
CustomerController.java|loadAllCustomer|DataGridView|legacy
CustomerController.java|loadAllCustomerForSelect|DataGridView|legacy
CustomerController.java|updateCustomer|ResultObj|legacy
DataBackupController.java|list|DataGridView|legacy
DataBackupController.java|restore|ResultObj|legacy
DataBackupController.java|restoreExecute|ResultObj|legacy
DataBackupController.java|restorePlan|ResultObj|legacy
DataBackupController.java|snapshotDelete|ResultObj|legacy
DataBackupController.java|snapshots|ResultObj|legacy
DataExcelController.java|export|ResultObj|legacy
DataExcelController.java|importData|ResultObj|legacy
DataExcelController.java|importPlan|ResultObj|legacy
DataExcelController.java|verify|ResultObj|legacy
DataPurgeController.java|config|ResultObj|legacy
DataPurgeController.java|execute|ResultObj|legacy
DataPurgeController.java|plan|ResultObj|legacy
DeptController.java|addDept|ResultObj|legacy
DeptController.java|checkDeptHasChildrenNode|ValueResult<Boolean>|legacy
DeptController.java|deleteDept|ResultObj|legacy
DeptController.java|loadAllDept|DataGridView|legacy
DeptController.java|loadDeptMaxOrderNum|ValueResult<Integer>|legacy
DeptController.java|loadManagerLeftTreeJson|DataGridView|legacy
DeptController.java|updateDept|ResultObj|legacy
FileController.java|parseExcel|DataGridView|legacy
FileController.java|showImageByPath|ResponseEntity<Object>|legacy
FileController.java|uploadFile|UploadResult|legacy
GoodsController.java|addGoods|ResultObj|legacy
GoodsController.java|checkProductCode|ExistsResult|legacy
GoodsController.java|deleteGoods|ResultObj|legacy
GoodsController.java|exportGoodsTemplate|void|legacy
GoodsController.java|importGoods|ResultObj|legacy
GoodsController.java|loadAllGoods|DataGridView|legacy
GoodsController.java|loadAllGoodsForSelect|DataGridView|legacy
GoodsController.java|loadAllWarningGoods|DataGridView|legacy
GoodsController.java|loadCurrentStockForOutbound|DataGridView|legacy
GoodsController.java|loadDashboardStats|Map<String, Object>|legacy
GoodsController.java|loadGoodsByProviderId|DataGridView|legacy
GoodsController.java|loadRecentOperations|DataGridView|legacy
GoodsController.java|updateGoods|ResultObj|legacy
GoodsController.java|updateGoodsAvailable|ResultObj|legacy
InportController.java|addInport|ResultObj|legacy
InportController.java|addInportBatch|BatchSaveResult|legacy
InportController.java|deleteInport|ResultObj|legacy
InportController.java|exportInport|void|legacy
InportController.java|exportInportTemplate|void|legacy
InportController.java|importInport|Map<String, Object>|legacy
InportController.java|loadAllInport|DataGridView|legacy
InportController.java|loadInportBatch|DataGridView|legacy
InportController.java|updateInport|ResultObj|legacy
InventorySnapshotController.java|deleteSnapshot|ResultObj|legacy
InventorySnapshotController.java|exportSnapshot|void|legacy
InventorySnapshotController.java|generateSnapshot|ResultObj|legacy
InventorySnapshotController.java|loadAll|DataGridView|legacy
InventorySnapshotController.java|loadAllDates|DataGridView|legacy
InventorySnapshotController.java|loadMonths|DataGridView|legacy
LedgerPrecheckController.java|precheck|ResultObj|legacy
LoginController.java|currentUser|Map<String, Object>|legacy
LoginController.java|login|ResultObj|legacy
LoginController.java|logout|ResultObj|legacy
LoginfoController.java|batchDeleteLoginfo|ResultObj|legacy
LoginfoController.java|deleteLoginfo|ResultObj|legacy
LoginfoController.java|loadAllLoginfo|DataGridView|legacy
MenuController.java|addMenu|ResultObj|legacy
MenuController.java|checkMenuHasChildrenNode|ValueResult<Boolean>|legacy
MenuController.java|deleteMenu|ResultObj|legacy
MenuController.java|loadAllMenu|DataGridView|legacy
MenuController.java|loadIndexLeftMenuJson|DataGridView|legacy
MenuController.java|loadMenuManagerLeftTreeJson|DataGridView|legacy
MenuController.java|loadMenuMaxOrderNum|ValueResult<Integer>|legacy
MenuController.java|updateMenu|ResultObj|legacy
NoticeController.java|addNotice|ResultObj|legacy
NoticeController.java|batchDeleteNotice|ResultObj|legacy
NoticeController.java|deleteNotice|ResultObj|legacy
NoticeController.java|loadAllNotice|DataGridView|legacy
NoticeController.java|loadNoticeById|DataGridView|legacy
NoticeController.java|updateNotice|ResultObj|legacy
OperationLogController.java|loadAllOperationLog|DataGridView|legacy
OutboundController.java|addOutboundBatch|BatchSaveResult|legacy
OutboundController.java|addSales|ResultObj|legacy
OutboundController.java|deleteSales|ResultObj|legacy
OutboundController.java|exportSales|void|legacy
OutboundController.java|exportSalesTemplate|void|legacy
OutboundController.java|importSales|Map<String, Object>|legacy
OutboundController.java|loadAllOutbound|DataGridView|legacy
OutboundController.java|loadOutboundBatch|DataGridView|legacy
OutboundController.java|updateSales|ResultObj|legacy
OutboundReturnController.java|addOutboundReturn|ResultObj|legacy
OutboundReturnController.java|cancelOutboundReturn|ResultObj|legacy
OutboundReturnController.java|loadAllOutboundReturn|DataGridView|legacy
OutportController.java|addOutport|ResultObj|legacy
OutportController.java|cancelOutport|ResultObj|legacy
OutportController.java|loadAllOuport|DataGridView|legacy
PermissionController.java|addPermission|ResultObj|legacy
PermissionController.java|checkPermissionHasChildrenNode|ValueResult<Boolean>|legacy
PermissionController.java|deletePermission|ResultObj|legacy
PermissionController.java|loadAllPermission|DataGridView|legacy
PermissionController.java|loadPermissionManagerLeftTreeJson|DataGridView|legacy
PermissionController.java|loadPermissionMaxOrderNum|ValueResult<Integer>|legacy
PermissionController.java|updatePermission|ResultObj|legacy
ProviderController.java|addProvider|ResultObj|legacy
ProviderController.java|deleteProvider|ResultObj|legacy
ProviderController.java|exportProviderTemplate|void|legacy
ProviderController.java|importProvider|ResultObj|legacy
ProviderController.java|loadAllProvider|DataGridView|legacy
ProviderController.java|loadAllProviderForSelect|DataGridView|legacy
ProviderController.java|updateProvider|ResultObj|legacy
ReportController.java|deptOutboundSummary|Map<String, Object>|legacy
ReportController.java|exportDeptOutboundSummary|void|legacy
ReportController.java|exportInventoryReport|void|legacy
ReportController.java|exportMonthlySummary|void|legacy
ReportController.java|exportProviderPurchaseSummary|void|legacy
ReportController.java|inportAnalysis|Map<String, Object>|legacy
ReportController.java|inportGoodsAnalysis|DataGridView|legacy
ReportController.java|inventoryReport|DataGridView|legacy
ReportController.java|monthlySummary|Map<String, Object>|legacy
ReportController.java|outboundAnalysis|Map<String, Object>|legacy
ReportController.java|outboundGoodsAnalysis|DataGridView|legacy
ReportController.java|profitAnalysis|Map<String, Object>|legacy
ReportController.java|providerPurchaseSummary|Map<String, Object>|legacy
ReportController.java|unifiedQuery|Map<String, Object>|legacy
RequisitionController.java|addRequisition|ResultObj|legacy
RequisitionController.java|confirmRequisition|ResultObj|legacy
RequisitionController.java|deleteRequisition|ResultObj|legacy
RequisitionController.java|loadAllRequisition|DataGridView|legacy
RequisitionController.java|loadItemsBatch|Map<String, Object>|legacy
RequisitionController.java|loadRequisitionItems|DataGridView|legacy
RequisitionController.java|rejectRequisition|ResultObj|legacy
RoleController.java|addRole|ResultObj|legacy
RoleController.java|deleteRole|ResultObj|legacy
RoleController.java|initPermissionByRoleId|DataGridView|legacy
RoleController.java|loadAllRole|DataGridView|legacy
RoleController.java|saveRolePermission|ResultObj|legacy
RoleController.java|updateRole|ResultObj|legacy
StocktakingController.java|addStocktaking|ResultObj|legacy
StocktakingController.java|auditStocktaking|ResultObj|legacy
StocktakingController.java|deleteStocktaking|ResultObj|legacy
StocktakingController.java|loadAllStocktaking|DataGridView|legacy
StocktakingController.java|loadStocktakingItems|DataGridView|legacy
StocktakingController.java|submitStocktaking|ResultObj|legacy
StocktakingController.java|updateRealNumber|ResultObj|legacy
StocktakingController.java|updateRealNumberByBook|ResultObj|legacy
StocktakingController.java|voidStocktaking|ResultObj|legacy
TransferController.java|addTransfer|ResultObj|legacy
TransferController.java|deleteTransfer|ResultObj|legacy
TransferController.java|executeTransfer|ResultObj|legacy
TransferController.java|loadAllTransfer|DataGridView|legacy
TransferController.java|loadTransferItems|DataGridView|legacy
TransferController.java|rejectTransfer|ResultObj|legacy
UserController.java|addUser|ResultObj|legacy
UserController.java|changeChineseToPinyin|ValueResult<String>|legacy
UserController.java|changePassword|ResultObj|legacy
UserController.java|deleteUser|ResultObj|legacy
UserController.java|getNowUser|User|legacy
UserController.java|initRoleByUserId|DataGridView|legacy
UserController.java|loadAllUser|DataGridView|legacy
UserController.java|loadUserById|DataGridView|legacy
UserController.java|loadUserMaxOrderNum|ValueResult<Integer>|legacy
UserController.java|loadUsersByDeptIp|DataGridView|legacy
UserController.java|queryMgrByUserId|ResultObj|legacy
UserController.java|resetPwd|ResultObj|legacy
UserController.java|saveUserRole|ResultObj|legacy
UserController.java|updateUser|ResultObj|legacy
UserController.java|updateUserInfo|ResultObj|legacy
