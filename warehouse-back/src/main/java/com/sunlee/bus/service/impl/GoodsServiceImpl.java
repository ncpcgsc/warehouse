package com.sunlee.bus.service.impl;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.enums.StockChangeTypeEnum;
import com.sunlee.bus.mapper.BusStockMapper;
import com.sunlee.bus.mapper.CustomerMapper;
import com.sunlee.bus.mapper.GoodsMapper;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.sys.common.SqlRowReader;
import com.sunlee.sys.cache.CachePool;
import com.sunlee.sys.cache.CacheTxSupport;
import com.sunlee.sys.exception.BusinessException;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.bus.vo.GoodsVo;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * <p>
 * InnoDB free: 9216 kB; (`providerid`) REFER `warehouse/bus_provider`(`id`) 服务实现类
 * </p>
 *
 * @author sunlee
 * @since 2026-03-20
 */
@Service
@Slf4j
public class GoodsServiceImpl extends ServiceImpl<GoodsMapper, Goods> implements IGoodsService {

    /**
     * 2026-08-10: 库存原子调整重试次数。
     * MariaDB/MySQL InnoDB 在并发 UPDATE 同一行时偶尔抛 ER_CHECKREAD (1020, HY000)
     * —— "Record has changed since last read"。这是 InnoDB 的乐观冲突，非致命错误，
     * 重试即可。3 次足够覆盖 99% 场景。
     */
    private static final int ADJUST_STOCK_MAX_RETRIES = 3;



    /**
     * v1.8.52 / C-02：库存加锁顺序契约守卫。
     *
     * <p>{@code required = false}：本类存在被直接 {@code new} 出来做纯单元测试的用法，
     * 那时 Spring 不注入、字段为 null。守卫只做「观测 + 可选严格拦截」，
     * 缺失时跳过即可，<b>不能让它成为 adjustStock 的强制依赖</b>。
     */
    /** v1.8.52 / A-03：从本类拆出的「结存同步」子域（中心仓/指定仓位记账、级联扣减、仓位名解析） */
    @Autowired
    private com.sunlee.bus.support.StockSettleSupport stockSettleSupport;

    @Autowired(required = false)
    private com.sunlee.bus.support.StockLockOrderGuard stockLockOrderGuard;

    /** v1.8.72 / P0-1、P1-1：图片路径校验与事务后置文件操作。 */
    @Autowired
    private com.sunlee.sys.service.UploadImageService uploadImageService;

    /** A-01 第二批：商品列表查询条件下沉，行为与原 GoodsController#loadAllGoods 完全一致。 */
    @Override
    public IPage<Goods> pageByCondition(long pageNo, long limit, GoodsVo vo) {
        return page(new Page<>(pageNo, limit), buildCondition(vo));
    }

    /** 纯函数：只拼查询条件与排序，供零 DB 单测断言 SQL 语义等价（包级可见）。 */
    static QueryWrapper<Goods> buildCondition(GoodsVo vo) {
        QueryWrapper<Goods> qw = new QueryWrapper<>();
        if (vo != null) {
            qw.eq(vo.getProviderid() != null && vo.getProviderid() != 0, "providerid", vo.getProviderid());
            qw.eq(vo.getCategoryid() != null && vo.getCategoryid() != 0, "categoryid", vo.getCategoryid());
            qw.like(StringUtils.isNotBlank(vo.getGoodsname()), "goodsname", vo.getGoodsname());
            qw.like(StringUtils.isNotBlank(vo.getProductcode()), "productcode", vo.getProductcode());
            qw.like(StringUtils.isNotBlank(vo.getPromitcode()), "promitcode", vo.getPromitcode());
            qw.like(StringUtils.isNotBlank(vo.getDescription()), "description", vo.getDescription());
            qw.like(StringUtils.isNotBlank(vo.getSize()), "size", vo.getSize());
            qw.like(StringUtils.isNotBlank(vo.getAttribute()), "attribute", vo.getAttribute());
        }
        qw.orderByDesc("id");
        return qw;
    }

    @Override
    @Transactional
    public void saveGoods(GoodsVo goodsVo) {
        goodsVo.setNumber(BigDecimal.ZERO);
        goodsVo.setAvailable(com.sunlee.sys.common.Constast.AVAILABLE_TRUE);
        String submittedImage = goodsVo.getGoodsimg();
        goodsVo.setGoodsimg(uploadImageService.normalizeBoundPath(submittedImage));
        save(goodsVo);
        uploadImageService.renameTemporaryAfterCommit(submittedImage);
    }

    @Override
    @Transactional
    public void updateGoods(GoodsVo goodsVo) {
        Goods existing = getById(goodsVo.getId());
        if (existing == null) {
            throw new BusinessException("商品不存在或已被删除");
        }
        goodsVo.setNumber(existing.getNumber());
        String submittedImage = goodsVo.getGoodsimg();
        String normalizedImage = uploadImageService.normalizeBoundPath(submittedImage);
        // 前端未提交图片字段时保持原图：MyBatis updateById 会忽略 null，
        // 若此时按「路径不同」删除旧图，就会出现数据库仍指向旧图、文件却已丢失。
        if (normalizedImage == null || normalizedImage.isBlank()) {
            normalizedImage = existing.getGoodsimg();
        }
        goodsVo.setGoodsimg(normalizedImage);
        updateById(goodsVo);
        uploadImageService.renameTemporaryAfterCommit(submittedImage);
        if (normalizedImage != null && !normalizedImage.isBlank()
                && !java.util.Objects.equals(existing.getGoodsimg(), normalizedImage)) {
            uploadImageService.deleteAfterCommit(existing.getGoodsimg());
        }
    }

    @Override
    @Transactional
    public void deleteGoodsById(Integer id) {
        if (id == null) {
            throw new BusinessException("商品ID不能为空");
        }
        // v1.8.20 BUG-02(P3)：幽灵删除假成功。id 不存在（或已被删除）时删除影响 0 行，
        // 接口却仍返回「删除成功」——前端提示成功而数据未变，批量操作/失败重试场景下
        // 运维会误判操作已生效。这里显式校验存在性，回显可读失败。
        // 注：Goods 为 @TableLogic，getById 自动带 isdelete=0，已删商品同样命中此分支。
        Goods existing = this.getById(id);
        if (existing == null) {
            throw new BusinessException("该商品不存在或已被删除，请刷新列表后重试");
        }
        // v1.5.1: 删除前引用校验。原实现直接级联物理删除出入库/退库单据并删商品，
        // 不校验引用、不清理 bus_stock 部门结存——既销毁业务凭证，又打破
        // SUM(bus_stock)==SUM(bus_goods) 的两套账不变量，留下孤儿结存与孤儿流水
        // （界面只表现为空白列，属静默数据损坏）。与分类/供应商/客户的删除守卫对齐：
        // 存在任一业务引用即拒绝删除。
        java.util.Map<String, Object> refs = this.getBaseMapper().countGoodsReferencesByGoodsId(id);
        long stockRows = SqlRowReader.longOf(SqlRowReader.get(refs, "stockRows"));
        long stockFlows = SqlRowReader.longOf(SqlRowReader.get(refs, "stockFlows"));
        long transferItems = SqlRowReader.longOf(SqlRowReader.get(refs, "transferItems"));
        long stocktakingItems = SqlRowReader.longOf(SqlRowReader.get(refs, "stocktakingItems"));
        long requisitionItems = SqlRowReader.longOf(SqlRowReader.get(refs, "requisitionItems"));
        long documents = SqlRowReader.longOf(SqlRowReader.get(refs, "documents"));
        // v1.8.1：新增两张此前漏统计的引用表（见 GoodsMapper#countGoodsReferencesByGoodsId）
        long monthlyItems = SqlRowReader.longOf(SqlRowReader.get(refs, "monthlyItems"));
        long snapshotRows = SqlRowReader.longOf(SqlRowReader.get(refs, "snapshotRows"));
        if (stockRows + stockFlows + transferItems + stocktakingItems + requisitionItems + documents
                + monthlyItems + snapshotRows > 0) {
            StringBuilder sb = new StringBuilder("该商品已被业务数据引用，不能删除：");
            if (stockRows > 0) {
                sb.append("部门结存非零；");
            }
            if (documents > 0) {
                sb.append("出入库/退库单据 ").append(documents).append(" 条；");
            }
            if (transferItems > 0) {
                sb.append("调拨明细 ").append(transferItems).append(" 条；");
            }
            if (stocktakingItems > 0) {
                sb.append("盘点明细 ").append(stocktakingItems).append(" 条；");
            }
            if (requisitionItems > 0) {
                sb.append("领料明细 ").append(requisitionItems).append(" 条；");
            }
            if (stockFlows > 0) {
                sb.append("库存流水 ").append(stockFlows).append(" 条；");
            }
            if (monthlyItems > 0) {
                sb.append("月度盘存明细 ").append(monthlyItems).append(" 条；");
            }
            if (snapshotRows > 0) {
                sb.append("库存快照 ").append(snapshotRows).append(" 条；");
            }
            sb.append("请先处理相关业务数据后再删除");
            throw new BusinessException(sb.toString());
        }
        // v1.8.35（复查 N3）：删除原先的「根据商品id软删除出入库/退库单据」四行。
        // 经核实 countGoodsReferencesByGoodsId 的 documents 字段只统计 isdelete=0 的单据，
        // 守卫在上方已对「存在任何未删除单据」抛异常拦截，故该四行在放行时必然影响 0 行——
        // 属于不可达死代码，且注释措辞「软删除单据」暗示销毁凭证，与红线 7 冲突。已移除。
        // 仅保留下方两条「无流水商品的批次/零值结存卫生清理」（见 v1.7.5 / v1.8.0 注释）。
        // v1.7.5：补漏 —— 批次与零值结存行也要级联清理。
        // 原先只删四张单据表，商品删除后残留：① bus_stock_batch 孤儿批次（余量仍计入
        // Σ批次余量，使批次账与账面脱节，实测残留 5 条/120）；② number=0 的孤儿结存行。
        // 二者在商品不存在后均无业务含义，跟随商品一并清理。
        // v1.8.0：FIFO 已移除，批次表降级为历史留档（不再产生新行），本级联删除保留，
        // 目的纯粹是数据卫生 —— 避免历史批次行在商品删除后成为永久孤儿。
        this.getBaseMapper().deleteBatchByGoodsId(id);
        this.getBaseMapper().deleteZeroStockByGoodsId(id);
        //删除商品信息
        this.removeById(id);
        // v1.8.51 / CON-06：this.removeById 是自调用，不经过 Spring AOP 代理，
        // cacheGoodsDelete 通知根本不会触发 —— 删除成功后 "goods:<id>" 仍留在缓存
        //（TTL 30min），getById 会命中并返回一个数据库里已不存在的幽灵实体。
        // 显式登记提交后失效，与 adjustStock 的 C3 语义保持一致。
        invalidateGoodsCacheAfterCommit(id);
        // v1.8.72 / P0-1：只删除数据库中属于该商品的图片，绝不使用客户端传入路径。
        uploadImageService.deleteAfterCommit(existing.getGoodsimg());
    }

    /**
     * 查询所有库存预警商品
     * @return
     */
    @Override
    public List<Goods> loadAllWarning() {
        // v1.8.80 / O1：去掉纯透传的中间局部变量，返回值与调用 Mapper 完全一致。
        return baseMapper.loadAllWarning();
    }

    /**
     * v1.8.60 / PERF-01：预警 TopN。
     *
     * <p>原实现由首页一次性拉全量预警行（历史实测 1506 行 / 595KB），前端只渲染前 50 行、
     * 排序也在浏览器里做。现改为服务端排序 + LIMIT，总数由 {@link #countWarning()} 单独返回，
     * 首页角标与「查看全部」入口改用总数判定，展示语义不变。
     */
    @Override
    public List<Goods> loadWarningTop(int limit) {
        // 防御：SQL 侧 limit 必须是正整数；调用方已用 PaginationUtil.safeLimit 夹紧，这里再兜一次
        return baseMapper.loadWarningTop(Math.max(1, limit));
    }

    @Override
    public long countWarning() {
        return baseMapper.countWarning();
    }

    /**
     * 原子调整库存（带并发安全）：
     * delta > 0：入库，number + delta；
     * delta < 0：出库，number - |delta|，要求数据库 number >= |delta|，否则抛"库存不足"。
     * 走单条 SQL（decreaseStock 含 `number >= #{amount}` 守卫）防止并发超卖。
     * 适用场景：新增/删除出入库单、新增/取消退库——库存任意变更均统一由此方法入口。
     *
     * <p>本重载不带业务来源，流水类型记为 {@link StockChangeTypeEnum#OTHER}。
     *
     * 2026-08-10: 加 retry 处理 InnoDB 乐观冲突 ER_CHECKREAD (SQLState HY000, ErrorCode 1020)。
     * 多线程/高并发场景下，事务内先 SELECT 后 UPDATE 时，InnoDB 会检测到行版本被其他事务修改，
     * 抛 "Record has changed since last read"。非致命错误——重试可解。
     */
    @Override
    @Transactional
    public void adjustStock(Integer goodsId, int delta) {
        // v1.5.4：int 兼容重载，内部转 BigDecimal 走统一链路
        adjustStock(goodsId, BigDecimal.valueOf(delta), StockChangeTypeEnum.OTHER, null);
    }

    /**
     * 原子调整库存（小数数量入口，v1.5.4）：语义与 int 版一致，delta 支持两位小数。
     */
    @Override
    @Transactional
    public void adjustStock(Integer goodsId, BigDecimal delta) {
        adjustStock(goodsId, delta, StockChangeTypeEnum.OTHER, null);
    }

    /**
     * 原子调整库存（带来源标注）—— <b>全局库存的唯一写入口</b>。
     *
     * <p>除了 {@link #adjustStock(Integer, int)} 的原子增减，本方法还负责两件必须与库存
     * UPDATE 同事务完成的事（见 {@link #afterStockChange}）：
     * 写库存流水账、同步中心仓结存以维持两套账恒等式。
     *
     * <p><b>为什么记账/同步被放在重试循环之外</b>：循环内只允许"可安全重试"的语句存在。
     * 库存 UPDATE 是幂等语义（守卫失败=0 行，重试无副作用），但记账与结存同步不是——
     * 一旦它们在循环内抛 {@code DataAccessException} 触发重试，
     * 已成功的库存扣减会被<b>重复执行一次</b>，直接造成库存虚减。
     * 因此结构固定为：循环内只做 UPDATE → 循环外做记账与同步。
     */
    @Override
    @Transactional
    public void adjustStock(Integer goodsId, BigDecimal delta, StockChangeTypeEnum changeType, String sourceNo) {
        // 未指定发货仓位 → 自动分配（中心仓优先、不足级联其它持有仓位），保持既有行为
        adjustStock(goodsId, delta, changeType, sourceNo, null);
    }

    /**
     * 原子调整库存（带来源标注 + <b>指定发货仓位</b>）。
     *
     * <p>与上面 4 参版本的唯一区别是 {@code deptId}：
     * <ul>
     *   <li>{@code null} —— <b>自动分配</b>：先扣中心仓，不足则按持有量级联扣其它仓位（历史行为，
     *       用于未指定发货部门的出库场景，保证"公司有货就能出"）；</li>
     *   <li>非空 —— <b>严格从该仓位</b>扣减/回加，<b>不做级联</b>。这是「出库/退库区分部门」的基础：
     *       货从哪个仓位发出，就必须记在哪个仓位头上，否则部门成本核算失去意义。
     *       结存不足时直接报错并给出可用数量，<b>不回退到级联</b> —— 静默改换发货仓位同样是账目失真。</li>
     * </ul>
     *
     * @param goodsId  商品ID
     * @param delta    带符号变动量（负数=减量）
     * @param changeType 变动类型（用于流水账分类）
     * @param sourceNo 来源单号（用于流水追溯）
     * @param deptId   发货/收货仓位（{@code bus_stock.customer_id} 维度，即 {@code bus_customer.id}，
     *                 总库=999999）；{@code null} 表示自动分配
     */
    @Override
    @Transactional
    public void adjustStock(Integer goodsId, BigDecimal delta, StockChangeTypeEnum changeType,
                            String sourceNo, Integer deptId) {
        if (goodsId == null) {
            throw new BusinessException("商品ID不能为空");
        }
        if (delta == null || delta.compareTo(BigDecimal.ZERO) == 0) {
            // 零变动：不产生 SQL、不产生流水。原实现走 increaseStock(+0)，
            // 会白写一次 UPDATE 并把 after 语义搅乱
            return;
        }
        // v1.8.52 / C-02：登记本次加锁并校验事务内加锁序单调递增。
        // 只观测不改行为（默认非严格模式仅记 ERROR），真正的修复在各单据调用方
        // ——它们已按 goodsId 升序处理明细，使交叉死锁在结构上不可能。
        if (stockLockOrderGuard != null) {
            stockLockOrderGuard.check(goodsId);
        }
        DataAccessException lastEx = null;
        boolean adjusted = false;
        for (int attempt = 1; attempt <= ADJUST_STOCK_MAX_RETRIES; attempt++) {
            try {
                int rows = delta.signum() > 0
                        ? baseMapper.increaseStock(goodsId, delta)
                        : baseMapper.decreaseStock(goodsId, delta.negate());
                if (rows == 0) {
                    throw new BusinessException("库存不足，无法完成操作");
                }
                // v1.8.48 C3：缓存失效从循环内移到事务提交后（见方法尾部 invalidateGoodsCacheAfterCommit）。
                // 原实现 UPDATE 成功后立即 remove，若 afterStockChange 记账失败触发回滚，
                // DB 已回到旧值而缓存已清 —— 下一次 getById 会把「回滚前的新值」重新载入缓存吗？
                // 不会（回滚后 DB 是旧值），但缓存在「清空→并发读回填」窗口内可能被并发请求
                // 以旧值回填，随后本事务的 afterCommit 若再清一次则是多余；更危险的是
                // 若回填发生在回滚判定之前，缓存保留的是 UPDATE 后、回滚前的中间值。
                // 统一改为事务提交后失效，回滚则不失效（缓存与 DB 同步回旧值），语义最干净。
                adjusted = true;
                break;
            } catch (DataAccessException e) {
                lastEx = e;
                if (!isRetryableSqlConflict(e) || attempt == ADJUST_STOCK_MAX_RETRIES) {
                    // 非可重试冲突（如真库存不足 → 上面的 rows==0 已抛 BusinessException 不会落到这里）
                    // 或重试耗尽 —— 直接抛
                    throw e;
                }
                // v1.8.51 / CON-01 + CON-03：内层仅对 1020（语句级 ER_CHECKREAD）立即重试，不 sleep。
                // 此刻本事务已持有 bus_goods 行锁（及前面单据/流水的行锁），退避睡眠会线性拉长
                // 锁持有时间；且 1213/1205 已从可重试集合移除，内层重试只在语句级冲突生效。
                // 退避、「整笔业务重放」是外层重试层的职责，此处不做等待。
                log.warn("库存调整遇到语句级 ER_CHECKREAD 冲突 (商品={}, delta={}, attempt={}/{}), 立即重试: {}",
                        goodsId, delta, attempt, ADJUST_STOCK_MAX_RETRIES, e.getMessage());
            }
        }
        if (!adjusted) {
            // 理论上循环内部已 return/throw，此处仅为编译器与防御式兜底
            throw lastEx != null ? lastEx : new BusinessException("库存调整失败");
        }
        // 库存 UPDATE 已成功：同事务补记流水 + 同步目标仓位结存
        stockSettleSupport.afterStockChange(goodsId, delta, changeType, sourceNo, deptId);
        // v1.8.48 C3：缓存失效推迟到事务提交后执行。
        // 事务内只登记回调，不立即 remove —— 回滚时 afterCommit 不触发，缓存与 DB 一起保持旧值；
        // 提交时才 remove，之后的 getById 从 DB 载入新值。
        invalidateGoodsCacheAfterCommit(goodsId);
    }

    /**
     * 把「商品缓存失效」动作登记到当前事务的 afterCommit 回调（v1.8.48 C3）。
     *
     * <p>为什么不能在 UPDATE 后立即 {@code remove}：若同事务后续记账/结存同步失败导致回滚，
     * DB 回到旧值而缓存已被清 —— 清空到下一次回填之间存在并发读窗口，且语义上
     * 「改了又回滚」时缓存不应有任何动作（DB 没变，缓存里的旧值仍然正确）。
     *
     * <p>无事务上下文时（直接调用、未进 Spring 事务）退化为立即失效，保证行为正确。
     *
     * <p>为什么 afterCommit 而不是 afterCompletion：afterCompletion 在回滚时也会触发，
     * 那会让「回滚=缓存白清一次」——虽然不致错（下次读回填旧值），但白做一次失效、
     * 扩大了并发回填窗口。只在真正提交后失效，语义最精确。
     *
     * <p>包级可见：供 {@code GoodsServiceImplCacheEvictionTest} 直接驱动事务同步语义。
     */
    static void invalidateGoodsCacheAfterCommit(Integer goodsId) {
        // v1.8.51 / CON-04：收敛到 CacheTxSupport 的统一双判定
        //（isActualTransactionActive() && isSynchronizationActive()）。
        // 此前只用 isSynchronizationActive()，在「有同步但无真实事务」的场景会登记一个
        // 永远不触发的 afterCommit 回调 → 缓存失效被静默吞掉，陈旧值长期驻留。
        CacheTxSupport.evictAfterCommit(CachePool.CACHE_CONTAINER, "goods:" + goodsId);
    }

    // v1.8.35（复查 L2）：删除私有 columnValue，统一走 SqlRowReader.get（单一实现源）。

    /**
     * 判断异常是否属于「语句级、可在当前事务内安全重试」的 SQL 冲突
     * （v1.8.51 / CON-01 止血后收敛为仅 1020）。
     *
     * <p><b>仅保留 1020 ER_CHECKREAD</b>：InnoDB RC 隔离级别下，事务内 UPDATE 检测到行被其他事务
     * 修改时抛 "Record has changed since last read"。这是<b>语句级</b>乐观冲突——只有当前语句被
     * 回滚，事务本身仍存活、仍持有其它行锁，因此在本方法内立即重试该 UPDATE 是安全的。
     *
     * <p><b>CON-01 止血（v1.8.51）：移除 1213 / 1205</b>。此前把死锁(1213)/锁等待超时(1205)
     * 也纳入可重试，并声称「事务已自动回滚，新事务重试一定安全」—— 这是错的：
     * <ul>
     *   <li>{@code adjustStock} 标注 {@code @Transactional(REQUIRED)}，调用方（Inport/Outbound/
     *       Stocktaking/Transfer 四个 Service）均为<b>类级 @Transactional</b>，本方法<b>加入的是
     *       同一个外层事务，并没有开启新事务</b>；</li>
     *   <li>1213/1205 发生时 InnoDB 已把<b>整笔事务</b>回滚，但 Spring 的
     *       {@code TransactionSynchronizationManager} 仍可能认为事务存活；</li>
     *   <li>此时若在循环里「重试」UPDATE，写操作落在一个 DB 已回滚、Spring 却认为存活的事务里，
     *       最终可能产生「HTTP 200 成功 + 部分写入静默丢失」；账单/流水后写也可能与之错位。</li>
     * </ul>
     * 因此 1213/1205 一律<b>不再内层重试</b>，直接抛给调用方，由整笔业务失败、回滚后由用户或
     * 最外层重试层重放。根治方案（后续批次）：把重试上移到最外层业务操作，用
     * {@code TransactionTemplate(PROPAGATION_REQUIRES_NEW)} 重放整笔业务；需并发注入 1213 实测，
     * 本次仅做止血。
     */
    private boolean isRetryableSqlConflict(Throwable t) {
        while (t != null) {
            String msg = t.getMessage();
            if (msg != null) {
                // 仅 1020 的 message 特征可重试；Deadlock / Lock wait timeout 已按 CON-01 移除
                if (msg.contains("Record has changed since last read")) {
                    return true;
                }
            }
            // 也检查 SQLException 原生错误码（防止 message 被包装丢失）
            if (t instanceof java.sql.SQLException) {
                java.sql.SQLException sql = (java.sql.SQLException) t;
                int code = sql.getErrorCode();
                String state = sql.getSQLState();
                // 1020 + HY000 = ER_CHECKREAD（语句级，可内层重试）
                // 1213 ER_LOCK_DEADLOCK / 1205 ER_LOCK_WAIT_TIMEOUT：整笔事务级，禁止内层重试（CON-01）
                if (code == 1020 && "HY000".equals(state)) {
                    return true;
                }
            }
            t = t.getCause();
        }
        return false;
    }

    @Override
    public boolean isProductCodeExists(String productcode, Integer excludeId) {
        if (productcode == null || productcode.trim().isEmpty()) {
            return false;
        }
        // v1.8.20 OBS-03(P3)：改为「含逻辑删行」统计，与 uk_productcode 真实约束对齐。
        // 原用 QueryWrapper 会被 @TableLogic 追加 isdelete=0，导致预校验放行、保存被拒。
        return baseMapper.countByProductCodeIncludeDeleted(productcode.trim(), excludeId) > 0;
    }

    // ===================== v1.8.52 / A-02：从 GoodsController 下沉的查询入口 =====================
    // 原先 GoodsController 直接 @Autowired GoodsMapper 调这 4 个方法，是全库唯一
    // 「Controller 越过 Service 直连数据层」的破例。下沉后调用链恢复
    // Controller → Service → Mapper；方法体保持原有 SQL 与参数，零行为变更。

    @Override
    public boolean isProductCodeOccupiedByDeleted(String productcode) {
        if (productcode == null || productcode.trim().isEmpty()) {
            return false;
        }
        return baseMapper.countDeletedByProductCode(productcode.trim()) > 0;
    }

    @Override
    public List<com.sunlee.bus.vo.GoodsSelectVo> loadAllForSelect(Integer available) {
        return baseMapper.selectForDropdown(available);
    }

    @Override
    public List<java.util.Map<String, Object>> selectCurrentStockForOutbound(String keyword, int limit, int offset) {
        return baseMapper.selectCurrentStockForOutbound(keyword, limit, offset);
    }

    @Override
    public long countCurrentStockForOutbound(String keyword) {
        return baseMapper.countCurrentStockForOutbound(keyword);
    }

    @Override
    public Map<Integer, BigDecimal> weightedAvgInportPriceMap(List<Integer> goodsIds) {
        Map<Integer, BigDecimal> result = new java.util.HashMap<>();
        if (goodsIds == null || goodsIds.isEmpty()) {
            return result;
        }
        // 去重并过滤 null，避免 MyBatis <foreach> 生成空 IN 列表或 NULL 参数。
        // v1.8.60：由 List.contains（O(n²)）改为 stream distinct（O(n)），保持原有插入顺序与语义。
        List<Integer> ids = goodsIds.stream()
                .filter(java.util.Objects::nonNull)
                .distinct()
                .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
        if (ids.isEmpty()) {
            return result;
        }
        for (Map<String, Object> row : baseMapper.selectWeightedAvgInportPrices(ids)) {
            Integer goodsId = SqlRowReader.integerOrNull(SqlRowReader.get(row, "goodsId"));
            BigDecimal price = SqlRowReader.decimalOrNull(SqlRowReader.get(row, "avgPrice"));
            if (goodsId != null && price != null) {
                result.put(goodsId, price);
            }
        }
        // 没有有效入库单的商品：回落到商品档案价（如有），保持「手动维护档案价」仍可用。
        List<Integer> missing = new java.util.ArrayList<>();
        for (Integer id : ids) {
            if (!result.containsKey(id)) {
                missing.add(id);
            }
        }
        if (!missing.isEmpty()) {
            for (Goods goods : listByIds(missing)) {
                if (goods != null && goods.getId() != null && goods.getPrice() != null) {
                    result.put(goods.getId(), goods.getPrice());
                }
            }
        }
        return result;
    }
}
