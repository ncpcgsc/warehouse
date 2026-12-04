package com.sunlee.bus.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.mapper.CustomerMapper;
import com.sunlee.bus.mapper.GoodsMapper;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.vo.CustomerVo;
import com.sunlee.sys.cache.CachePool;
import com.sunlee.sys.cache.CacheTxSupport;
import com.sunlee.sys.exception.BusinessException;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.Serializable;
import java.util.Collection;

/**
 * <p>
 * InnoDB free: 9216 kB 服务实现类
 * </p>
 *
 * @author sunlee
 * @since 2026-03-15
 */
@Service
@Transactional
public class CustomerServiceImpl extends ServiceImpl<CustomerMapper, Customer> implements ICustomerService {

    @Autowired
    private GoodsMapper goodsMapper;

    /** A-01 其余模块：客户分页查询条件下沉，行为与原 Controller 完全一致。 */
    @Override
    public IPage<Customer> pageByCondition(long pageNo, long limit, CustomerVo vo) {
        return page(new Page<>(pageNo, limit), buildCondition(vo));
    }

    /** 纯函数，供零 DB 单测断言 SQL 语义等价（包级可见）。 */
    static QueryWrapper<Customer> buildCondition(CustomerVo vo) {
        QueryWrapper<Customer> qw = new QueryWrapper<>();
        if (vo != null) {
            qw.like(StringUtils.isNotBlank(vo.getCustomername()), "customername", vo.getCustomername());
            qw.like(StringUtils.isNotBlank(vo.getConnectionperson()), "connectionperson", vo.getConnectionperson());
            qw.like(StringUtils.isNotBlank(vo.getPhone()), "phone", vo.getPhone());
        }
        qw.orderByDesc("id");
        return qw;
    }

    /**
     * 根据客户id删除客户
     * @param id    客户id
     */
    @Override
    public void deleteCustomerById(Integer id) {
        if (id == null) {
            throw new BusinessException("部门ID不能为空");
        }
        // v1.8.20 BUG-02(P3)：幽灵删除假成功——id 不存在时影响 0 行却返回「删除成功」。
        if (this.getById(id) == null) {
            throw new BusinessException("该部门不存在或已被删除，请刷新列表后重试");
        }
        // 库存校验：该部门存在未删除的出库流水（库存已扣减），直接删除会导致账实不符
        long openSales = goodsMapper.countSaleByCustomerId(id);
        if (openSales > 0) {
            throw new BusinessException("该部门存在 " + openSales + " 条未处理的出库流水，请先处理后再删除");
        }
        // 2026-09-06: 补齐另三类引用校验。原实现只校验出库流水，部门被删后
        // ① bus_stock 结存行残留 → 孤儿库存，任何界面都查不到（账实不符且不可追溯）；
        // ② bus_requisition 出库申请单 / ③ bus_transfer 调拨单 的 customerid 指向不存在的部门
        //    → 列表页部门名渲染为空字符串，业务流程上呈现"来源不明的单据"。
        // 三类均为静默数据损坏，故与出库流水一致采用"先校验引用，后删除"。
        long nonZeroStock = this.getBaseMapper().countNonZeroStockByCustomerId(id);
        if (nonZeroStock > 0) {
            throw new BusinessException("该部门仍有 " + nonZeroStock + " 项非零库存结存，"
                    + "请先通过调拨/盘点将库存清零后再删除");
        }
        long requisitions = this.getBaseMapper().countRequisitionByCustomerId(id);
        if (requisitions > 0) {
            throw new BusinessException("该部门存在 " + requisitions + " 张出库申请单，请先处理后再删除");
        }
        long transfers = this.getBaseMapper().countTransferByCustomerId(id);
        if (transfers > 0) {
            throw new BusinessException("该部门存在 " + transfers + " 张调拨单（调出或调入），请先处理后再删除");
        }
        // v1.8.20 BUG-04(P2)：部门是物理删、单据是逻辑删，物理删部门会让「已软删」的
        // 历史单据 customerid 悬空（LEFT JOIN 查不到部门）。这里补最后一道闸：
        // 只要该部门还留有任意历史单据（含已软删），就拒绝删除，避免静默数据损坏。
        long historyDocs = this.getBaseMapper().countHistoryDocByCustomerId(id);
        if (historyDocs > 0) {
            throw new BusinessException("该部门存在 " + historyDocs + " 张历史单据（含已删除单据），"
                    + "删除会使这些单据失去部门归属，如需停用请改为调整部门状态");
        }
        //根据客户id删除商品销售
        goodsMapper.deleteSaleByCustomerId(id);
        //根据客户id删除商品销售退货
        goodsMapper.deleteSaleBackByCustomerId(id);
        this.removeById(id);
        // v1.8.51 / CON-06：this.removeById 是自调用，绕过 cacheCustomerDelete 通知，
        // 删除后 "customer:<id>" 仍在缓存中（TTL 30min），getById 会返回幽灵实体。
        // 显式登记提交后失效；本类为 @Transactional，回滚时不触发，语义与 DB 一致。
        CacheTxSupport.evictAfterCommit(CachePool.CACHE_CONTAINER, "customer:" + id);
    }
}
