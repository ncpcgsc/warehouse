package com.sunlee.bus.controller;

import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.common.CollectUtils;
import com.sunlee.sys.common.PaginationUtil;


import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Inport;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IInportService;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.bus.support.InportImportSupport;
import com.sunlee.bus.support.NameFillSupport;
import com.sunlee.bus.vo.InportBatchVo;
import com.sunlee.bus.vo.InportVo;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ExcelUtils;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import cn.hutool.poi.excel.ExcelUtil;
import cn.hutool.poi.excel.ExcelWriter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * <p>
 * InnoDB free: 9216 kB; (`providerid`) REFER `warehouse/bus_provider`(`id`); (`goo 前端控制器
 * </p>
 *
 * @author sunlee
 * @since 2026-04-01
 */
@RestController
@RequestMapping("inport")
@Slf4j
public class InportController {

    @Autowired
    private IInportService inportService;

    @Autowired
    private IProviderService providerService;

    @Autowired
    private IGoodsService goodsService;

    @Autowired
    private IOperationLogService operationLogService;

    /** v1.8.42 L1：入库 Excel 导入解析/校验逻辑抽到 InportImportSupport（Controller 只做入参与响应包裹） */
    @Autowired
    private InportImportSupport inportImportSupport;

    @Autowired
    private NameFillSupport nameFillSupport;

    /**
     * 查询商品进货
     * @param inportVo
     * @return
     */
    @RequestMapping("loadAllInport")
    public DataGridView loadAllInport(InportVo inportVo){
        // A-01 第二批：page/limit 夹紧仍留 Controller（输入边界），查询条件下沉 Service
        IPage<Inport> page1 = inportService.pageByCondition(
                PaginationUtil.safePage(inportVo.getPage()),
                PaginationUtil.safeLimit(inportVo.getLimit(), PaginationUtil.DEFAULT_LIMIT),
                inportVo);
        List<Inport> records = page1.getRecords();
        if (!records.isEmpty()) {
            Map<Integer, String> providerMap = nameFillSupport.providerNameMap(NameFillSupport.collectIds(records, Inport::getProviderid));
            Map<Integer, Goods> goodsMap = nameFillSupport.goodsMap(NameFillSupport.collectIds(records, Inport::getGoodsid));
            NameFillSupport.apply(records, providerMap, Inport::getProviderid, Inport::setProvidername);
            NameFillSupport.applyGoodsDetail(records, goodsMap, Inport::getGoodsid, Inport::setGoodsname, Inport::setSize);
        }
        return new DataGridView(page1.getTotal(),page1.getRecords());
    }


    /**
     * 添加进货商品
     * @param inportVo
     * @return
     */
    @PostMapping("addInport")
    public ResultObj addInport(@RequestBody InportVo inportVo){
        //获得当前系统用户
        User user = WebUtils.currentUserOrNull();
        //设置操作人
        inportVo.setOperateperson(user != null ? user.getName() : "未知用户");
        // v1.8.1：单据日期改为"未传才兜底"。原实现无条件 setInporttime(new Date()) 覆盖调用方
        // 传入的日期，导致历史单据补录/跨期归期无法实现——录入上月的入库只能落成本月，
        // 直接污染月度采购汇总与库存金额滚动报表（报表按 inporttime 归期）。
        if (inportVo.getInporttime() == null) {
            inportVo.setInporttime(new Date());
        }
        // Service 层 save() 已处理库存增加，此处仅做日志
        Goods goods = goodsService.getById(inportVo.getGoodsid());
        inportService.save(inportVo);
        operationLogService.record("添加", "商品进货", "进货商品: " + (goods != null ? goods.getGoodsname() : "ID=" + inportVo.getGoodsid()) + ", 数量: " + inportVo.getNumber(), user != null ? user.getName() : "未知用户");
        return ResultObj.ADD_SUCCESS;
    }

    /**
     * v1.8.9 多商品入库：同一供应商一次性入库多种商品。
     * 整单事务：任一行校验失败整批回滚（含库存记账），返回批次号供前端汇总展示。
     */
    @PostMapping("addInportBatch")
    public Map<String, Object> addInportBatch(@RequestBody InportBatchVo vo) {
        User user = WebUtils.currentUserOrNull();
        String operator = user != null ? user.getName() : "未知用户";
        int rows = vo.getItems() != null ? vo.getItems().size() : 0;
        String batchNo = inportService.saveMultiGoodsBatch(vo, operator);
        operationLogService.record("添加", "商品进货",
                "多商品入库批次 " + batchNo + "（供应商ID=" + vo.getProviderid() + "，明细 " + rows + " 行）", operator);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("code", 200);
        result.put("msg", "多商品入库成功");
        result.put("batchno", batchNo);
        result.put("rows", rows);
        return result;
    }

    /**
     * v1.8.9 批次明细查询：按 batchno 取该批次全部入库行（供应商/商品名称回填），供汇总展示。
     */
    @RequestMapping("loadInportBatch")
    public DataGridView loadInportBatch(String batchno) {
        if (StringUtils.isBlank(batchno)) {
            return new DataGridView(0L, Collections.emptyList());
        }
        QueryWrapper<Inport> qw = new QueryWrapper<>();
        qw.eq("batchno", batchno).orderByAsc("id");
        List<Inport> list = inportService.list(qw);
        if (!list.isEmpty()) {
            Map<Integer, String> providerMap = nameFillSupport.providerNameMap(NameFillSupport.collectIds(list, Inport::getProviderid));
            Map<Integer, Goods> goodsMap = nameFillSupport.goodsMap(NameFillSupport.collectIds(list, Inport::getGoodsid));
            NameFillSupport.apply(list, providerMap, Inport::getProviderid, Inport::setProvidername);
            NameFillSupport.applyGoodsDetail(list, goodsMap, Inport::getGoodsid, Inport::setGoodsname, Inport::setSize);
        }
        return new DataGridView((long) list.size(), list);
    }

    /**
     * 更新进货商品
     * @param inportVo
     * @return
     */
    @PostMapping("updateInport")
    public ResultObj updateInport(@RequestBody InportVo inportVo){
        inportService.updateById(inportVo);
        User user = WebUtils.currentUserOrNull();
        operationLogService.record("修改", "商品进货", "修改进货记录 ID=" + inportVo.getId(), user != null ? user.getName() : "未知用户");
        return ResultObj.UPDATE_SUCCESS;
    }

    /**
     * 删除进货记录（级联删除相关退货记录）
     * @param id
     * @return
     */
    @PostMapping("deleteInport")
    public ResultObj deleteInport(String id){
        inportService.deleteInport(id);
        User user = WebUtils.currentUserOrNull();
        operationLogService.record("删除", "商品进货", "删除进货记录 ID=" + id, user != null ? user.getName() : "未知用户");
        return ResultObj.DELETE_SUCCESS;
    }

    /**
     * 下载入库数据导入模板（Excel）
     */
    @RequestMapping("exportInportTemplate")
    public void exportInportTemplate(HttpServletResponse response) throws IOException {
        ExcelUtils.setExcelResponseHeader(response, "入库数据导入模板");
        // try-with-resources：确保异常时也能关闭 writer，避免文件句柄与内存泄漏
        try (ExcelWriter writer = ExcelUtil.getWriter(true)) {
            // v1.8.33：末列「月份」为 yyyyMM（如 202604）。留空则按入库时间自动推导。
            // 导入会先清空该月份的全部历史入库单再写入，故月份列决定清空范围，填错即误删。
            writer.writeHeadRow(List.of("供应商名称", "产品编码", "数量", "入库价", "付款方式", "入库时间", "备注", "月份"));
            writer.flush(response.getOutputStream());
        }
    }

    /**
     * 导出入库数据（按当前筛选条件），用于留档
     */
    @RequestMapping("exportInport")
    public void exportInport(InportVo inportVo, HttpServletResponse response) throws IOException {
        QueryWrapper<Inport> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq(inportVo.getProviderid() != null && inportVo.getProviderid() != 0, "providerid", inportVo.getProviderid());
        queryWrapper.eq(inportVo.getGoodsid() != null && inportVo.getGoodsid() != 0, "goodsid", inportVo.getGoodsid());
        queryWrapper.ge(inportVo.getStartTime() != null, "inporttime", inportVo.getStartTime());
        queryWrapper.le(inportVo.getEndTime() != null, "inporttime", inportVo.getEndTime());
        queryWrapper.orderByDesc("inporttime");
        List<Inport> list = inportService.list(queryWrapper);
        Set<Integer> providerIds = list.stream().map(Inport::getProviderid).filter(Objects::nonNull).collect(Collectors.toSet());
        Set<Integer> goodsIds = list.stream().map(Inport::getGoodsid).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Integer, String> providerMap = providerIds.isEmpty() ? Collections.emptyMap()
                : CollectUtils.toNameMap(providerService.listByIds(providerIds), Provider::getId, Provider::getProvidername);
        Map<Integer, Goods> goodsMap = goodsIds.isEmpty() ? Collections.emptyMap() :
            goodsService.listByIds(goodsIds).stream().collect(Collectors.toMap(Goods::getId, Function.identity()));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Inport inport : list) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("供应商名称", providerMap.getOrDefault(inport.getProviderid(), ""));
            Goods g = goodsMap.get(inport.getGoodsid());
            m.put("产品编码", g != null && g.getProductcode() != null ? g.getProductcode() : "");
            m.put("备品备件名称", g != null && g.getGoodsname() != null ? g.getGoodsname() : "");
            m.put("规格型号", g != null && g.getSize() != null ? g.getSize() : "");
            m.put("数量", inport.getNumber() != null ? inport.getNumber() : 0);
            m.put("入库价", inport.getInportprice() != null ? inport.getInportprice() : 0);
            m.put("付款方式", inport.getPaytype() != null ? inport.getPaytype() : "");
            m.put("入库时间", inport.getInporttime() != null ? inport.getInporttime() : "");
            m.put("备注", inport.getRemark() != null ? inport.getRemark() : "");
            // v1.8.33 所属月份（yyyyMM）。注意：导入模板的列序为
            // 供应商名称 / 产品编码 / 数量 / 入库价 / 付款方式 / 入库时间 / 备注 / 月份（第 8 列），
            // 与本次导出的展示列序不同（导出含备品备件名称与规格型号两列，仅便于阅读），
            // 需按模板列序整理后再导入。
            m.put("月份", inport.getMonth() != null ? inport.getMonth() : "");
            rows.add(m);
        }
        ExcelUtils.setExcelResponseHeader(response, "入库数据");
        // try-with-resources：确保异常时也能关闭 writer，避免文件句柄与内存泄漏
        try (ExcelWriter writer = ExcelUtil.getWriter(true)) {
            writer.write(rows, true);
            writer.flush(response.getOutputStream());
        }
    }

    /**
     * 从 Excel 导入入库数据：按产品编码匹配备品备件，供应商名称匹配供应商；逐行入库、错误隔离。
     *
     * <p>v1.8.42 L1：解析/校验/预查逻辑已抽到 {@link InportImportSupport}，Controller 仅负责
     * 接收文件、调用支撑类、处理事务回滚后的响应包装。
     */
    @PostMapping("importInport")
    public Map<String, Object> importInport(@RequestParam("file") MultipartFile file) {
        User user = WebUtils.currentUserOrNull();
        String operator = user != null ? user.getName() : "未知用户";

        InportImportSupport.InportParseResult pr;
        try {
            pr = inportImportSupport.parse(file, operator);
        } catch (IOException e) {
            log.error("解析入库 Excel 失败", e);
            return inportImportSupport.buildErrorResult("文件解析失败：" + e.getMessage());
        }

        List<Inport> pending = pr.getPending();
        List<String> errors = pr.getErrors();
        int success = pr.getSuccess();
        int fail = pr.getFail();
        Set<String> months = pr.getMonths();

        String rowLimitMsg = inportImportSupport.checkRowLimit(pending.size());
        if (rowLimitMsg != null) {
            fail += pending.size();
            errors.add(rowLimitMsg);
            return inportImportSupport.buildResult(success, fail, errors, 0, months);
        }
        String monthLimitMsg = inportImportSupport.checkMonthLimit(months);
        if (monthLimitMsg != null) {
            fail += pending.size();
            errors.add(monthLimitMsg);
            return inportImportSupport.buildResult(success, fail, errors, 0, months);
        }
        if (pending.isEmpty()) {
            return inportImportSupport.buildResult(success, fail, errors, 0, months);
        }

        Integer purged = null;
        try {
            purged = inportImportSupport.persist(pending);
            success = pending.size();
            fail = pr.getFail();
        } catch (BusinessException e) {
            fail += pending.size();
            errors.add(0, "导入已撤销（历史数据未发生变更）：" + e.getMessage());
        } catch (Exception e) {
            log.error("按月份导入入库数据失败", e);
            fail += pending.size();
            errors.add(0, "导入已撤销（历史数据未发生变更）：系统繁忙，请稍后重试");
        }
        return inportImportSupport.buildResult(success, fail, errors, purged, months);
    }

}

