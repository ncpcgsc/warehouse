package com.sunlee.bus.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.entity.Category;
import com.sunlee.bus.service.ICategoryService;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.vo.CategoryVo;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ResultObj;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 1（I-1）：CategoryController 端点行为直连单测（不启 Spring / 不连 DB）。
 * 覆盖：分页委托、名称 trim 判空、重名校验、成功写库 + 操作日志（无登录态兜底"未知用户"）。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("CategoryController：名称校验 / 重名校验 / 日志兜底")
class CategoryControllerBehaviorTest {

    @Mock
    private ICategoryService categoryService;

    @Mock
    private IOperationLogService operationLogService;

    @InjectMocks
    private CategoryController controller;

    @Test
    void loadAllCategory_returnsPagedRecords() {
        Page<Category> page = new Page<>(1, 10);
        Category c = new Category();
        c.setCatename("轴承");
        page.setRecords(List.of(c));
        page.setTotal(1L);
        when(categoryService.pageByCondition(anyLong(), anyLong(), any(CategoryVo.class))).thenReturn(page);

        DataGridView view = controller.loadAllCategory(new CategoryVo());

        assertEquals(1L, view.getCount());
        assertEquals(List.of(c), view.getData());
    }

    @Test
    void addCategory_rejectsNullOrBlankName() {
        CategoryVo blank = new CategoryVo();
        blank.setCatename("   ");

        ResultObj r1 = controller.addCategory(new CategoryVo());
        ResultObj r2 = controller.addCategory(blank);

        assertEquals(Constast.ERROR, r1.getCode());
        assertEquals(Constast.ERROR, r2.getCode());
        assertEquals("分类名称不能为空", r2.getMsg());
        verify(categoryService, never()).save(any());
    }

    @Test
    void addCategory_rejectsDuplicateName() {
        when(categoryService.count(any(QueryWrapper.class))).thenReturn(1L);
        CategoryVo vo = new CategoryVo();
        vo.setCatename(" 轴承 ");

        ResultObj r = controller.addCategory(vo);

        assertEquals(Constast.ERROR, r.getCode());
        assertEquals("分类名称【轴承】已存在，请勿重复添加", r.getMsg());
        verify(categoryService, never()).save(any());
    }

    @Test
    void addCategory_trimsNameAndWritesLog() {
        when(categoryService.count(any(QueryWrapper.class))).thenReturn(0L);
        CategoryVo vo = new CategoryVo();
        vo.setCatename(" 轴承 ");

        ResultObj r = controller.addCategory(vo);

        assertSame(ResultObj.ADD_SUCCESS, r);
        assertEquals("轴承", vo.getCatename());
        assertEquals(Constast.AVAILABLE_TRUE, vo.getAvailable());
        verify(categoryService).save(vo);
        verify(operationLogService).record("添加", "商品分类", "添加分类: 轴承", "未知用户");
    }

    @Test
    void updateCategory_duplicateRejected_andSuccessDelegates() {
        when(categoryService.count(any(QueryWrapper.class))).thenReturn(1L);
        CategoryVo dup = new CategoryVo();
        dup.setId(5);
        dup.setCatename("轴承");
        assertEquals(Constast.ERROR, controller.updateCategory(dup).getCode());
        verify(categoryService, never()).updateById(any());

        when(categoryService.count(any(QueryWrapper.class))).thenReturn(0L);
        CategoryVo ok = new CategoryVo();
        ok.setId(5);
        ok.setCatename(" 轴承 ");
        assertSame(ResultObj.UPDATE_SUCCESS, controller.updateCategory(ok));
        assertEquals("轴承", ok.getCatename());
        verify(categoryService).updateById(ok);
        verify(operationLogService).record("修改", "商品分类", "修改分类: 轴承", "未知用户");
    }

    @Test
    void deleteCategory_logsNameWhenFound_andIdFallbackWhenMissing() {
        Category c = new Category();
        c.setCatename("轴承");
        when(categoryService.getById(7)).thenReturn(c);

        assertSame(ResultObj.DELETE_SUCCESS, controller.deleteCategory(7));
        verify(categoryService).deleteCategoryById(7);
        verify(operationLogService).record("删除", "商品分类", "删除分类: 轴承", "未知用户");

        when(categoryService.getById(9)).thenReturn(null);
        controller.deleteCategory(9);
        verify(operationLogService).record("删除", "商品分类", "删除分类: ID=9", "未知用户");
    }

    @Test
    void loadAllCategoryForSelect_returnsList() {
        List<Category> list = List.of(new Category());
        when(categoryService.list(any(QueryWrapper.class))).thenReturn(list);

        DataGridView view = controller.loadAllCategoryForSelect();

        assertEquals(list, view.getData());
        assertEquals(0L, view.getCount());
    }
}
