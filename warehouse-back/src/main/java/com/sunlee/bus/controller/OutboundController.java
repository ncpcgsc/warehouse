package com.sunlee.bus.controller;

import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.common.CollectUtils;
import com.sunlee.sys.common.PaginationUtil;


import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.OperationLog;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.service.IOutboundService;
import com.sunlee.bus.support.ImportParseTemplate;
import com.sunlee.bus.support.NameFillSupport;
import com.sunlee.bus.support.OutboundImportSupport;
import com.sunlee.bus.vo.OutboundVo;
import com.sunlee.bus.vo.OutboundBatchVo;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.BatchSaveResult;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ExcelUtils;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import cn.hutool.poi.excel.ExcelUtil;
import cn.hutool.poi.excel.ExcelWriter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * <p>
 * InnoDB free: 9216 kB 前端控制器
 * </p>
 *
 * @author sunlee
 * @since 2026-04-20
 */
@RestController
@RequestMapping("/outbound")
@Slf4j
public class OutboundController {

    @Autowired
    private IOutboundService outboundService;

    @Autowired
    private ICustomerService customerService;

    @Autowired
    private IGoodsService goodsService;

    /** v1.8.60 / PRICE-01：默认单价唯一解析入口。 */
    @Autowired
    private com.sunlee.bus.support.PriceResolver priceResolver;

    @Autowired
    private IOperationLogService operationLogService;

    /** v1.8.42 L1：出库 Excel 导入解析/校验逻辑抽到 OutboundImportSupport（Controller 只做入参解析与响应包裹） */
    @Autowired
    private OutboundImportSupport outboundImportSupport;

    @Autowired
    private NameFillSupport nameFillSupport;

    /**
     * 查询所有商品出库信息
     * @param outboundVo
     * @return
     */
    @RequestMapping("loadAllOutbound")
    public DataGridView loadAllOutbound(OutboundVo outboundVo){
        // v1.8.32 P2-3：limit<=0 在 MP 语义是「全表」，攻击者传 0/-1 即可拉爆；
        // 页号兜底为 1，每页上限 500（与 StocktakingServiceImpl 对齐）
        int safePage = PaginationUtil.safePage(outboundVo.getPage());
        long safeLimit = PaginationUtil.safeLimit(outboundVo.getLimit(), 10);
        // A-01 第二批：page/limit 夹紧仍留 Controller（输入边界），查询条件下沉 Service
        // 导出端点条件不同（无 deptid / 无 id 次级排序），仍保留原 QueryWrapper，不受本下沉影响。
        IPage<Outbound> page1 = outboundService.pageByCondition(safePage, safeLimit, outboundVo);
        List<Outbound> records = page1.getRecords();
        if (!records.isEmpty()) {
            // 客户与发货仓位同属 bus_customer（同一张表），合并两个字段做一次预取，
            // 避免为 deptname 再查一轮库；Stream.of 允许 null 元素，由后续 filter 统一剔除
            Set<Integer> customerIds = records.stream()
                    .flatMap(r -> java.util.stream.Stream.of(r.getCustomerid(), r.getDeptid()))
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            Map<Integer, String> customerMap = nameFillSupport.customerNameMap(customerIds);
            Map<Integer, Goods> goodsMap = nameFillSupport.goodsMap(NameFillSupport.collectIds(records, Outbound::getGoodsid));
            NameFillSupport.apply(records, customerMap, Outbound::getCustomerid, Outbound::setCustomername);
            // 发货仓位名称（总库 999999 亦在 bus_customer 内，直接命中；为 null 表示自动分配）
            NameFillSupport.apply(records, customerMap, Outbound::getDeptid, Outbound::setDeptname);
            NameFillSupport.applyGoodsDetail(records, goodsMap, Outbound::getGoodsid, Outbound::setGoodsname, Outbound::setSize);
        }
        return new DataGridView(page1.getTotal(),page1.getRecords());
    }

    /**
     * 添加商品出库信息
     * @param outboundVo
     * @return
     */
    @PostMapping("addOutbound")
    public ResultObj addSales(@RequestBody OutboundVo outboundVo){
        //获得当前系统用户
        User user = WebUtils.currentUserOrNull();
        if (user == null) {
            return new ResultObj(Constast.ERROR, "用户未登录或会话已失效");
        }
        //出库价格等于入库价格（备品备件成本价）
        Goods goods = goodsService.getById(outboundVo.getGoodsid());
        if (goods == null) {
            throw new BusinessException("备品备件不存在");
        }
        //设置操作人
        outboundVo.setOperateperson(user.getName());
        // v1.8.1：与 addInport 同款修复——未传日期才用服务器时间兜底，
        // 否则历史出库补录会全部落进当前月份，污染出库/利润报表的归期。
        if (outboundVo.getSalestime() == null) {
            outboundVo.setSalestime(new Date());
        }
        // v1.8.1：售出价改为"未传才用默认价兜底"，不覆盖调用方传入的实际售价。
        // v1.8.58：档案价在覆盖导入后全为 NULL，默认价改为有效入库单加权均价；
        // 无入库单时由 GoodsService 回落到商品档案价。
        if (outboundVo.getSaleprice() == null) {
            BigDecimal defaultPrice = defaultOutboundPrice(goods.getId());
            if (defaultPrice != null) {
                outboundVo.setSaleprice(defaultPrice);
            }
        }
        // 库存校验与扣减统一在 Service 内原子完成（避免 Controller 与 Service 双重扣减）
        outboundService.save(outboundVo);
        operationLogService.record("添加", "备品备件出库", "出库备件: " + goods.getGoodsname() + ", 数量: " + outboundVo.getNumber(), user.getName());
        return ResultObj.ADD_SUCCESS;
    }

    /** v1.8.58：单条出库/改单共用的默认价解析（加权平均入库价 → 商品档案价）。
     *  v1.8.60 / PRICE-01：统一改走 {@link PriceResolver}，与批量出库/领料/导入/库存报表同源。 */
    private BigDecimal defaultOutboundPrice(Integer goodsId) {
        return priceResolver.resolveOrNull(goodsId);
    }

    /**
     * v1.8.10 批量出库：同一领用部门一次性出库多种商品。
     *
     * <p>整单字段（领用部门/发货仓位/付款方式/出库时间/备注）+ 明细 1~100 行；
     * 服务层在同一事务内逐行复用既有 save 校验与 adjustStock 扣减，任一行失败整批回滚。
     * 权限沿用 outbound:create（"addOutboundBatch" 含 "add" 由通用关键词推导，无需新增权限码）。
     */
    @PostMapping("addOutboundBatch")
    public BatchSaveResult addOutboundBatch(@RequestBody OutboundBatchVo vo) {
        User user = WebUtils.currentUserOrNull();
        String operator = user != null ? user.getName() : "未知用户";
        int rows = vo.getItems() != null ? vo.getItems().size() : 0;
        String batchNo = outboundService.saveMultiGoodsOutbound(vo, operator);
        operationLogService.record("添加", "备品备件出库",
                "批量出库批次 " + batchNo + "（部门ID=" + vo.getCustomerid() + "，明细 " + rows + " 行）", operator);
        return new BatchSaveResult(200, "批量出库成功", batchNo, rows);
    }

    /**
     * v1.8.10 批量出库明细查询：按 batchno 取该批次全部出库行
     * （领用部门/发货仓位/商品名称回填），供批次汇总展示。
     */
    @RequestMapping("loadOutboundBatch")
    public DataGridView loadOutboundBatch(String batchno) {
        if (batchno == null || batchno.isBlank()) {
            return new DataGridView(0L, Collections.emptyList());
        }
        QueryWrapper<Outbound> qw = new QueryWrapper<>();
        qw.eq("batchno", batchno).orderByAsc("id");
        List<Outbound> list = outboundService.list(qw);
        if (!list.isEmpty()) {
            // 领用部门与发货仓位同属 bus_customer，合并预取一次
            Set<Integer> customerIds = list.stream()
                    .flatMap(r -> java.util.stream.Stream.of(r.getCustomerid(), r.getDeptid()))
                    .filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Integer, String> customerMap = nameFillSupport.customerNameMap(customerIds);
            Map<Integer, Goods> goodsMap = nameFillSupport.goodsMap(NameFillSupport.collectIds(list, Outbound::getGoodsid));
            NameFillSupport.apply(list, customerMap, Outbound::getCustomerid, Outbound::setCustomername);
            NameFillSupport.apply(list, customerMap, Outbound::getDeptid, Outbound::setDeptname);
            NameFillSupport.applyGoodsDetail(list, goodsMap, Outbound::getGoodsid, Outbound::setGoodsname, Outbound::setSize);
        }
        return new DataGridView((long) list.size(), list);
    }

    /**
     * 更新商品出库信息
     * @param outboundVo
     * @return
     */
    @PostMapping("updateOutbound")
    public ResultObj updateSales(@RequestBody OutboundVo outboundVo){
        // v1.8.5（QA 第三轮 F9）：与 addOutbound 对齐——未传才用默认价兜底。
        // v1.8.58：默认价改为加权平均入库价，避免档案价为 NULL 时改单把售价清空。
        if (outboundVo.getSaleprice() == null) {
            BigDecimal defaultPrice = defaultOutboundPrice(outboundVo.getGoodsid());
            if (defaultPrice != null) {
                outboundVo.setSaleprice(defaultPrice);
            }
        }
        outboundService.updateById(outboundVo);
        User user = WebUtils.currentUserOrNull();
        operationLogService.record("修改", "备品备件出库", "修改出库记录 ID=" + outboundVo.getId(), user != null ? user.getName() : "未知用户");
        return ResultObj.UPDATE_SUCCESS;
    }

    /**
     * 删除出库记录（级联删除相关退库记录）
     * @param id
     * @return
     */
    @PostMapping("deleteOutbound")
    public ResultObj deleteSales(String id){
        outboundService.deleteSales(id);
        User user = WebUtils.currentUserOrNull();
        operationLogService.record("删除", "备品备件出库", "删除出库记录 ID=" + id, user != null ? user.getName() : "未知用户");
        return ResultObj.DELETE_SUCCESS;
    }

    /**
     * 下载出库数据导入模板（Excel）
     */
    @RequestMapping("exportOutboundTemplate")
    public void exportSalesTemplate(HttpServletResponse response) throws IOException {
        ExcelUtils.setExcelResponseHeader(response, "出库数据导入模板");
        // try-with-resources：确保异常时也能关闭 writer，避免文件句柄与内存泄漏
        try (ExcelWriter writer = ExcelUtil.getWriter(true)) {
            // v1.8.33：末列「月份」为 yyyyMM（如 202604）。留空则按出库时间自动推导。
            // 导入会先清空该月份的全部历史出库单再写入，故月份列决定清空范围，填错即误删。
            writer.writeHeadRow(List.of("部门名称", "产品编码", "数量", "出库价", "付款方式", "出库时间", "备注", "月份"));
            writer.flush(response.getOutputStream());
        }
    }

    /**
     * 导出出库数据（按当前筛选条件），用于留档
     */
    @RequestMapping("exportOutbound")
    public void exportSales(OutboundVo outboundVo, HttpServletResponse response) throws IOException {
        QueryWrapper<Outbound> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq(outboundVo.getCustomerid() != null && outboundVo.getCustomerid() != 0, "customerid", outboundVo.getCustomerid());
        queryWrapper.eq(outboundVo.getGoodsid() != null && outboundVo.getGoodsid() != 0, "goodsid", outboundVo.getGoodsid());
        queryWrapper.ge(outboundVo.getStartTime() != null, "salestime", outboundVo.getStartTime());
        queryWrapper.le(outboundVo.getEndTime() != null, "salestime", outboundVo.getEndTime());
        queryWrapper.orderByDesc("salestime");
        List<Outbound> list = outboundService.list(queryWrapper);
        Set<Integer> customerIds = list.stream().map(Outbound::getCustomerid).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Integer> goodsIds = list.stream().map(Outbound::getGoodsid).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Integer, String> customerMap = customerIds.isEmpty() ? Collections.emptyMap()
                : CollectUtils.toNameMap(customerService.listByIds(customerIds), Customer::getId, Customer::getCustomername);
        Map<Integer, Goods> goodsMap = goodsIds.isEmpty() ? Collections.emptyMap() :
            goodsService.listByIds(goodsIds).stream().collect(Collectors.toMap(Goods::getId, Function.identity()));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Outbound item : list) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("部门名称", customerMap.getOrDefault(item.getCustomerid(), ""));
            Goods g = goodsMap.get(item.getGoodsid());
            m.put("产品编码", g != null && g.getProductcode() != null ? g.getProductcode() : "");
            m.put("备品备件名称", g != null && g.getGoodsname() != null ? g.getGoodsname() : "");
            m.put("规格型号", g != null && g.getSize() != null ? g.getSize() : "");
            m.put("数量", item.getNumber() != null ? item.getNumber() : 0);
            m.put("出库价", item.getSaleprice() != null ? item.getSaleprice() : 0);
            m.put("付款方式", item.getPaytype() != null ? item.getPaytype() : "");
            m.put("出库时间", item.getSalestime() != null ? item.getSalestime() : "");
            m.put("备注", item.getRemark() != null ? item.getRemark() : "");
            // v1.8.33 所属月份（yyyyMM）。注意：导入模板的列序为
            // 部门名称 / 产品编码 / 数量 / 出库价 / 付款方式 / 出库时间 / 备注 / 月份（第 8 列），
            // 与本次导出的展示列序不同（导出含备品备件名称与规格型号两列，仅便于阅读），
            // 需按模板列序整理后再导入。
            m.put("月份", item.getMonth() != null ? item.getMonth() : "");
            rows.add(m);
        }
        ExcelUtils.setExcelResponseHeader(response, "出库数据");
        // try-with-resources：确保异常时也能关闭 writer，避免文件句柄与内存泄漏
        try (ExcelWriter writer = ExcelUtil.getWriter(true)) {
            writer.write(rows, true);
            writer.flush(response.getOutputStream());
        }
    }

    /**
     * 从 Excel 导入出库数据：按产品编码匹配备品备件，部门名称匹配部门；逐行出库、错误隔离。
     *
     * v1.8.42 L1：解析/校验/预查逻辑抽到 {@link OutboundImportSupport}，Controller 只负责：
     *   1) 接收文件；
     *   2) 调用支撑类获取待落库实体与错误集合；
     *   3) 行数/月份上限兜底；
     *   4) 调用 Service 落库并包装响应。
     */
    @PostMapping("importOutbound")
    public Map<String, Object> importSales(@RequestParam("file") MultipartFile file) {
        List<String> errors = new ArrayList<>();
        User user = WebUtils.currentUserOrNull();
        String operator = user != null ? user.getName() : "未知用户";

        OutboundImportSupport.OutboundParseResult pr;
        try {
            pr = outboundImportSupport.parse(file, operator, errors);
        } catch (IOException e) {
            log.error("解析出库 Excel 失败", e);
            // v1.8.76：此处原先预设 code=ERROR/msg 后又交给 ExcelUtils.buildImportResult 拼装，
            // 而该方法会无条件 put("code", Constast.OK) 覆盖调用方预设的错误码 → 前端
            // request.ts 按 `code === -1` 判失败，收到 200 便走成功分支，用户看到
            // 「导入完成：成功 0 条，失败 0 条」的真实错误被静默吞掉。
            // 现与入库端（InportController → ImportParseTemplate.buildErrorResult）统一走
            // 失败响应出口：code=-1 + 错误文案，data 不再出现，字段与入库端逐字一致。
            return ImportParseTemplate.buildErrorResult("文件解析失败：" + e.getMessage());
        }

        List<Outbound> pending = pr.getPending();
        Set<String> months = pr.getMonths();
        int fail = pr.getFailCount();
        int success = 0;

        // v1.8.76：统一走 ImportParseTemplate.buildImportResult（与入库端同一出口）。
        // 该方法委托 ExcelUtils 拼装 code/msg/data.success/fail/errors，并追加入库/出库专有的
        // purged 与 months，data 字段顺序仍为 success → fail → errors → purged → months，
        // 与改造前逐字一致（见 ResponseShapeV1875Test）。
        if (pending.isEmpty()) {
            return ImportParseTemplate.buildImportResult(success, fail, errors, 0, months);
        }

        // 行数上限（v1.8.32 P3-4 口径）：超限直接拒绝，避免超大事务
        // v1.8.75 / P2-2：校验与文案收敛到 ImportParseTemplate（与入库端同一口径，逐字一致）
        String rowLimitMsg = ImportParseTemplate.checkRowLimit(pending.size());
        if (rowLimitMsg != null) {
            fail += pending.size();
            errors.add(rowLimitMsg);
            return ImportParseTemplate.buildImportResult(success, fail, errors, 0, months);
        }
        // 月份数上限：月份列若被误填成日期序列，清空范围会覆盖整库 —— 不可挽回的账本事故
        String monthLimitMsg = ImportParseTemplate.checkMonthLimit(months);
        if (monthLimitMsg != null) {
            fail += pending.size();
            errors.add(monthLimitMsg);
            return ImportParseTemplate.buildImportResult(success, fail, errors, 0, months);
        }

        // 单事务内「清空本次涉及月份 → 写入新数据」；任一行失败整批回滚
        Integer purged = null;
        try {
            purged = outboundService.importReplaceByMonths(pending);
            success = pending.size();
        } catch (BusinessException e) {
            fail += pending.size();
            errors.add(0, ImportParseTemplate.rollbackMessage(e.getMessage()));
        } catch (Exception e) {
            log.error("按月份导入出库数据失败", e);
            fail += pending.size();
            errors.add(0, ImportParseTemplate.rollbackMessage("系统繁忙，请稍后重试"));
        }
        // 回显清空口径，便于前端提示"本次覆盖哪些月份、替换了多少条历史数据"
        return ImportParseTemplate.buildImportResult(success, fail, errors, purged, months);
    }
}

