package com.sunlee.bus.support;

import cn.hutool.poi.excel.ExcelUtil;
import cn.hutool.poi.excel.ExcelWriter;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IOutboundService;
import com.sunlee.bus.vo.OutboundVo;
import com.sunlee.sys.common.CollectUtils;
import com.sunlee.sys.common.ExcelUtils;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 出库 Excel 导出协作者（阶段 4 / I-4：从 {@code OutboundController} 机械提取）。
 *
 * <p>职责：导入模板下载（{@link #writeTemplate}）与按筛选条件导出留档（{@link #export}）。
 * 方法体、列序、文案与原 Controller 内联实现逐字一致；Controller 仅保留端点签名做薄委托
 * （wire format 登记表按 Controller 方法名/返回类型对账，故端点注解不得迁移）。
 */
@Component
public class OutboundExportSupport {

    @Autowired
    private IOutboundService outboundService;

    @Autowired
    private ICustomerService customerService;

    @Autowired
    private IGoodsService goodsService;

    /**
     * 下载出库数据导入模板（Excel）
     */
    public void writeTemplate(HttpServletResponse response) throws IOException {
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
    public void export(OutboundVo outboundVo, HttpServletResponse response) throws IOException {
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
}
