package com.sunlee.bus.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sunlee.bus.entity.Customer;
import com.baomidou.mybatisplus.extension.service.IService;
import com.sunlee.bus.vo.CustomerVo;

/**
 * <p>
 * InnoDB free: 9216 kB 服务类
 * </p>
 *
 * @author sunlee
 * @since 2026-03-15
 */
public interface ICustomerService extends IService<Customer> {

    /** A-01 其余模块：客户分页查询条件下沉（行为与原 Controller 完全一致）。 */
    IPage<Customer> pageByCondition(long pageNo, long limit, CustomerVo vo);

    /**
     * 根据客户id删除客户
     * @param id    客户id
     */
    void deleteCustomerById(Integer id);
}
