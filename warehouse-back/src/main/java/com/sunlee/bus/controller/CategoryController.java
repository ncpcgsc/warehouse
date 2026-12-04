package com.sunlee.bus.controller;


import lombok.extern.slf4j.Slf4j;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.entity.Category;
import com.sunlee.sys.common.PaginationUtil;
import com.sunlee.bus.entity.OperationLog;
import com.sunlee.bus.service.ICategoryService;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.vo.CategoryVo;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.Date;
import java.util.List;

@RestController
@RequestMapping("/category")
@Slf4j
public class CategoryController {

    @Autowired
    private ICategoryService categoryService;

    @Autowired
    private IOperationLogService operationLogService;

    @RequestMapping("loadAllCategory")
    public DataGridView loadAllCategory(CategoryVo categoryVo) {
        // A-01 其余模块：page/limit 夹紧仍留 Controller（输入边界），查询条件下沉 Service
        IPage<Category> page = categoryService.pageByCondition(
                PaginationUtil.safePage(categoryVo.getPage()),
                PaginationUtil.safeLimit(categoryVo.getLimit(), PaginationUtil.DEFAULT_LIMIT),
                categoryVo);
        return new DataGridView(page.getTotal(), page.getRecords());
    }

    @RequestMapping("addCategory")
    public ResultObj addCategory(@RequestBody CategoryVo categoryVo) {
        try {
            // v1.8.20 BUG-09(P3)：名称未 trim 后判空，纯空格也能入库 → 下拉出现空白选项。
            // v1.8.20 BUG-12(P3)：分类漏做重名校验（部门/供应商均有）→ 同名分类无法区分。
            String nameErr = validateCategoryName(categoryVo);
            if (nameErr != null) {
                return new ResultObj(Constast.ERROR, nameErr);
            }
            categoryVo.setAvailable((Integer) Constast.AVAILABLE_TRUE);
            categoryService.save(categoryVo);
            User user = WebUtils.currentUserOrNull();
            operationLogService.record("添加", "商品分类", "添加分类: " + categoryVo.getCatename(), user != null ? user.getName() : "未知用户");
            return ResultObj.ADD_SUCCESS;
        } catch (com.sunlee.sys.exception.BusinessException be) {
            // v1.8.38 L5：业务校验（如重名、引用守卫）穿透到全局异常处理器统一翻译，
            // 避免被下面的 catch(Exception) 吞成笼统的「添加失败」
            throw be;
        } catch (Exception e) {
            log.error("操作分类失败", e);
            return ResultObj.ADD_ERROR;
        }
    }

    @RequestMapping("updateCategory")
    public ResultObj updateCategory(@RequestBody CategoryVo categoryVo) {
        try {
            // 与新增同源校验：重命名同样不允许空白与重名（排除自身 id）
            String nameErr = validateCategoryName(categoryVo);
            if (nameErr != null) {
                return new ResultObj(Constast.ERROR, nameErr);
            }
            categoryService.updateById(categoryVo);
            User user = WebUtils.currentUserOrNull();
            operationLogService.record("修改", "商品分类", "修改分类: " + categoryVo.getCatename(), user != null ? user.getName() : "未知用户");
            return ResultObj.UPDATE_SUCCESS;
        } catch (com.sunlee.sys.exception.BusinessException be) {
            // v1.8.38 L5：业务校验穿透，避免吞成笼统的「修改失败」
            throw be;
        } catch (Exception e) {
            log.error("操作分类失败", e);
            return ResultObj.UPDATE_ERROR;
        }
    }

    /**
     * 分类名称校验：trim 后判空 + 重名校验（排除自身）。
     *
     * @return 错误提示；通过时返回 null
     */
    private String validateCategoryName(CategoryVo categoryVo) {
        String name = categoryVo == null ? null : categoryVo.getCatename();
        if (name == null || name.trim().isEmpty()) {
            return "分类名称不能为空";
        }
        // 统一按 trim 后的值落库，避免「A」与「A 」被判成两个不同分类
        String trimmed = name.trim();
        categoryVo.setCatename(trimmed);
        Integer selfId = categoryVo.getId();
        long dup = categoryService.count(new QueryWrapper<Category>()
                .eq("catename", trimmed)
                .ne(selfId != null, "id", selfId));
        if (dup > 0) {
            return "分类名称【" + trimmed + "】已存在，请勿重复添加";
        }
        return null;
    }

    @RequestMapping("deleteCategory")
    public ResultObj deleteCategory(Integer id) {
        try {
            Category category = categoryService.getById(id);
            categoryService.deleteCategoryById(id);
            User user = WebUtils.currentUserOrNull();
            operationLogService.record("删除", "商品分类", "删除分类: " + (category != null ? category.getCatename() : "ID=" + id), user != null ? user.getName() : "未知用户");
            return ResultObj.DELETE_SUCCESS;
        } catch (com.sunlee.sys.exception.BusinessException e) {
            // 业务校验（存在引用商品）直接回显可读原因；统一异常兜底会把文案吞成"系统繁忙"
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("操作分类失败", e);
            return ResultObj.DELETE_ERROR;
        }
    }

    @RequestMapping("loadAllCategoryForSelect")
    public DataGridView loadAllCategoryForSelect() {
        QueryWrapper<Category> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("available", Constast.AVAILABLE_TRUE);
        List<Category> list = categoryService.list(queryWrapper);
        return new DataGridView(list);
    }
}
