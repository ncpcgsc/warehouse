package com.sunlee.bus.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sunlee.bus.entity.Category;
import com.sunlee.bus.mapper.CategoryMapper;
import com.sunlee.bus.mapper.GoodsMapper;
import com.sunlee.bus.service.ICategoryService;
import com.sunlee.bus.vo.CategoryVo;
import com.sunlee.sys.exception.BusinessException;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class CategoryServiceImpl extends ServiceImpl<CategoryMapper, Category> implements ICategoryService {

    @Autowired
    private GoodsMapper goodsMapper;

    /** A-01 其余模块：分类分页查询条件下沉，行为与原 Controller 完全一致。 */
    @Override
    public IPage<Category> pageByCondition(long pageNo, long limit, CategoryVo vo) {
        return page(new Page<>(pageNo, limit), buildCondition(vo));
    }

    /** 纯函数，供零 DB 单测断言下沉前后 SQL 语义等价（包级可见，非对外 API）。 */
    static QueryWrapper<Category> buildCondition(CategoryVo vo) {
        QueryWrapper<Category> qw = new QueryWrapper<>();
        if (vo != null) {
            qw.like(StringUtils.isNotBlank(vo.getCatename()), "catename", vo.getCatename());
        }
        qw.orderByDesc("id");
        return qw;
    }

    /**
     * 按 id 删除分类：先校验引用，再删除。
     *
     * <p>原实现直接 {@code removeById}，删除后仍挂在该分类下的商品
     * （{@code bus_goods.categoryid} 指向已不存在的行）会变成"分类为空"的悬空数据，
     * 前端商品列表与分类筛选会出现空白列、按分类过滤查不到商品等静默异常。
     * 与 {@code CustomerServiceImpl#deleteCustomerById}、
     * {@code ProviderServiceImpl#deleteProviderById} 保持一致的"先校验引用后删除"策略。
     *
     * @param id 分类id
     */
    @Override
    public void deleteCategoryById(Integer id) {
        if (id == null) {
            throw new BusinessException("分类ID不能为空");
        }
        // v1.8.20 BUG-11(P3)：幽灵删除假成功——id 不存在时影响 0 行却返回「删除成功」。
        if (this.getById(id) == null) {
            throw new BusinessException("该分类不存在或已被删除，请刷新列表后重试");
        }
        long refGoods = goodsMapper.countGoodsByCategoryId(id);
        if (refGoods > 0) {
            throw new BusinessException("该分类下存在 " + refGoods + " 个商品，请先调整这些商品的分类后再删除");
        }
        this.removeById(id);
    }
}
