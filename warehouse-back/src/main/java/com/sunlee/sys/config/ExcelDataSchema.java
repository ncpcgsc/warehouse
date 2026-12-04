package com.sunlee.sys.config;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Excel 备份 / 导入的<b>集中配置区</b>：sheet 名、目标表、列与字段的一一对应关系。
 *
 * <p>设计意图（与 {@code purge_all_data.py} 的 CONFIG 区一致）：所有"路径 / 文件名 /
 * 表头列名 / 行数上限"都收在本类，业务代码只引用常量，不散落魔法值，便于后续按需修改。
 *
 * <p><b>对称性约定</b>：导出（备份）与导入使用同一份列定义，
 * 因此导出的备份文件可以直接再导入回系统（备份↔导入闭环）。
 *
 * <p><b>列匹配口径</b>：导入时按"表头列名"定位列，与列顺序无关；
 * 必需列缺失即报错并列出缺失列名，多余列（如源文件里的"列1"）忽略但会在结果中提示。
 */
public final class ExcelDataSchema {

    private ExcelDataSchema() {}

    /** 列类型：决定解析方式（日期同时兼容 Excel 日期单元格与 "2026-01-01" 文本）。 */
    public enum ColType { TEXT, INT, DECIMAL, DATE }

    /** 单列定义。 */
    public static final class Col {
        /** Excel 表头列名（导入按此名定位列） */
        public final String excel;
        /**
         * 导出取数键：必须与 {@code DataExcelService#querySheetData} 返回 Map 的键<b>逐字一致</b>
         * （v1.8.23 修复：此处曾写成 "providerid(名称反查)" 这类带注释的文档名，导致导出该列为空）。
         * 导入侧不读本字段（导入按 {@link #excel} 列名定位）。
         */
        public final String db;
        /** 语义注释（仅文档用途，不参与逻辑） */
        public final String note;
        public final ColType type;
        /** 是否必需：缺失即中止导入 */
        public final boolean required;

        Col(String excel, String db, ColType type, boolean required) {
            this(excel, db, null, type, required);
        }

        Col(String excel, String db, String note, ColType type, boolean required) {
            this.excel = excel;
            this.db = db;
            this.note = note;
            this.type = type;
            this.required = required;
        }
    }

    /** 单个 sheet 的定义。 */
    public static final class SheetDef {
        /** Excel sheet 名 */
        public final String sheet;
        /** 目标表名 */
        public final String table;
        /** 列定义（顺序即导出时的列顺序） */
        public final List<Col> cols;
        /** 该 sheet 的标题行文案（导出时写入第 1 行；导入时忽略） */
        public final String title;

        SheetDef(String sheet, String table, String title, Col... cols) {
            this.sheet = sheet;
            this.table = table;
            this.title = title;
            this.cols = Collections.unmodifiableList(Arrays.asList(cols));
        }

        /** 必需列名列表（表头校验用） */
        public List<String> requiredExcelNames() {
            return cols.stream().filter(c -> c.required).map(c -> c.excel).toList();
        }
    }

    // ------------------------------------------------------------------
    // 路径 / 文件配置（集中修改入口）
    // ------------------------------------------------------------------

    /** 备份输出目录（不存在时自动创建） */
    public static final String BACKUP_DIR = "D:\\Dwarehouse";
    /** 备份文件名前缀 → 实际文件：出入库管理系统-备份20261013.xlsx */
    public static final String BACKUP_PREFIX = "出入库管理系统-备份";
    /** 备份文件名中的日期格式 */
    public static final String BACKUP_DATE_PATTERN = "yyyyMMdd";

    /** 导入源文件（需求指定路径） */
    public static final String IMPORT_FILE = "D:\\Dwarehouse\\出入库管理系统2026.xlsx";
    /**
     * 导入容错匹配前缀：现场实测该文件真实名为「出入库管理系统2026 .xlsx」（扩展名前有一个空格），
     * 与需求写的路径不一致。故在精确路径不存在时，按此前缀 + *.xlsx 做一次容错匹配，
     * 命中则在返回信息中明确告知实际使用的文件，避免"静默用错文件"。
     */
    public static final String IMPORT_FUZZY_PREFIX = "出入库管理系统2026";

    /** 单 sheet 数据行上限（防止超大文件拖死事务） */
    public static final int MAX_ROWS_PER_SHEET = 20000;
    /** 表头扫描范围：在前 N 行内定位表头（源文件表头在第 1~3 行不等） */
    public static final int HEADER_SCAN_ROWS = 5;

    /** 中心仓编码：净额重算时，未指定部门的库存统一记入中心仓 */
    public static final int CENTER_CUSTOMER_ID = 999999;

    // ------------------------------------------------------------------
    // sheet ↔ 表 ↔ 列 映射
    // ------------------------------------------------------------------

    /** 产品信息 → bus_goods */
    public static final SheetDef SHEET_GOODS = new SheetDef(
            "产品信息", "bus_goods", "产品信息表",
            new Col("产品编码", "productcode", ColType.TEXT, true),
            new Col("产品名称", "goodsname", ColType.TEXT, true),
            new Col("规格型号", "size", ColType.TEXT, false),
            new Col("单位", "goodspackage", ColType.TEXT, false),
            new Col("存放位置", "stocklocation", ColType.TEXT, false),
            new Col("最低库存", "dangernum", ColType.INT, false),
            // 自增编号列：导出时展示 id 供人工核对；导入时不读（id 由数据库自增分配）
            new Col("编号", "id", ColType.INT, false));

    /** 供应商信息 → bus_provider */
    public static final SheetDef SHEET_PROVIDER = new SheetDef(
            "供应商信息", "bus_provider", "供应商信息表",
            new Col("供应商名称", "providername", ColType.TEXT, true),
            new Col("联系人", "connectionperson", ColType.TEXT, false),
            new Col("联系电话", "phone", ColType.TEXT, false),
            new Col("地址", "address", ColType.TEXT, false));

    /** 部门信息 → bus_customer */
    public static final SheetDef SHEET_CUSTOMER = new SheetDef(
            "部门信息", "bus_customer", "部门信息表",
            new Col("车间部门", "customername", ColType.TEXT, true),
            new Col("联系人", "connectionperson", ColType.TEXT, false),
            new Col("联系电话", "phone", ColType.TEXT, false),
            new Col("地址", "address", ColType.TEXT, false));

    /** 入库明细 → bus_inport（供应商/产品列导出名称，导入时按名称/编码反查 id） */
    public static final SheetDef SHEET_INPORT = new SheetDef(
            "入库明细", "bus_inport", "入库明细表",
            new Col("入库单号", "id", ColType.TEXT, true),
            new Col("入库日期", "inporttime", ColType.DATE, true),
            // v1.8.39：月份列（yyyyMM，如 202604）。导入时显式值优先，空则按入库日期推导。
            new Col("月份", "month", ColType.TEXT, false),
            new Col("仓管", "operateperson", ColType.TEXT, false),
            new Col("供应商", "providername", "名称反查 providerid；可空（bus_inport.providerid 可空）", ColType.TEXT, false),
            new Col("产品编码", "productcode", "编码反查 goodsid", ColType.TEXT, true),
            new Col("名称", "goodsname", "冗余展示列，导入不读", ColType.TEXT, false),
            new Col("规格型号", "size", "冗余展示列，导入不读", ColType.TEXT, false),
            new Col("单位", "goodspackage", "冗余展示列，导入不读", ColType.TEXT, false),
            new Col("数量", "number", ColType.DECIMAL, true),
            new Col("单价", "inportprice", ColType.DECIMAL, false),
            new Col("金额", "amount", "number × inportprice，冗余展示列，导入不读", ColType.DECIMAL, false));

    /** 出库明细 → bus_sales（车间部门导出 deptname：优先 deptid 关联名，回落 customerid 关联名） */
    public static final SheetDef SHEET_SALES = new SheetDef(
            "出库明细", "bus_sales", "出库明细表",
            new Col("出库单号", "id", ColType.TEXT, true),
            new Col("出库日期", "salestime", ColType.DATE, true),
            // v1.8.39：月份列（yyyyMM，如 202604）。导入时显式值优先，空则按出库日期推导。
            new Col("月份", "month", ColType.TEXT, false),
            new Col("仓管", "operateperson", ColType.TEXT, false),
            new Col("车间部门", "deptname", "名称反查 customerid；可空", ColType.TEXT, false),
            new Col("产品编码", "productcode", "编码反查 goodsid", ColType.TEXT, true),
            new Col("名称", "goodsname", "冗余展示列，导入不读", ColType.TEXT, false),
            new Col("规格型号", "size", "冗余展示列，导入不读", ColType.TEXT, false),
            new Col("单位", "goodspackage", "冗余展示列，导入不读", ColType.TEXT, false),
            new Col("数量", "number", ColType.DECIMAL, true),
            new Col("单价", "saleprice", ColType.DECIMAL, false),
            new Col("金额", "amount", "number × saleprice，冗余展示列，导入不读", ColType.DECIMAL, false));

    /** 全部 sheet 定义（导入顺序即此顺序：先主数据，后单据） */
    public static final List<SheetDef> ALL_SHEETS = Collections.unmodifiableList(Arrays.asList(
            SHEET_GOODS, SHEET_PROVIDER, SHEET_CUSTOMER, SHEET_INPORT, SHEET_SALES));

    /**
     * 「清空数据」范围（v1.8.24）：表名 → 中文名，保序即页面展示顺序。
     *
     * <p>与 {@link #PURGE_TABLES}（覆盖导入的清空范围）<b>刻意保持同一份清单</b>：
     * 清空后可通过「导入数据」原样还原，两个操作互为逆操作，不会出现
     * "清空清掉了某张表、导入又不重建它"的缺口。
     *
     * <p><b>不在此清单内的表</b>（需明确知晓）：
     * <ul>
     *   <li>{@code bus_inventory_snapshot}（月末库存快照）—— 历史留档，凭证语义，不随业务数据清零；</li>
     *   <li>{@code bus_monthly_stocktake(_item)}（月度盘存，v1.8.6 已下线）—— 同上；</li>
     *   <li>{@code bus_salesback / bus_stocktaking / bus_transfer / bus_requisition / bus_category}
     *       —— 本次按用户确认的范围（交易+主数据）不含，属"全部业务单据"扩展范围；</li>
     *   <li>{@code sys_*}（用户/角色/权限/菜单/日志）—— 系统配置，绝不清空。</li>
     * </ul>
     */
    public static final LinkedHashMap<String, String> PURGE_SCOPE = new LinkedHashMap<String, String>() {{
        put("bus_sales", "出库明细");
        put("bus_inport", "入库明细");
        put("bus_stock", "部门结存");
        put("bus_stock_flow", "库存流水");
        put("bus_goods", "产品信息");
        put("bus_provider", "供应商信息");
        put("bus_customer", "部门信息");
    }};

    /** 清空范围说明（页面注意事项展示，避免"我以为清的是全部"的误解） */
    public static final String PURGE_SCOPE_NOTE =
            "本次清空范围为「交易数据 + 主数据」共 " + PURGE_SCOPE.size() + " 张表；"
                    + "月末库存快照等历史留档与 sys_* 系统配置不在清空范围内。";

    /** 覆盖导入前需要清空的表（含外键子表，按"先子后父"语义由 Service 统一关闭外键检查后处理） */
    public static final List<String> PURGE_TABLES =
            Collections.unmodifiableList(new java.util.ArrayList<>(PURGE_SCOPE.keySet()));

    /**
     * 「清空数据」五类清除目标（v1.8.41）：target key → 中文名，保序即页面勾选顺序。
     *
     * <p>把原「一次性全量清空 7 张表」细化为「可单独/多选清除五类」，key 为对外契约
     * （前端多选后拼成逗号分隔串传给 {@code /sys/purge/execute}）。
     *
     * <p><b>联动语义（方案 A，用户已确认）</b>：入库明细与出库明细<b>联动</b>——
     * 勾选任一即清空全部交易单据（{@code bus_inport}+{@code bus_sales}）并连带清空
     * 部门结存（{@code bus_stock}）、库存流水（{@code bus_stock_flow}）、商品数量归零
     * （{@code bus_goods.number=0}）——因为「只清入库留出库」会留下引用已清零商品的悬空单据。
     */
    public static final LinkedHashMap<String, String> PURGE_TARGETS = new LinkedHashMap<String, String>() {{
        put("inport", "入库明细");
        put("sales", "出库明细");
        put("goods", "产品信息");
        put("provider", "供应商信息");
        put("customer", "部门信息");
    }};

    /** 交易联动表（v1.8.41）：勾选「入库明细」或「出库明细」任一项即整体清空的表集合 */
    public static final List<String> PURGE_TRADE_TABLES =
            Collections.unmodifiableList(Arrays.asList("bus_inport", "bus_sales", "bus_stock", "bus_stock_flow"));

    /** 主数据清除目标 → 目标表（v1.8.41）：清除前须过引用守卫（见 DataPurgeService） */
    public static final Map<String, String> PURGE_MASTER_TABLE = Collections.unmodifiableMap(
            new LinkedHashMap<String, String>() {{
                put("goods", "bus_goods");
                put("provider", "bus_provider");
                put("customer", "bus_customer");
            }});

    /**
     * 「从快照恢复」的内容预检表清单（v1.8.26）：SQL 快照 → 关键表中文名。
     *
     * <p>用途：页面在列出 backup/*.sql 时，把这几张表的行数与"当前库行数"并排展示，
     * 让操作者在下手前就能看到「恢复到这份快照，产品会从 2775 变成 2」这类事实 ——
     * 现场备份目录里混着测试态小快照，误点一次就是生产事故。
     *
     * <p>只选 4 张最能表征数据规模的表：产品（主数据基数）、入库/出库（单据规模）、
     * 部门结存（账本规模）。全部 7 张表都列会稀释信号。
     */
    public static final LinkedHashMap<String, String> PRECHECK_TABLES = new LinkedHashMap<String, String>() {{
        put("bus_goods", "产品");
        put("bus_inport", "入库");
        put("bus_sales", "出库");
        put("bus_stock", "结存");
    }};

    /** sheet 名 → 定义（导入时按 sheet 名查找） */
    public static final Map<String, SheetDef> BY_SHEET;
    static {
        Map<String, SheetDef> m = new LinkedHashMap<>();
        for (SheetDef d : ALL_SHEETS) {
            m.put(d.sheet, d);
        }
        BY_SHEET = Collections.unmodifiableMap(m);
    }
}
