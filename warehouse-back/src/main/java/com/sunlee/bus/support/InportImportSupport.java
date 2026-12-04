package com.sunlee.bus.support;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Inport;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IInportService;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.sys.common.ExcelUtils;
import com.sunlee.sys.common.PayTypeConst;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 入库 Excel 批量导入支撑类。
 *
 * <p>v1.8.42 L1：把原 InportController 中 150+ 行的导入解析/校验/预查逻辑抽到本类，
 * Controller 只负责接收文件、调用支撑类解析、包装响应，保持单一职责。
 *
 * <p>解析流程：
 *   1) 读取 Excel 为原始行；
 *   2) 必填项/数量初筛；
 *   3) 批量预查供应商（按名称）与商品（按产品编码）；
 *   4) 校验存在性、解析月份并构建待落库 {@link Inport} 实体。
 *
 * <p>落库动作仍由调用方通过 {@code InportService#importReplaceByMonths} 完成，
 * 以便在 Controller 层统一处理事务回滚后的响应。
 */
@Component
public class InportImportSupport {

    private final IInportService inportService;
    private final IProviderService providerService;
    private final IGoodsService goodsService;

    @Autowired
    public InportImportSupport(IInportService inportService,
                               IProviderService providerService,
                               IGoodsService goodsService) {
        this.inportService = inportService;
        this.providerService = providerService;
        this.goodsService = goodsService;
    }

    /**
     * 解析结果对象：待落库实体、涉及月份、错误信息、成功/失败计数。
     */
    public static class InportParseResult {
        private final List<Inport> pending;
        private final Set<String> months;
        private final List<String> errors;
        private final int success;
        private final int fail;

        public InportParseResult(List<Inport> pending, Set<String> months,
                                 List<String> errors, int success, int fail) {
            this.pending = pending;
            this.months = months;
            this.errors = errors;
            this.success = success;
            this.fail = fail;
        }

        public List<Inport> getPending() { return pending; }
        public Set<String> getMonths() { return months; }
        public List<String> getErrors() { return errors; }
        public int getSuccess() { return success; }
        public int getFail() { return fail; }
    }

    /**
     * 执行 Excel 解析与校验，返回落库前中间结果（不含实际落库）。
     *
     * @param file     上传的 Excel 文件
     * @param operator 操作人
     * @return 解析结果
     * @throws IOException 文件读取异常
     */
    public InportParseResult parse(MultipartFile file, String operator) throws IOException {
        List<String> errors = new ArrayList<>();
        ImportParseTemplate.Counters c = new ImportParseTemplate.Counters();

        // 收集 Excel 原始行（读行循环/单行格式错误计数收敛到 ImportParseTemplate）
        List<Row> rawRows = readRows(file, errors, c);
        if (rawRows == null) {
            // readRows 已把解析失败消息放入 errors
            return new InportParseResult(Collections.emptyList(), Collections.emptySet(),
                    errors, 0, c.getFail());
        }

        // 第一阶段校验：必填字段、重复名收集
        List<Row> validRows = new ArrayList<>();
        Map<String, List<Integer>> providerNames = new LinkedHashMap<>();
        Map<String, List<Integer>> productcodes = new LinkedHashMap<>();
        for (Row r : rawRows) {
            if (r.providerName.isEmpty() || r.productcode.isEmpty()) {
                ImportParseTemplate.addError(c, errors, "第" + r.lineNo + "行：供应商名称或产品编码为空，已跳过");
                continue;
            }
            if (r.number.signum() <= 0) {
                ImportParseTemplate.addError(c, errors, "第" + r.lineNo + "行：数量必须大于0，已跳过");
                continue;
            }
            providerNames.computeIfAbsent(r.providerName, k -> new ArrayList<>()).add(r.lineNo);
            productcodes.computeIfAbsent(r.productcode, k -> new ArrayList<>()).add(r.lineNo);
            validRows.add(r);
        }
        if (validRows.isEmpty()) {
            return new InportParseResult(Collections.emptyList(), Collections.emptySet(),
                    errors, 0, c.getFail());
        }

        // 批量预查：distinct productcode / providername 各一次（空集零查询）
        Set<String> distinctProviderNames = providerNames.keySet().stream()
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
        Set<String> distinctProductCodes = productcodes.keySet().stream()
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());

        Map<String, Provider> providerMap = ImportParseTemplate.preloadByKey(distinctProviderNames,
                () -> providerService.list(new QueryWrapper<Provider>().in("providername", distinctProviderNames)),
                Provider::getProvidername);
        Map<String, Goods> goodsMap = ImportParseTemplate.preloadByKey(distinctProductCodes,
                () -> goodsService.list(new QueryWrapper<Goods>().in("productcode", distinctProductCodes)),
                Goods::getProductcode);

        // 第二阶段：命中 Map 校验 + 解析月份，构建待落库实体
        List<Inport> pending = new ArrayList<>();
        Set<String> months = new LinkedHashSet<>();
        for (Row r : validRows) {
            Provider provider = providerMap.get(r.providerName);
            if (provider == null) {
                ImportParseTemplate.addError(c, errors, "第" + r.lineNo + "行：供应商[" + r.providerName + "]不存在，已跳过");
                continue;
            }
            Goods goods = goodsMap.get(r.productcode);
            if (goods == null) {
                ImportParseTemplate.addError(c, errors, "第" + r.lineNo + "行：产品编码[" + r.productcode + "]对应的备品备件不存在，已跳过");
                continue;
            }
            // v1.8.53 / E-01：日期列为空时禁止先用「当前时间」兜底再推导月份，
            // 否则月份列也为空时会把单据悄悄归到当前月，下一次按月份覆盖导入会误删本行。
            // 正确顺序：先用原始日期解月份 → 月份无法确定即报错跳过 → 只有月份已确定时
            // 才用当前时间补齐单据时间字段（保持历史「日期留空但月份显式填写」的可用性）。
            Date bizTime = r.inporttime;
            String month = BizMonthUtils.resolveInportMonth(r.month, bizTime, r.providerName);
            if (month == null) {
                ImportParseTemplate.addError(c, errors, "第" + r.lineNo + "行：月份[" + r.month + "]不合法（应为 yyyyMM，如 202604，或填写合法日期列），已跳过");
                continue;
            }
            if (bizTime == null) {
                bizTime = new Date();
            }
            Inport inport = new Inport();
            inport.setProviderid(provider.getId());
            inport.setGoodsid(goods.getId());
            inport.setNumber(r.number);
            inport.setInportprice(r.inportprice);
            inport.setPaytype(r.paytype.isEmpty() ? PayTypeConst.DEFAULT : r.paytype);
            inport.setInporttime(bizTime);
            inport.setOperateperson(operator);
            inport.setRemark(r.remark);
            inport.setMonth(month);
            pending.add(inport);
            // v1.8.44：期初单（month='期初'）不参与按月份清空，故不纳入 months 集合
            // （该集合用于清空上限校验与响应展示，只应含 yyyyMM）。
            if (!BizMonthUtils.isOpeningMonth(month)) {
                months.add(month);
            }
        }

        // success 由 Controller 落库后确定；此处仅返回解析通过（pending）与校验失败（fail）
        return new InportParseResult(pending, months, errors, 0, c.getFail());
    }

    /**
     * 执行落库：调用 {@code importReplaceByMonths} 清空涉及月份并写入新数据。
     *
     * @param pending 待落库入库单
     * @return 被清空的历史行数
     * @throws BusinessException 业务校验失败或落库失败
     */
    public int persist(List<Inport> pending) {
        return inportService.importReplaceByMonths(pending);
    }

    /**
     * 行数上限检查（v1.8.32 P3-4）。
     *
     * @param pendingSize 待落库行数
     * @return 超限时的错误提示；未超限返回 null
     */
    public String checkRowLimit(int pendingSize) {
        return ImportParseTemplate.checkRowLimit(pendingSize);
    }

    /**
     * 月份数上限检查（v1.8.33）。
     *
     * @param months 涉及月份集合
     * @return 超限时的错误提示；未超限返回 null
     */
    public String checkMonthLimit(Set<String> months) {
        return ImportParseTemplate.checkMonthLimit(months);
    }

    /**
     * 构造标准导入响应（与 {@link ExcelUtils#buildImportResult} 等价语义）。
     */
    public Map<String, Object> buildResult(int success, int fail, List<String> errors,
                                           Integer purged, Set<String> months) {
        return ImportParseTemplate.buildImportResult(success, fail, errors, purged, months);
    }

    /**
     * 构造失败响应。
     */
    public Map<String, Object> buildErrorResult(String msg) {
        return ImportParseTemplate.buildErrorResult(msg);
    }

    private List<Row> readRows(MultipartFile file, List<String> errors,
                               ImportParseTemplate.Counters c) throws IOException {
        try {
            return ImportParseTemplate.readTypedRows(file, errors, c, (lineNo, cells) -> new Row(
                    lineNo,
                    ExcelUtils.cellStr(cells, 0),
                    ExcelUtils.cellStr(cells, 1),
                    ExcelUtils.cellQuantity(cells, 2),
                    ExcelUtils.cellBigDecimal(cells, 3),
                    ExcelUtils.cellStr(cells, 4),
                    ExcelUtils.cellDate(cells, 5),
                    ExcelUtils.cellStr(cells, 6),
                    ExcelUtils.cellStr(cells, 7)));
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            ImportParseTemplate.addError(c, errors, "文件解析失败：" + e.getMessage());
            return null;
        }
    }

    private record Row(int lineNo, String providerName, String productcode, BigDecimal number,
                        BigDecimal inportprice, String paytype, Date inporttime, String remark, String month) {
    }
}
