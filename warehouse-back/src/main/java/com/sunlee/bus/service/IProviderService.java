package com.sunlee.bus.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sunlee.bus.entity.Provider;
import com.baomidou.mybatisplus.extension.service.IService;
import com.sunlee.bus.vo.ProviderVo;

/**
 * <p>
 * InnoDB free: 9216 kB 服务类
 * </p>
 *
 * @author sunlee
 * @since 2026-03-15
 */
public interface IProviderService extends IService<Provider> {

    /** A-01 其余模块：供应商分页查询条件下沉（行为与原 Controller 完全一致）。 */
    IPage<Provider> pageByCondition(long pageNo, long limit, ProviderVo vo);

    /**
     * 根据供应商ID删除供应商
     * @param id
     */
    void deleteProviderById(Integer id);
}
