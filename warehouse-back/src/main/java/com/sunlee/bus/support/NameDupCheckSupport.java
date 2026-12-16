package com.sunlee.bus.support;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * v1.8.84 / P3：基础档案（供应商 / 部门 / 商品分类）名称重复校验的统一入口。
 *
 * <p>此前 ProviderController、CustomerController、CategoryController 各自手写
 * {@code service.count(new QueryWrapper<>().eq(列, 名称)[.ne("id", 自身)])}，
 * 五处写法仅列名不同。口径统一为：按列精确匹配 trim 后的名称，{@code excludeId} 非空时排除自身。
 * 查询条件与各处原实现逐字等价，行为不变。
 */
public final class NameDupCheckSupport {

    private NameDupCheckSupport() {
    }

    /**
     * @param service    档案 service
     * @param column     名称列（如 providername）
     * @param name       已 trim 的名称
     * @param excludeId  需要排除的自身 id；null 表示不排除（新增场景）
     * @return 是否存在同名记录
     */
    public static <T> boolean exists(IService<T> service, String column, String name, Integer excludeId) {
        QueryWrapper<T> qw = new QueryWrapper<T>().eq(column, name);
        if (excludeId != null) {
            qw.ne("id", excludeId);
        }
        return service.count(qw) > 0;
    }
}
