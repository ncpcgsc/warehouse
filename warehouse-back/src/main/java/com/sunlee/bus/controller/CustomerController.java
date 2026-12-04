package com.sunlee.bus.controller;



import lombok.extern.slf4j.Slf4j;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.entity.Customer;
import com.sunlee.sys.common.PaginationUtil;
import com.sunlee.bus.entity.OperationLog;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.vo.CustomerVo;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;
import java.util.Date;
import java.util.List;

/**
 * <p>
 * InnoDB free: 9216 kB 前端控制器
 * </p>
 *
 * @author sunlee
 * @since 2026-03-15
 */
@RestController
@RequestMapping("/customer")
@Slf4j
public class CustomerController {

    @Autowired
    private ICustomerService customerService;

    @Autowired
    private IOperationLogService operationLogService;

    /**
     * 查询所有的客户
     * @param customerVo
     * @return
     */
    @RequestMapping("loadAllCustomer")
    public DataGridView loadAllCustomer(CustomerVo customerVo){
        // A-01 其余模块：page/limit 夹紧留 Controller（输入边界），查询条件下沉 Service
        IPage<Customer> page = customerService.pageByCondition(
                PaginationUtil.safePage(customerVo.getPage()),
                PaginationUtil.safeLimit(customerVo.getLimit(), PaginationUtil.DEFAULT_LIMIT),
                customerVo);
        return new DataGridView(page.getTotal(),page.getRecords());
    }

    /**
     * 添加一个客户
     * @param customerVo
     * @return
     */
    @RequestMapping("addCustomer")
    public ResultObj addCustomer(@RequestBody CustomerVo customerVo){
        try {
            // v1.5.3: bus_customer.available 列无默认值——不显式设置时新增部门 available=NULL，
            // 在 loadAllCustomerForSelect（eq available=1）中"凭空消失"。与 addCategory/addProvider 对齐
            customerVo.setAvailable((Integer) Constast.AVAILABLE_TRUE);
            // v1.7.3：部门名必填 + 不允许重名（重名会让单据选择与部门汇总出现歧义）
            if (customerVo.getCustomername() == null || customerVo.getCustomername().trim().isEmpty()) {
                return new ResultObj(Constast.ERROR, "部门名称不能为空");
            }
            if (customerService.count(new QueryWrapper<Customer>().eq("customername", customerVo.getCustomername().trim())) > 0) {
                return new ResultObj(Constast.ERROR, "部门名称已存在：" + customerVo.getCustomername().trim());
            }
            customerService.save(customerVo);
            User user = WebUtils.currentUserOrNull();
            operationLogService.record("添加", "客户管理", "添加客户: " + customerVo.getCustomername(), user != null ? user.getName() : "未知用户");
            return ResultObj.ADD_SUCCESS;
        } catch (com.sunlee.sys.exception.BusinessException be) {
            // v1.8.38 L5：业务校验穿透，避免吞成笼统的「添加失败」
            throw be;
        } catch (Exception e) {
            log.error("操作部门/客户失败", e);
            return ResultObj.ADD_ERROR;
        }
    }

    /**
     * 修改一个客户
     * @param customerVo
     * @return
     */
    @RequestMapping("updateCustomer")
    public ResultObj updateCustomer(@RequestBody CustomerVo customerVo){
        try {
            // v1.8.5（QA 第三轮 F3/F1）：更新校验对齐 addCustomer——
            // ① 目标必须存在（原实现幽灵 id 影响应 0 行仍返回"修改成功"）；
            // ② 名称若传入则必填（空串名会让单据/报表部门列渲染为空白）；
            // ③ 不允许与其它部门重名（重名让单据选择与部门汇总出现歧义）。
            if (customerVo.getId() == null || customerService.getById(customerVo.getId()) == null) {
                return new ResultObj(Constast.ERROR, "部门不存在或已被删除");
            }
            if (customerVo.getCustomername() != null) {
                String name = customerVo.getCustomername().trim();
                if (name.isEmpty()) {
                    return new ResultObj(Constast.ERROR, "部门名称不能为空");
                }
                long dup = customerService.count(new QueryWrapper<Customer>()
                        .eq("customername", name).ne("id", customerVo.getId()));
                if (dup > 0) {
                    return new ResultObj(Constast.ERROR, "部门名称已存在：" + name);
                }
                customerVo.setCustomername(name);
            }
            customerService.updateById(customerVo);
            User user = WebUtils.currentUserOrNull();
            operationLogService.record("修改", "客户管理", "修改客户: " + customerVo.getCustomername(), user != null ? user.getName() : "未知用户");
            return ResultObj.UPDATE_SUCCESS;
        } catch (com.sunlee.sys.exception.BusinessException be) {
            // v1.8.38 L5：业务校验穿透，避免吞成笼统的「修改失败」
            throw be;
        } catch (Exception e) {
            log.error("操作部门/客户失败", e);
            return ResultObj.UPDATE_ERROR;
        }
    }

    /**
     * 删除一个客户
     * @param id 客户的ID
     * @return
     */
    @RequestMapping(value = "deleteCustomer",method = RequestMethod.DELETE)
    public ResultObj deleteCustomer(Integer id){
        try {
            Customer customer = customerService.getById(id);
            customerService.deleteCustomerById(id);
            User user = WebUtils.currentUserOrNull();
            operationLogService.record("删除", "客户管理", "删除客户: " + (customer != null ? customer.getCustomername() : "ID=" + id), user != null ? user.getName() : "未知用户");
            return ResultObj.DELETE_SUCCESS;
        } catch (com.sunlee.sys.exception.BusinessException e) {
            // v1.5.3: 删除守卫（出库流水/非零库存/领料/调拨引用）的可读文案此前被
            // catch(Exception) 吞成通用"删除失败"。与 CategoryController 同款单独回显
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("删除部门/客户失败", e);
            return ResultObj.DELETE_ERROR;
        }
    }


    /**
     * 加载所有客户的下拉列表
     * @return
     */
    @RequestMapping("loadAllCustomerForSelect")
    public DataGridView loadAllCustomerForSelect(){
        QueryWrapper<Customer> queryWrapper = new QueryWrapper<Customer>();
        queryWrapper.eq("available", Constast.AVAILABLE_TRUE);
        List<Customer> list = customerService.list(queryWrapper);
        return new DataGridView(list);
    }

}

