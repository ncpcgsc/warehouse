package com.sunlee.bus.controller;

import lombok.extern.slf4j.Slf4j;
import java.math.BigDecimal;

import com.sunlee.bus.support.NameFillSupport;
import com.sunlee.sys.common.CollectUtils;
import com.sunlee.sys.common.PaginationUtil;


import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sunlee.bus.entity.*;
import com.sunlee.bus.service.*;
import com.sunlee.bus.support.GoodsImportSupport;
import com.sunlee.bus.support.GoodsStatsSupport;
import com.sunlee.bus.support.GoodsValidationSupport;
import com.sunlee.bus.vo.GoodsVo;
import com.sunlee.sys.common.AppFileUtils;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.OpLog;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;

/**
 * <p>
 * InnoDB free: 9216 kB; (`providerid`) REFER `warehouse/bus_provider`(`id`) 前端控制器
 * </p>
 *
 * @author sunlee
 * @since 2026-03-20
 */
@RestController
@RequestMapping("/goods")
@Slf4j
public class GoodsController {

    @Autowired
    private IGoodsService goodsService;

    @Autowired
    private IProviderService providerService;

    @Autowired
    private ICategoryService categoryService;

    @Autowired
    private IInportService inportService;

    @Autowired
    private IOutboundService outboundService;

    @Autowired
    private IOutportService outportService;

    @Autowired
    private IOutboundReturnService outboundReturnService;

    @Autowired
    private IOperationLogService operationLogService;

    @Autowired
    private NameFillSupport nameFillSupport;

    /** v1.8.38 L1：商品导入/模板逻辑抽到 GoodsImportSupport（Controller 只做入参解析与响应包裹） */
    @Autowired
    private GoodsImportSupport goodsImportSupport;

    /** v1.8.42 L1：首页统计/最近操作聚合逻辑抽到 GoodsStatsSupport */
    @Autowired
    private GoodsStatsSupport goodsStatsSupport;

    /** v1.8.60 / STRUCT-01：新增/修改的编码生成去重与关键字段校验（消除两处逐字重复） */
    @Autowired
    private GoodsValidationSupport goodsValidationSupport;

    /* v1.8.47 Q2：分页缺省/上限收敛到 PaginationUtil.DEFAULT_LIMIT / MAX_LIMIT（单一声明源）。 */

    /**
     * 查询商品
     * @param goodsVo
     * @return
     */
    @RequestMapping("loadAllGoods")
    public DataGridView loadAllGoods(GoodsVo goodsVo){
        // v1.8.20 BUG-01(P2)：limit<=0 时 MyBatis-Plus 会退化成"不分页"，一次返回全表
        // （实测 2775 行）。该接口是商品管理表格数据源，正常由前端分页组件传 limit>0，
        // limit<=0 只会来自异常/手工构造入参，却足以让数据库与网络被单次请求打满。
        // 与 inventoryReport（v1.8.1 已修）同款问题：收敛到插件上限内并保留分页语义。
        // 注：需要全量商品的下拉场景请用 /goods/loadAllGoodsForSelect。
        int safePage = PaginationUtil.safePage(goodsVo.getPage());
        int safeLimit = PaginationUtil.safeLimit(goodsVo.getLimit(), PaginationUtil.DEFAULT_LIMIT);
        // A-01 第二批：page/limit 夹紧仍留 Controller（输入边界），查询条件下沉 Service
        IPage<Goods> page = goodsService.pageByCondition(safePage, safeLimit, goodsVo);
        List<Goods> records = page.getRecords();
        if (!records.isEmpty()) {
            // 批量预加载分类名称（避免 N+1）
            Set<Integer> categoryIds = records.stream().map(Goods::getCategoryid).filter(Objects::nonNull).collect(Collectors.toSet());
            Map<Integer, String> categoryMap = categoryIds.isEmpty() ? Collections.emptyMap()
                    : CollectUtils.toNameMap(categoryService.listByIds(categoryIds), Category::getId, Category::getCatename);
            fillProviderNames(records); // 复用公共方法批量填充供应商名称，消除重复代码
            for (Goods goods : records) {
                if (goods.getCategoryid() != null) goods.setCategoryname(categoryMap.get(goods.getCategoryid()));
            }
        }
        return new DataGridView(page.getTotal(),page.getRecords());
    }

    /**
     * 添加商品
     * @param goodsVo
     * @return
     */
    @OpLog(module = "商品管理", type = "添加", desc = "添加商品")
    @RequestMapping("addGoods")
    public ResultObj addGoods(@RequestBody GoodsVo goodsVo){
        try {
            if (goodsVo.getGoodsimg()!=null&&goodsVo.getGoodsimg().endsWith("_temp")){
                String newName = AppFileUtils.renameFile(goodsVo.getGoodsimg());
                goodsVo.setGoodsimg(newName);
            }
            //库存由进货和销售决定，新增商品时库存默认为0
            goodsVo.setNumber(BigDecimal.ZERO);
            goodsVo.setAvailable(Constast.AVAILABLE_TRUE);
            // v1.8.60 / STRUCT-01：产品编码生成 + 去重 + 已删占用校验（原与修改接口逐字重复）已抽到支撑类
            String codeInvalid = goodsValidationSupport.resolveAndCheckProductCode(goodsVo, null);
            if (codeInvalid != null) {
                return new ResultObj(Constast.ERROR, codeInvalid);
            }
            // v1.7.3：新增校验（实测空名称/负价格/空价格/不存在分类均被接受并落库）
            String invalid = goodsValidationSupport.validateFields(goodsVo);
            if (invalid != null) {
                return new ResultObj(Constast.ERROR, invalid);
            }
            goodsService.save(goodsVo);
            // 操作日志由 @OpLog AOP 自动记录
            return ResultObj.ADD_SUCCESS;
        } catch (com.sunlee.sys.exception.BusinessException be) {
            // v1.8.38 L5：业务校验穿透，避免吞成笼统的「添加失败」
            throw be;
        } catch (Exception e) {
            log.error("操作商品失败", e);
            return ResultObj.ADD_ERROR;
        }
    }

    /**
     * 校验商品编码是否重复（前端失焦查重，自动弹出提示）
     * @param productcode 商品编码
     * @param id          排除的商品ID（编辑自身时传入）
     * @return {exists: true/false}
     */
    @RequestMapping("checkProductCode")
    public Map<String, Object> checkProductCode(String productcode, Integer id) {
        Map<String, Object> m = new HashMap<>();
        if (productcode == null || productcode.trim().isEmpty()) {
            m.put("exists", false);
            return m;
        }
        m.put("exists", goodsService.isProductCodeExists(productcode.trim(), id));
        return m;
    }

    /**
     * 修改商品
     * @param goodsVo
     * @return
     */
    @OpLog(module = "商品管理", type = "修改", desc = "修改商品")
    @RequestMapping("updateGoods")
    public ResultObj updateGoods(@RequestBody GoodsVo goodsVo){
        try {
            // v1.8.5（QA 第三轮 F1）：目标必须存在（原实现幽灵 id 影响 0 行仍返回"修改成功"），
            // 且必须在任何图片副作用之前判断，避免无效请求动到磁盘文件。
            Goods existing = goodsService.getById(goodsVo.getId());
            if (existing == null) {
                return new ResultObj(Constast.ERROR, "商品不存在或已被删除");
            }
            //商品图片不是默认图片且是临时文件
            if (goodsVo.getGoodsimg()!=null
                    && !goodsVo.getGoodsimg().equals(Constast.DEFAULT_IMG_GOODS)
                    && goodsVo.getGoodsimg().endsWith("_temp")){
                String newName = AppFileUtils.renameFile(goodsVo.getGoodsimg());
                goodsVo.setGoodsimg(newName);
                //删除原先的图片
                String oldPath = existing.getGoodsimg();
                AppFileUtils.removeFileByPath(oldPath);
            }
            //库存由进货和销售决定，编辑商品时保留原库存值
            goodsVo.setNumber(existing.getNumber());
            // v1.8.60 / STRUCT-01：与新增接口共用同一份编码生成/去重/已删占用校验
            String codeInvalid = goodsValidationSupport.resolveAndCheckProductCode(goodsVo, goodsVo.getId());
            if (codeInvalid != null) {
                return new ResultObj(Constast.ERROR, codeInvalid);
            }
            // v1.7.3：修改同样校验关键字段（改单不能把名称/价格改成非法值）
            String invalid = goodsValidationSupport.validateFields(goodsVo);
            if (invalid != null) {
                return new ResultObj(Constast.ERROR, invalid);
            }
            goodsService.updateById(goodsVo);
            // 操作日志由 @OpLog AOP 自动记录
            return ResultObj.UPDATE_SUCCESS;
        } catch (com.sunlee.sys.exception.BusinessException be) {
            // v1.8.38 L5：业务校验穿透，避免吞成笼统的「修改失败」
            throw be;
        } catch (Exception e) {
            log.error("操作商品失败", e);
            return ResultObj.UPDATE_ERROR;
        }
    }

    /**
     * 商品关键字段校验（v1.7.3 新增/修改共用）。
     *
     * <p>v1.8.60 / STRUCT-01：已抽到 {@link GoodsValidationSupport#validateFields(GoodsVo)}，
     * 本处不再保留私有副本 —— 校验规则只允许有一份实现。
     */

    /**
     * 商品上下架
     * @param id 商品id
     * @param available 状态 1上架 0下架
     * @return
     */
    @RequestMapping("updateGoodsAvailable")
    public ResultObj updateGoodsAvailable(Integer id,Integer available){
        // 输入校验：id 与 available 均为必填，缺失时快速失败，避免后续 available.equals(...) 触发 NPE
        if (id == null || available == null) {
            return new ResultObj(Constast.ERROR, "参数不完整：商品ID与上下架状态不能为空");
        }
        // v1.8.20 OBS-04(P3)：available 语义仅 0=下架 / 1=上架，此前传 2 也会被照单写入。
        // 非法值入库后前端下拉与查询条件都无法解释该状态（既非上架也非下架），
        // 属静默脏数据。这里显式收敛到枚举值。
        if (!available.equals(Constast.AVAILABLE_TRUE) && !available.equals(Constast.AVAILABLE_FALSE)) {
            return new ResultObj(Constast.ERROR,
                    "上下架状态不合法：" + available + "（仅支持 1=上架 / 0=下架）");
        }
        try {
            Goods oldGoods = goodsService.getById(id);
            if (oldGoods == null) {
                return new ResultObj(Constast.ERROR, "商品不存在");
            }
            Goods goods = new Goods();
            goods.setId(id);
            goods.setAvailable(available);
            goodsService.updateById(goods);
            User user = WebUtils.currentUserOrNull();
            // 常量前置比较（null-safe），并提取局部变量消除原实现中重复两次的三元计算
            boolean onSale = Constast.AVAILABLE_TRUE.equals(available);
            String action = onSale ? "上架" : "下架";
            operationLogService.record(action, "商品管理", action + "商品: " + oldGoods.getGoodsname(), user != null ? user.getName() : "未知用户");
            return ResultObj.UPDATE_SUCCESS;
        } catch (com.sunlee.sys.exception.BusinessException be) {
            // v1.8.38 L5：业务校验穿透，避免吞成笼统的「修改失败」
            throw be;
        } catch (Exception e) {
            log.error("操作商品失败", e);
            return ResultObj.UPDATE_ERROR;
        }
    }

    /**
     * 删除商品
     * @param id 商品id
     * @return
     */
    @OpLog(module = "商品管理", type = "删除", desc = "删除商品")
    @RequestMapping("deleteGoods")
    public ResultObj deleteGoods(Integer id,String goodsimg){
        // 输入校验：id 为必填，缺失时快速失败
        if (id == null) {
            return new ResultObj(Constast.ERROR, "参数不完整：商品ID不能为空");
        }
        try {
            // v1.8.5（QA 第三轮·静态审查 S2）：图片删除移到删除守卫成功之后。
            // 原实现在守卫校验前就删除图片文件——守卫拒绝（商品被引用）时图片已不可恢复，
            // 商品记录却仍在，页面图片永久丢失。
            goodsService.deleteGoodsById(id);
            AppFileUtils.removeFileByPath(goodsimg);
            // 操作日志由 @OpLog AOP 自动记录
            return ResultObj.DELETE_SUCCESS;
        } catch (com.sunlee.sys.exception.BusinessException e) {
            // v1.5.1: 业务校验（存在引用数据）直接回显可读原因（与 deleteCategory 同一处理），
            // 避免被统一兜底吞成笼统的"删除失败"
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("删除商品失败", e);
            return ResultObj.DELETE_ERROR;
        }
    }

    /**
     * 加载所有可用的商品（供入库/出库/退库的下拉框使用）
     *
     * <p>v1.7.5 性能优化：原实现返回 {@code Goods} 全字段（18 列，含大量 null），2775 个在售商品时
     * 响应体实测 <b>1.05 MB</b>；且需「查商品 + 批量查供应商」两次数据库往返。
     * 改为一条联表 SQL 仅投影前端实际访问的 9 列（前端三个页面只用到
     * id/goodsname/productcode/price/number/providername，另保留 size/goodspackage 供展示），
     * 字段名与 {@code Goods} 一致 —— <b>前端零改动</b>。
     */
    @RequestMapping("loadAllGoodsForSelect")
    public DataGridView loadAllGoodsForSelect(){
        List<com.sunlee.bus.vo.GoodsSelectVo> list =
                goodsService.loadAllForSelect(Constast.AVAILABLE_TRUE);
        return new DataGridView(list);
    }

    /**
     * 出库 / 领料选货弹窗的「现有库存」数据源（v1.8.0 由批次账迁到商品账面）。
     *
     * <p><b>迁移原因（修复 P1）</b>：该接口原在 {@code /stockBatch/loadCurrentStockForOutbound}，
     * 库存数取自「Σ入库 − Σ出库」。期初建账的库存没有入库单，该口径恒为 0 →
     * {@code HAVING stockNumber > 0} 把所有行过滤掉，弹窗**一个物料都列不出来**，
     * 用户完全无法通过界面开出库单与领料单。
     *
     * <p>现口径改为账面库存 {@code bus_goods.number}，与出库守卫同源：
     * 弹窗显示的数字就是提交时 {@code adjustStock} 会校验的数字，不会出现
     * "界面显示有货、提交却说库存不足"。
     *
     * <p>路径随之迁到 {@code /goods/**}（商品域），前端仅需改调用地址。
     *
     * @param keyword 名称/编码/规格模糊（可空 = 全部）
     * @param page    页码（null = 1）
     * @param limit   每页条数（null = 20，上限 500）
     * @return DataGridView（count = 商品数，data = 物料行集合）
     */
    @RequestMapping("loadCurrentStockForOutbound")
    public DataGridView loadCurrentStockForOutbound(String keyword, Integer page, Integer limit) {
        int safePage = PaginationUtil.safePage(page);
        int safeLimit = PaginationUtil.safeLimit(limit, 20);
        int offset = (safePage - 1) * safeLimit;
        String kw = keyword != null && !keyword.trim().isEmpty() ? keyword.trim() : null;
        long total = goodsService.countCurrentStockForOutbound(kw);
        List<Map<String, Object>> rows = goodsService.selectCurrentStockForOutbound(kw, safeLimit, offset);
        return new DataGridView(total, rows);
    }

    /**
     * 根据供应商ID查询商品信息
     */
    @RequestMapping("loadGoodsByProviderId")
    public DataGridView loadGoodsByProviderId(Integer providerid,Integer allStatus){
        QueryWrapper<Goods> queryWrapper = new QueryWrapper<Goods>();
        if (!Constast.AVAILABLE_TRUE.equals(allStatus)){
            queryWrapper.eq("available",Constast.AVAILABLE_TRUE);
        }
        queryWrapper.eq(providerid!=null,"providerid",providerid);
        List<Goods> list = goodsService.list(queryWrapper);
        fillProviderNames(list);
        return new DataGridView(list);
    }

    /**
     * 库存预警列表。
     *
     * <p>v1.8.60 / PERF-01：原实现无分页、无上限，把全量预警行一次性下发（历史实测 1506 行 /
     * 595KB），而首页只渲染前 50 行、排序也在浏览器里做 —— 传输与主线程排序都是白费。
     * 现改为服务端排序 + LIMIT：{@code data} 为 TopN，{@code count} 为预警总数
     * （首页角标与「查看全部」入口改用 count 判定，展示语义不变）。
     *
     * <p>不传 limit 时默认 50（首页当前渲染上限），上限仍受 {@code PaginationUtil.MAX_LIMIT}=500 约束；
     * 需要全量时传 {@code limit=500} 分批取，或继续使用 {@code loadAllWarning()}（保留未删）。
     *
     * @param limit 返回行数上限（可空）
     */
    @RequestMapping("loadAllWarningGoods")
    public DataGridView loadAllWarningGoods(Integer limit){
        int safeLimit = PaginationUtil.safeLimit(limit, 50);
        List<Goods> goods = goodsService.loadWarningTop(safeLimit);
        fillProviderNames(goods);
        return new DataGridView(goodsService.countWarning(), goods);
    }

    /** 批量填充供应商名称（消除 N+1 查询，供 loadAllGoods/loadAllGoodsForSelect 等复用） */
    private void fillProviderNames(List<Goods> goodsList) {
        // v1.8.47 Q1：回填脚手架收敛到 NameFillSupport（单一实现源）
        Map<Integer, String> nameMap = nameFillSupport.providerNameMap(
                NameFillSupport.collectIds(goodsList, Goods::getProviderid));
        NameFillSupport.apply(goodsList, nameMap, Goods::getProviderid, Goods::setProvidername);
    }

    /**
     * 加载首页统计数据
     * v1.8.34（审查 P2-13）合并 SQL；v1.8.42 L1 逻辑抽到 GoodsStatsSupport。
     */
    @RequestMapping("loadDashboardStats")
    public Map<String, Object> loadDashboardStats(){
        return goodsStatsSupport.buildDashboardStats();
    }

    /**
     * 加载最近操作记录（进货、销售、进货退货、销售退货）
     * v1.8.42 L1：逻辑抽到 GoodsStatsSupport。
     */
    @RequestMapping("loadRecentOperations")
    public DataGridView loadRecentOperations(){
        return goodsStatsSupport.buildRecentOperations();
    }

    /**
     * 商品 Excel 批量导入。
     * 模板列：备品备件名称(必填)、产品编码(可空自动生成)、分类名称、供应商名称、单价、库存、单位、规格型号。
     * 校验：名称必填、编码唯一（已有或同批重复则报错）、分类/供应商名称必须已存在、单价/库存必须为数字。
     * 失败行不影响成功行入库（校验与落库逻辑已抽到 GoodsImportSupport）。
     * @param body {rows: [[名称,编码,分类,供应商,单价,库存,单位,规格], ...]}
     */
    @RequestMapping("importGoods")
    public ResultObj importGoods(@RequestBody Map<String, Object> body) {
        try {
            @SuppressWarnings("unchecked")
            List<List<String>> rows = (List<List<String>>) body.get("rows");
            if (rows == null || rows.isEmpty()) {
                return new ResultObj(Constast.ERROR, "没有可导入的数据");
            }
            User user = WebUtils.currentUserOrNull();
            String operator = user != null ? user.getName() : "未知用户";
            Map<String, Object> data = goodsImportSupport.importRows(rows, operator);
            int success = (Integer) data.get("success");
            int fail = (Integer) data.get("fail");
            ResultObj result = new ResultObj(Constast.OK, "导入完成：成功 " + success + " 条，失败 " + fail + " 条");
            result.setData(data);
            return result;
        } catch (com.sunlee.sys.exception.BusinessException be) {
            // v1.8.38 L5：导入整体业务失败回显可读原因，不再被 catch(Exception) 吞成泄露内部消息
            return new ResultObj(Constast.ERROR, be.getMessage());
        } catch (Exception e) {
            log.error("商品导入失败", e);
            return new ResultObj(Constast.ERROR, "导入失败，请稍后重试");
        }
    }

    // v1.8.38 L1：categoryNameMap / providerNameMap / existingProductCodes / validateImportRow /
    // buildImportGoods 已随 importGoods 一并抽到 GoodsImportSupport。

    /**
     * 商品 Excel 导入模板下载（逻辑见 GoodsImportSupport#exportTemplate）。
     */
    @RequestMapping("exportGoodsTemplate")
    public void exportGoodsTemplate(HttpServletResponse response) throws IOException {
        goodsImportSupport.exportTemplate(response);
    }

}

