package com.sunlee.bus.controller;



import lombok.extern.slf4j.Slf4j;
import cn.hutool.poi.excel.ExcelUtil;
import cn.hutool.poi.excel.ExcelWriter;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.entity.OperationLog;
import com.sunlee.sys.common.PaginationUtil;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.bus.support.ImportBatchSupport;
import com.sunlee.bus.vo.ProviderVo;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.common.ExcelUtils;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * <p>
 * InnoDB free: 9216 kB 前端控制器
 * </p>
 *
 * @author sunlee
 * @since 2026-03-15
 */
@RestController
@RequestMapping("/provider")
@Slf4j
public class ProviderController {

    @Autowired
    private IProviderService providerService;

    @Autowired
    private IOperationLogService operationLogService;

    @Autowired
    private ImportBatchSupport importBatchSupport;

    /**
     * 查询所有的供应商
     * @param providerVo
     * @return
     */
    @RequestMapping("loadAllProvider")
    public DataGridView loadAllProvider(ProviderVo providerVo){
        // A-01 其余模块：page/limit 夹紧留 Controller（输入边界），查询条件下沉 Service
        IPage<Provider> page = providerService.pageByCondition(
                PaginationUtil.safePage(providerVo.getPage()),
                PaginationUtil.safeLimit(providerVo.getLimit(), PaginationUtil.DEFAULT_LIMIT),
                providerVo);
        return new DataGridView(page.getTotal(),page.getRecords());
    }

    /**
     * 添加一个供应商
     * @param providerVo
     * @return
     */
    @RequestMapping("addProvider")
    public ResultObj addProvider(@RequestBody ProviderVo providerVo){
        try {
            providerVo.setAvailable((Integer) Constast.AVAILABLE_TRUE);
            // v1.7.3：供应商名必填 + 不允许重名（重名供应商对账时无法区分）
            if (providerVo.getProvidername() == null || providerVo.getProvidername().trim().isEmpty()) {
                return new ResultObj(Constast.ERROR, "供应商名称不能为空");
            }
            if (providerService.count(new QueryWrapper<Provider>().eq("providername", providerVo.getProvidername().trim())) > 0) {
                return new ResultObj(Constast.ERROR, "供应商名称已存在：" + providerVo.getProvidername().trim());
            }
            providerService.save(providerVo);
            User user = WebUtils.currentUserOrNull();
            operationLogService.record("添加", "供应商管理", "添加供应商: " + providerVo.getProvidername(), user != null ? user.getName() : "未知用户");
            return ResultObj.ADD_SUCCESS;
        } catch (BusinessException be) {
            // v1.8.38 L5：业务校验穿透，避免吞成笼统的「添加失败」
            throw be;
        } catch (Exception e) {
            log.error("操作供应商失败", e);
            return ResultObj.ADD_ERROR;
        }
    }

    /**
     * 修改一个供应商
     * @param providerVo
     * @return
     */
    @RequestMapping("updateProvider")
    public ResultObj updateProvider(@RequestBody ProviderVo providerVo){
        try {
            // v1.8.5（QA 第三轮 F3/F1）：更新校验对齐 addProvider——
            // ① 目标必须存在；② 名称若传入则必填；③ 不允许与其它供应商重名（对账无法区分）。
            if (providerVo.getId() == null || providerService.getById(providerVo.getId()) == null) {
                return new ResultObj(Constast.ERROR, "供应商不存在或已被删除");
            }
            if (providerVo.getProvidername() != null) {
                String name = providerVo.getProvidername().trim();
                if (name.isEmpty()) {
                    return new ResultObj(Constast.ERROR, "供应商名称不能为空");
                }
                long dup = providerService.count(new QueryWrapper<Provider>()
                        .eq("providername", name).ne("id", providerVo.getId()));
                if (dup > 0) {
                    return new ResultObj(Constast.ERROR, "供应商名称已存在：" + name);
                }
                providerVo.setProvidername(name);
            }
            providerService.updateById(providerVo);
            User user = WebUtils.currentUserOrNull();
            operationLogService.record("修改", "供应商管理", "修改供应商: " + providerVo.getProvidername(), user != null ? user.getName() : "未知用户");
            return ResultObj.UPDATE_SUCCESS;
        } catch (BusinessException be) {
            // v1.8.38 L5：业务校验穿透，避免吞成笼统的「修改失败」
            throw be;
        } catch (Exception e) {
            log.error("操作供应商失败", e);
            return ResultObj.UPDATE_ERROR;
        }
    }


    /**
     * 删除一个供应商
     * @param id
     * @return
     */
    @RequestMapping("deleteProvider")
    public ResultObj deleteProvider(Integer id){
        try {
            Provider provider = providerService.getById(id);
            providerService.deleteProviderById(id);
            User user = WebUtils.currentUserOrNull();
            operationLogService.record("删除", "供应商管理", "删除供应商: " + (provider != null ? provider.getProvidername() : "ID=" + id), user != null ? user.getName() : "未知用户");
            return ResultObj.DELETE_SUCCESS;
        } catch (com.sunlee.sys.exception.BusinessException e) {
            // v1.5.3: 删除守卫（有库存商品/被单据引用）的可读文案此前被
            // catch(Exception) 吞成通用"删除失败"。与 CategoryController 同款单独回显
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // v1.8.20 OBS-06(P3)：守卫之外仍有数据库外键兜底拦截的情形
            // （如 bus_goods.providerid / bus_inport.providerid 引用该供应商）。
            // 原被 catch(Exception) 吞成笼统「删除失败」，用户无从得知是谁在引用。
            // 这里识别外键冲突并给出可读原因与处理指引。
            log.warn("删除供应商被外键约束拦截: id={}, {}", id, e.getMostSpecificCause().getMessage());
            return new ResultObj(Constast.ERROR,
                    "该供应商仍被商品或单据引用（数据库外键约束拦截），请先将其关联的商品与单据调整到其他供应商后再删除");
        } catch (Exception e) {
            log.error("操作供应商失败", e);
            return ResultObj.DELETE_ERROR;
        }
    }


    /**
     * 加载所有可用的供应商
     * @return
     */
    @RequestMapping("loadAllProviderForSelect")
    public DataGridView loadAllProviderForSelect(){
        QueryWrapper<Provider> queryWrapper = new QueryWrapper<Provider>();
        queryWrapper.eq("available", Constast.AVAILABLE_TRUE);
        List<Provider> list = providerService.list(queryWrapper);
        return new DataGridView(list);
    }

    /**
     * 供应商 Excel 批量导入。
     * 模板列：供应商名称(必填)、联系人、电话、地址、邮箱、传真、邮编。
     * 校验：名称必填、名称重复（与库中已有供应商重名）、电话格式。
     * 失败行不影响成功行入库。
     * @param body {rows: [[名称,联系人,电话,地址,邮箱,传真,邮编], ...]}
     */
    @RequestMapping("importProvider")
    public ResultObj importProvider(@RequestBody Map<String, Object> body) {
        try {
            @SuppressWarnings("unchecked")
            List<List<String>> rows = (List<List<String>>) body.get("rows");
            if (rows == null || rows.isEmpty()) {
                return new ResultObj(Constast.ERROR, "没有可导入的数据");
            }
            // 预加载全部供应商名，避免逐行查库
            Set<String> existingNames = providerService.list().stream()
                    .map(Provider::getProvidername)
                    .filter(n -> n != null && !n.isEmpty())
                    .collect(Collectors.toSet());
            Set<String> batchSeen = new java.util.HashSet<>(); // 本次导入内去重

            int success = 0, fail = 0;
            List<Map<String, Object>> errors = new ArrayList<>();
            User user = WebUtils.currentUserOrNull();
            String operator = user != null ? user.getName() : "未知用户";
            // 通过校验、待落库的实体（与 Excel 行号一一对应），循环结束后统一分块批量写入
            List<Provider> pending = new ArrayList<>();
            List<Integer> pendingRows = new ArrayList<>();

            for (int i = 0; i < rows.size(); i++) {
                List<String> r = rows.get(i);
                int excelRow = i + 2; // 第1行为表头
                String name = ExcelUtils.cellStr(r, 0);
                String connectionperson = ExcelUtils.cellStr(r, 1);
                String phone = ExcelUtils.cellStr(r, 2);
                String address = ExcelUtils.cellStr(r, 3);
                String email = ExcelUtils.cellStr(r, 4);
                String fax = ExcelUtils.cellStr(r, 5);
                String zip = ExcelUtils.cellStr(r, 6);
                String err = null;
                if (name.isEmpty()) {
                    err = "供应商名称不能为空";
                } else if (existingNames.contains(name) || batchSeen.contains(name)) {
                    err = "供应商名称【" + name + "】已存在";
                } else if (!phone.isEmpty() && !phone.matches("^[0-9+\\-\\s()]{5,20}$")) {
                    err = "电话格式不正确：" + phone;
                }
                if (err != null) {
                    fail++;
                    Map<String, Object> e = new LinkedHashMap<>();
                    e.put("row", excelRow);
                    e.put("msg", err);
                    errors.add(e);
                    continue;
                }
                Provider p = new Provider();
                p.setProvidername(name);
                p.setConnectionperson(connectionperson);
                p.setPhone(phone);
                p.setAddress(address);
                p.setEmail(email);
                p.setFax(fax);
                p.setZip(zip);
                p.setAvailable((Integer) Constast.AVAILABLE_TRUE);
                // 入队即占名：同批后续重名行据此判「已存在」，与逐行写入时的判定时机保持一致
                batchSeen.add(name);
                pending.add(p);
                pendingRows.add(excelRow);
            }

            // 分块批量落库（失败自动退化为逐行，错误定位精度与优化前完全相同）
            ImportBatchSupport.Outcome outcome = importBatchSupport.saveInChunks(
                    pending, pendingRows,
                    chunk -> providerService.saveBatch(chunk),
                    (entity, row) -> providerService.save(entity));
            success += outcome.getSuccess();
            for (ImportBatchSupport.RowError rowError : outcome.getErrors()) {
                fail++;
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("row", rowError.getRow());
                e.put("msg", rowError.getMessage());
                errors.add(e);
            }

            // 操作日志（汇总一条）
            if (success > 0) {
                operationLogService.record("导入", "供应商管理", "Excel 导入供应商，成功 " + success + " 条，失败 " + fail + " 条", operator);
            }

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("success", success);
            data.put("fail", fail);
            data.put("errors", errors);
            ResultObj result = new ResultObj(Constast.OK, "导入完成：成功 " + success + " 条，失败 " + fail + " 条");
            result.setData(data);
            return result;
        } catch (BusinessException e) {
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("供应商导入失败", e);
            return new ResultObj(Constast.ERROR, "导入失败，请稍后重试");
        }
    }

    /**
     * 供应商 Excel 导入模板下载。
     */
    @RequestMapping("exportProviderTemplate")
    public void exportProviderTemplate(HttpServletResponse response) throws IOException {
        ExcelUtils.setExcelResponseHeader(response, "供应商导入模板");
        List<String> headers = java.util.Arrays.asList("供应商名称", "联系人", "电话", "地址", "邮箱", "传真", "邮编");
        // try-with-resources：确保异常时也能关闭 writer，避免文件句柄与内存泄漏
        try (ExcelWriter writer = ExcelUtil.getWriter(true)) {
            writer.writeRow(headers, true);
            writer.flush(response.getOutputStream());
        }
    }

}

