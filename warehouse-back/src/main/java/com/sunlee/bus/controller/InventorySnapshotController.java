package com.sunlee.bus.controller;


import lombok.extern.slf4j.Slf4j;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sunlee.bus.entity.InventorySnapshot;
import com.sunlee.bus.service.IInventorySnapshotService;
import com.sunlee.bus.vo.InventorySnapshotVo;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.PaginationUtil;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.ExcelUtils;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import cn.hutool.poi.excel.ExcelUtil;
import cn.hutool.poi.excel.ExcelWriter;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/inventorySnapshot")
@Slf4j
public class InventorySnapshotController {

    @Autowired
    private IInventorySnapshotService inventorySnapshotService;

    /**
     * v1.8.52 / T-02：统一时间源。
     *
     * <p>字段初值给 {@code systemDefaultZone()} 而非留 null：本类存在被直接
     * {@code new} 出来做纯单元测试的用法（Spring 不注入），留 null 会在
     * {@code LocalDate.now(clock)} 处 NPE。有 Spring 容器时 {@code @Autowired}
     * 覆盖为容器内的 {@code systemClock} Bean，语义完全一致。
     */
    @Autowired
    private java.time.Clock clock = java.time.Clock.systemDefaultZone();

    /**
     * v1.8.53 候选 / D-02：单次快照导出的最大行数。
     * 现场单期约 2,774 行，留 7 倍余量；超过即拒绝并要求按日期/月份拆分，
     * 防止「全表 List + 全内存 ExcelWriter」随留档月份线性增长拖垮堆内存。
     */
    static final int MAX_EXPORT_ROWS = 20000;

    /** v1.8.53 候选 / D-02：导出范围（date 与 month 至少有一个非空）。 */
    static final class ExportScope {
        final String date;
        final String month;

        ExportScope(String date, String month) {
            this.date = date;
            this.month = month;
        }
    }

    /**
     * v1.8.53 候选 / D-02：解析并强校验导出范围。
     *
     * <p>原实现 {@code qw.eq(snapshotDate != null && !isEmpty, ...)} 在参数缺失时
     * 生成「无 WHERE」的全表查询；前端 month-end-snapshot 页始终传 row.snapshotDate，
     * 故强制参数化对前端零影响，只堵住裸调接口的全表导出。
     *
     * <p>日期/月份合法性用 {@code LocalDate.parse} / {@code YearMonth.parse} 严格校验
     * （红线 68：不能靠「解析不抛错」这种宽松解析判断合法性）。
     */
    static ExportScope resolveExportScope(String snapshotDate, String month) {
        String date = snapshotDate == null ? "" : snapshotDate.trim();
        String mon = month == null ? "" : month.trim();
        if (!date.isEmpty()) {
            DateTimeFormatter fmt = DateTimeFormatter.ISO_LOCAL_DATE;
            try {
                date = LocalDate.parse(date, fmt).format(fmt);
            } catch (java.time.format.DateTimeParseException e) {
                throw new BusinessException("快照日期格式不正确，应为 yyyy-MM-dd");
            }
        }
        if (!mon.isEmpty()) {
            try {
                java.time.YearMonth.parse(mon);
            } catch (java.time.format.DateTimeParseException e) {
                throw new BusinessException("月份格式不正确，应为 yyyy-MM");
            }
        }
        if (date.isEmpty() && mon.isEmpty()) {
            throw new BusinessException("导出库存快照必须指定快照日期或月份（不传参数的全表导出已禁用）");
        }
        return new ExportScope(date, mon);
    }

    @RequestMapping("loadAll")
    public DataGridView loadAll(String snapshotDate, String month, String keyword,
                                Integer page, Integer limit) {
        // ⚠ 本控制器接口的 RBAC 由 SaTokenConfigure 统一拦截，映射关系（v1.8.4 起，v1.8.21 扩）：
        //   loadAll / loadAllDates / loadMonths        → inventorySnapshot:view
        //   generateSnapshot                            → inventorySnapshot:create   （写库）
        //   exportSnapshot                              → inventorySnapshot:export
        //   deleteSnapshot                              → inventorySnapshot:delete   （高危写库）
        // 多数动作名不含通用 CRUD 关键词，必须在 SPECIAL_ACTIONS 中显式声明，
        // 否则一律 fallback 成 inventorySnapshot:view —— 写库接口只要"查看"权限即可调用。
        // 改动本控制器的 @RequestMapping 方法名时，务必同步检查那张映射表。
        // 防御 page/limit 为空：前端未传或传 null 时走默认分页，避免 Long.valueOf(null) 抛 NPE
        long safePage = PaginationUtil.safePage(page);
        long safeLimit = PaginationUtil.safeLimit(limit, 10);
        // A-01 第二批：page/limit 夹紧仍留 Controller（输入边界），查询条件下沉 Service。
        // v1.8.21 的 month 前缀与 v1.8.32 的 keyword LIKE 转义语义一并迁移，
        // 导出端点的范围闸门/LIMIT/行数上限不受影响。
        InventorySnapshotVo vo = new InventorySnapshotVo();
        vo.setSnapshotDate(snapshotDate);
        vo.setMonth(month);
        vo.setKeyword(keyword);
        IPage<InventorySnapshot> ipage = inventorySnapshotService.pageByCondition(safePage, safeLimit, vo);
        return new DataGridView(ipage.getTotal(), ipage.getRecords());
    }

    @RequestMapping("loadAllDates")
    public DataGridView loadAllDates() {
        List<String> dates = inventorySnapshotService.loadAllSnapshotDates();
        return new DataGridView(Long.valueOf(dates.size()), dates);
    }

    /**
     * v1.8.21 月末库存快照管理页 · 月度摘要列表（每行 = 一个快照日期）。
     *
     * @param month 月份筛选（yyyy-MM，可空 = 全部月份）
     */
    @RequestMapping("loadMonths")
    public DataGridView loadMonths(String month) {
        List<Map<String, Object>> rows =
                inventorySnapshotService.loadMonthSummaries(month != null ? month.trim() : null);
        return new DataGridView(Long.valueOf(rows.size()), rows);
    }

    /**
     * v1.8.21 管理页 · 按快照日期删除整期快照。
     *
     * <p>快照是历史月末留档，删除后无法由当前库存重算，属高危操作：
     * ① 后端要求独立权限码 inventorySnapshot:delete（默认仅授管理员角色）；
     * ② 前端二次确认并回显行数与总金额；
     * ③ 删除动作写操作日志（Service 层 log.info）。
     */
    @RequestMapping("deleteSnapshot")
    public ResultObj deleteSnapshot(String snapshotDate) {
        try {
            if (snapshotDate == null || snapshotDate.trim().isEmpty()) {
                return new ResultObj(Constast.ERROR, "快照日期不能为空");
            }
            // 输入校验与 generateSnapshot 同口径：varchar(20) 列不校验会落脏数据
            DateTimeFormatter fmt = DateTimeFormatter.ISO_LOCAL_DATE;
            String date = LocalDate.parse(snapshotDate.trim(), fmt).format(fmt);
            long deleted = inventorySnapshotService.deleteSnapshotByDate(date);
            return new ResultObj(200, "已删除 " + date + " 的库存快照（" + deleted + " 行）");
        } catch (BusinessException e) {
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (java.time.format.DateTimeParseException e) {
            // 与 generateSnapshot 同口径：非法日期给可读提示，而非裸解析异常
            return new ResultObj(Constast.ERROR, "快照日期格式不正确，应为 yyyy-MM-dd");
        } catch (Exception e) {
            log.error("删除库存快照失败", e);
            return new ResultObj(500, "删除库存快照失败: " + e.getMessage());
        }
    }

    @RequestMapping("generateSnapshot")
    public ResultObj generateSnapshot(String snapshotDate) {
        try {
            if (snapshotDate == null || snapshotDate.isEmpty()) {
                snapshotDate = LocalDate.now(clock).format(DateTimeFormatter.ISO_LOCAL_DATE);
            } else {
                // 输入校验：snapshot_date 为 varchar(20)，不校验会把 "abc"/超长串直接落库，
                // 导致后续按日期筛选、导出文件名全部不可用（静默脏数据）。
                DateTimeFormatter fmt = DateTimeFormatter.ISO_LOCAL_DATE;
                try {
                    snapshotDate = LocalDate.parse(snapshotDate.trim(), fmt).format(fmt);
                } catch (Exception ex) {
                    return new ResultObj(Constast.ERROR, "快照日期格式不正确，应为 yyyy-MM-dd");
                }
            }
            inventorySnapshotService.generateMonthlySnapshot(snapshotDate);
            return new ResultObj(200, "库存快照生成成功");
        } catch (BusinessException be) {
            // v1.8.38 L5：generateMonthlySnapshot 的业务校验（如当月快照已存在）穿透到全局，
            // 不再被 catch(Exception) 吞成泄露内部消息的「生成失败: xxx」
            throw be;
        } catch (Exception e) {
            log.error("生成库存快照失败", e);
            return new ResultObj(500, "库存快照生成失败，请稍后重试");
        }
    }

    /**
     * 导出库存快照（Excel），用于月底留档
     *
     * <p>术语：全站统一叫「库存快照」。该页面历史上曾同时出现三种叫法
     * （标题「库存盘点」/ 描述「每月库存快照盘点表」/ 导出「盘存表_」），
     * 与「盘点管理」等真业务单据混淆（月度盘存已于 v1.8.6 下线），v1.8.4 一并收敛。
     */
    @RequestMapping("exportSnapshot")
    public void exportSnapshot(String snapshotDate, String month, HttpServletResponse response) throws IOException {
        // v1.8.53 候选 / D-02：先做参数闸门（在任何响应头写出之前），避免非法请求
        // 得到半截 Excel；再对查询做行数上限，杜绝全表读回内存。
        ExportScope scope = resolveExportScope(snapshotDate, month);
        QueryWrapper<InventorySnapshot> qw = new QueryWrapper<>();
        if (!scope.date.isEmpty()) {
            qw.eq("snapshot_date", scope.date);
        }
        if (!scope.month.isEmpty()) {
            // month 已由 YearMonth.parse 严格校验，只含数字与 '-'，不会引入 LIKE 通配符
            qw.likeRight("snapshot_date", scope.month);
        }
        qw.orderByDesc("stock_quantity");
        qw.last("LIMIT " + (MAX_EXPORT_ROWS + 1));
        List<InventorySnapshot> list = inventorySnapshotService.list(qw);
        if (list.size() > MAX_EXPORT_ROWS) {
            throw new BusinessException("本次导出行数超过 " + MAX_EXPORT_ROWS
                    + " 行上限，请按快照日期或月份拆分导出");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (InventorySnapshot s : list) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("快照日期", s.getSnapshotDate() != null ? s.getSnapshotDate() : "");
            m.put("产品编码", s.getProductcode() != null ? s.getProductcode() : "");
            m.put("备品备件名称", s.getGoodsname() != null ? s.getGoodsname() : "");
            m.put("规格型号", s.getSize() != null ? s.getSize() : "");
            m.put("单位", s.getGoodspackage() != null ? s.getGoodspackage() : "");
            m.put("库存数量", s.getStockQuantity() != null ? s.getStockQuantity() : java.math.BigDecimal.ZERO);
            m.put("单价", s.getPrice() != null ? s.getPrice() : 0);
            m.put("库存金额", s.getStockAmount() != null ? s.getStockAmount() : 0);
            m.put("供应商", s.getProvidername() != null ? s.getProvidername() : "");
            rows.add(m);
        }
        String fileName = "库存快照_" + (!scope.date.isEmpty() ? scope.date : scope.month);
        ExcelUtils.setExcelResponseHeader(response, fileName);
        // try-with-resources：确保异常时也能关闭 writer，避免文件句柄与内存泄漏
        try (ExcelWriter writer = ExcelUtil.getWriter(true)) {
            writer.write(rows, true);
            writer.flush(response.getOutputStream());
        }
    }

}
