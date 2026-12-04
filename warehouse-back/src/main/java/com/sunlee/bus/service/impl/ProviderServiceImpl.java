package com.sunlee.bus.service.impl;

import java.math.BigDecimal;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.mapper.GoodsMapper;
import com.sunlee.bus.mapper.ProviderMapper;
import com.sunlee.bus.service.IProviderService;
import com.sunlee.bus.vo.ProviderVo;
import com.sunlee.sys.common.SqlRowReader;
import com.sunlee.sys.exception.BusinessException;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.Serializable;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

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
public class ProviderServiceImpl extends ServiceImpl<ProviderMapper, Provider> implements IProviderService {

    @Autowired
    private GoodsMapper goodsMapper;

    /** A-01 其余模块：供应商分页查询条件下沉，行为与原 Controller 完全一致。 */
    @Override
    public IPage<Provider> pageByCondition(long pageNo, long limit, ProviderVo vo) {
        return page(new Page<>(pageNo, limit), buildCondition(vo));
    }

    /** 纯函数，供零 DB 单测断言 SQL 语义等价（包级可见）。 */
    static QueryWrapper<Provider> buildCondition(ProviderVo vo) {
        QueryWrapper<Provider> qw = new QueryWrapper<>();
        if (vo != null) {
            qw.like(StringUtils.isNotBlank(vo.getProvidername()), "providername", vo.getProvidername());
            qw.like(StringUtils.isNotBlank(vo.getConnectionperson()), "connectionperson", vo.getConnectionperson());
            qw.like(StringUtils.isNotBlank(vo.getPhone()), "phone", vo.getPhone());
        }
        qw.orderByDesc("id");
        return qw;
    }

    /**
     * 根据供应商id删除供应商
     * @param id    供应商id
     */
    @Override
    public void deleteProviderById(Integer id) {
        if (id == null) {
            throw new BusinessException("供应商ID不能为空");
        }
        // v1.8.20 BUG-02(P3)：幽灵删除假成功——id 不存在时影响 0 行却返回「删除成功」。
        if (this.getById(id) == null) {
            throw new BusinessException("该供应商不存在或已被删除，请刷新列表后重试");
        }
        // v1.7.3（P1 数据损坏修复）：删除供应商前必须校验其**单据引用**。
        // 原实现在供应商名下无商品时走 goods.isEmpty() 分支，直接物理 DELETE
        // bus_inport / bus_outport 单据却不回滚库存 —— 实测「供应商无商品 + 有 2 件入库单」
        // 场景下：入库单被物理删除、库存仍保留，账面与单据永久脱节（账实差 2 件）。
        // 单据是账务凭证，不允许随主数据删除而消失；正确做法是拦截并让用户先处理单据。
        long inports = this.getBaseMapper().countInportByProviderId(id);
        long outports = this.getBaseMapper().countOutportByProviderId(id);
        if (inports + outports > 0) {
            StringBuilder sb = new StringBuilder("该供应商存在业务单据，不能删除：");
            if (inports > 0) {
                sb.append("入库单 ").append(inports).append(" 条；");
            }
            if (outports > 0) {
                sb.append("退货单 ").append(outports).append(" 条；");
            }
            sb.append("请先处理相关单据（可作废/删除单据）后再删除供应商");
            throw new BusinessException(sb.toString());
        }
        // 1) 一次性查出该供应商的所有商品id（避免后续逐条 SELECT）
        QueryWrapper<Goods> queryWrapper = new QueryWrapper<Goods>();
        queryWrapper.eq("providerid", id);
        List<Goods> goods = goodsMapper.selectList(queryWrapper);
        // 库存校验：有库存的商品不允许直接删除供应商（避免库存数据丢失、账实不符）
        List<Goods> stocked = goods.stream()
                .filter(g -> g.getNumber() != null && g.getNumber().signum() > 0)
                .collect(Collectors.toList());
        if (!stocked.isEmpty()) {
            String names = stocked.stream()
                    .map(g -> g.getGoodsname() + "(" + g.getNumber().stripTrailingZeros().toPlainString() + ")")
                    .limit(5)
                    .collect(Collectors.joining("、"));
            throw new BusinessException("该供应商下存在有库存的商品：" + names + "，请先处理库存后再删除");
        }
        // v1.5.3: 补部门结存表（bus_stock）非零校验——number 只是公司总量，
        // 极端情况下 number=0 但各仓位存在正负互抵的非零结存行，物理删除商品后
        // 这些行即成孤儿结存、打破两套账不变量。与 CustomerMapper 删除守卫对齐。
        long nonZeroStock = goodsMapper.countNonZeroStockByProviderId(id);
        if (nonZeroStock > 0) {
            throw new BusinessException("该供应商名下商品存在非零部门结存（" + nonZeroStock + " 行），"
                    + "请先调拨归集库存后再删除");
        }
        // 2) 2026-09-06: 单据引用校验。deleteGoodsByProviderId 是物理 DELETE 商品行，
        //    若商品已被调拨/盘点/领料明细引用，删除后明细 goodsid 悬空（单据商品名渲染为空、
        //    bus_stock 残留孤儿余额）。三个计数由一条 SQL 的三个子查询一次取回。
        if (!goods.isEmpty()) {
            java.util.Map<String, Object> refs = goodsMapper.countGoodsReferencesByProviderId(id);
            long transferItems = SqlRowReader.longOf(refs.get("transferItems"));
            long stocktakingItems = SqlRowReader.longOf(refs.get("stocktakingItems"));
            long requisitionItems = SqlRowReader.longOf(refs.get("requisitionItems"));
            if (transferItems + stocktakingItems + requisitionItems > 0) {
                StringBuilder sb = new StringBuilder("该供应商下的商品已被业务单据引用，不能删除：");
                if (transferItems > 0) {
                    sb.append("调拨明细 ").append(transferItems).append(" 条；");
                }
                if (stocktakingItems > 0) {
                    sb.append("盘点明细 ").append(stocktakingItems).append(" 条；");
                }
                if (requisitionItems > 0) {
                    sb.append("领料明细 ").append(requisitionItems).append(" 条；");
                }
                sb.append("请先处理相关单据后再删除");
                throw new BusinessException(sb.toString());
            }
        }
        if (goods.isEmpty()) {
            // 该供应商无商品：上方单据守卫已确保无入库/退货单，只需删除自身
            this.removeById(id);
            return;
        }
        List<Integer> goodsIds = goods.stream()
                .map(Goods::getId)
                .collect(Collectors.toList());

        // 3) 2026-08-07: 批量软删除商品的销售/退货记录（IN 查询，原逐条 N+1）
        goodsMapper.deleteSaleByGoodsIds(goodsIds);
        goodsMapper.deleteSaleBackByGoodsIds(goodsIds);

        // 4) v1.7.3：不再物理删除该供应商的入库/退货单（凭证丢失 → 账实脱节）。
        // 上方单据守卫已拦截有单据的供应商，走到此处说明单据数为 0，无需任何清理动作。

        // 5) 删除该供应商名下所有商品 + 供应商自身
        this.getBaseMapper().deleteGoodsByProviderId(id);
        this.removeById(id);
    }

}
