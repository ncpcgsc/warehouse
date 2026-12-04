package com.sunlee.bus.service;

import com.sunlee.bus.entity.Inport;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.sunlee.bus.vo.InportVo;

/**
 * <p>
 * InnoDB free: 9216 kB; (`providerid`) REFER `warehouse/bus_provider`(`id`); (`goo 服务类
 * </p>
 *
 * @author sunlee
 * @since 2026-04-01
 */
import java.util.List;

public interface IInportService extends IService<Inport> {

    /** A-01 第二批：进货分页查询条件下沉（导出端点仍保留原 QueryWrapper）。 */
    IPage<Inport> pageByCondition(long pageNo, long limit, InportVo vo);

    /**
     * 删除进货记录并级联删除相关退货记录
     * @param id 进货单ID
     */
    void deleteInport(String id);

    /**
     * v1.8.33 <b>按月份导入</b>：先清空本次涉及月份的全部入库单据（软删 + 净额冲销库存），
     * 再逐行写入新数据。
     *
     * <p><b>原子性</b>：清空与写入在<b>同一事务</b>内完成（本实现类的类级
     * {@code @Transactional}）。任一行写入失败即整批回滚 ——
     * 绝不会出现「旧的已清空、新的没导进」的丢数据中间态。
     *
     * <p><b>净额口径</b>：每张被清空单据按 {@code 入库数量 − 已退货数量} 冲销，
     * 与 {@link #deleteInport(String)} 完全一致，避免已退货部分被重复扣减。
     *
     * @param rows 待写入的入库单；每行的 {@code month} 必须已解析为合法月份
     * @return 本次被清空的历史入库单行数（0 表示该月份原本无数据）
     * @throws com.sunlee.sys.exception.BusinessException 月份非法 / 涉及月份数超上限 /
     *                                                    并发冲突 / 任一行校验失败（整批回滚）
     */
    int importReplaceByMonths(List<Inport> rows);

    /**
     * v1.8.9 多商品入库：同一供应商一次性入库多种商品。
     * 在同一事务内逐行落 bus_inport（每行一张 RK 单，逐行走 {@link #save(Inport)}
     * 的全量校验 + adjustStock 记账），行间共享批次号 batchno。
     *
     * @param vo       批次提交体（供应商/付款方式/入库时间/备注 + 明细行）
     * @param operator 操作人姓名
     * @return 批次号（PC+时间戳+序号）
     * @throws com.sunlee.sys.exception.BusinessException 任一行校验失败（整批回滚）
     */
    String saveMultiGoodsBatch(com.sunlee.bus.vo.InportBatchVo vo, String operator);
}
