package com.sunlee.bus.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.sunlee.bus.entity.Category;
import com.sunlee.bus.vo.CategoryVo;

public interface ICategoryService extends IService<Category> {

    /** A-01 其余模块：分类分页查询条件下沉（行为与原 Controller 完全一致）。 */
    IPage<Category> pageByCondition(long pageNo, long limit, CategoryVo vo);

    /**
     * 按 id 删除商品分类（删除前校验是否仍被商品引用）。
     *
     * @param id 分类id
     * @throws com.sunlee.sys.exception.BusinessException 仍存在引用该分类的商品时抛出
     */
    void deleteCategoryById(Integer id);
}
