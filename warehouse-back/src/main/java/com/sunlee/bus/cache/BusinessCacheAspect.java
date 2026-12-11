package com.sunlee.bus.cache;

import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.sys.cache.CachePool;
import com.sunlee.sys.cache.CacheTxSupport;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.beans.BeanUtils;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.stereotype.Component;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * @Author: sunlee
 * @Date: 2026/03/20 16:39
 *
 * <p><b>v1.8.51 / CON-04</b>：所有写通知（add / update / delete / batchDelete）与读穿透回填
 * 统一走 {@link CacheTxSupport}，语义为「事务提交后生效、回滚不生效、无事务立即生效」。
 * 此前只有 ADD 有 putAfterCommit，update/delete 仍在 {@code proceed()} 后立即 remove：
 * Customer/Goods 的调用方为类级 {@code @Transactional}，提交发生在最外层通知返回之后，
 * 提交前 remove 之后、commit 之前的并发读可能回源到旧值并回填，commit 后无二次失效 → 陈旧缓存。
 *
 * <p><b>v1.8.53 候选 / C-03</b>：补齐缓存实例的<b>写入侧</b>副本隔离。此前只有 hit 分支
 * 返回 {@code copy(...)}，但 ADD 与 miss 回填放进容器的仍是调用方 / DB 原对象：
 * 调用方在 {@code save(entity)} 之后继续改这个 entity，或 MyBatis 一级缓存复用同一实例，
 * 都会直接改脏缓存。现统一为「存入容器的永远是副本，返回给调用方的也是另一份副本」，
 * 与 sys 侧 {@code CacheAspect} 的 miss 分支语义一致。
 * 实体为 Lombok {@code @Data}，{@code BeanUtils.copyProperties} 逐字段复制，
 * equals/hashCode 语义保持不变。
 *
 * <p><b>v1.8.60 / PERF-04</b>：本类 7 处、sys 侧 {@code CacheAspect} 6 处「命中/未命中/失效」
 * 日志由 {@code INFO} 降为 {@code DEBUG}。这些语句位于 {@code getById} 这种高频路径上，
 * 生产默认 INFO 级时每次主数据读取都写一行日志，I/O 开销与缓存带来的收益同量级；
 * 需要排查缓存行为时用 {@code --logging.level.com.sunlee.bus.cache=DEBUG} 打开即可。
 */
@Aspect
@Component
@EnableAspectJAutoProxy
public class BusinessCacheAspect {
    /**
     * 日志出处（v1.8.80 / O2：日志句柄不可变且全类共享，改 static final）
     */
    private static final Log log = LogFactory.getLog(BusinessCacheAspect.class);

    /**
     * 声明一个缓存容器
     */
    private Map<String,Object> CACHE_CONTAINER = CachePool.CACHE_CONTAINER;


    /**
     * 声明客户的切面表达式
     */
    private static final String POINTCUT_CUSTOMER_ADD="execution(* com.sunlee.bus.service.impl.CustomerServiceImpl.save(..))";
    private static final String POINTCUT_CUSTOMER_UPDATE="execution(* com.sunlee.bus.service.impl.CustomerServiceImpl.updateById(..))";
    private static final String POINTCUT_CUSTOMER_GET="execution(* com.sunlee.bus.service.impl.CustomerServiceImpl.getById(..))";
    private static final String POINTCUT_CUSTOMER_DELETE="execution(* com.sunlee.bus.service.impl.CustomerServiceImpl.removeById(..))";
    private static final String POINTCUT_CUSTOMER_BATCHDELETE="execution(* com.sunlee.bus.service.impl.CustomerServiceImpl.removeByIds(..))";

    private static final String CACHE_CUSTOMER_PREFIX="customer:";

    /**
     * 添加客户切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_CUSTOMER_ADD)
    public Object cacheCustomerAdd(ProceedingJoinPoint joinPoint) throws Throwable {
        //取出第一个参数
        Customer object = (Customer) joinPoint.getArgs()[0];
        Boolean res = (Boolean) joinPoint.proceed();
        if (res){
            // v1.8.51 / CON-04：收敛到统一支撑（事务提交后写，回滚不残留未提交实体）
            // v1.8.53 / C-03：存副本，切断调用方入参引用
            CacheTxSupport.putAfterCommit(CACHE_CONTAINER, CACHE_CUSTOMER_PREFIX + object.getId(), copy(object));
        }
        return res;
    }

    /**
     * 查询客户切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_CUSTOMER_GET)
    public Object cacheCustomerGet(ProceedingJoinPoint joinPoint) throws Throwable {
        //取出第一个参数
        Integer object = (Integer) joinPoint.getArgs()[0];
        //从缓存里面取
        Object res1 = CACHE_CONTAINER.get(CACHE_CUSTOMER_PREFIX + object);
        if (res1!=null){
            log.debug("已从缓存里面找到客户对象"+CACHE_CUSTOMER_PREFIX + object);
            return copy((Customer) res1);
        }else {
            log.debug("未从缓存里面找到客户对象，从数据库中查询并放入缓存");
            Customer res2 =(Customer) joinPoint.proceed();
            if (res2 != null) {
                // v1.8.51 / CON-04：读穿透回填也推迟到提交后（事务内读到未提交值时不会污染缓存）
                // v1.8.53 / C-03：缓存副本与返回副本必须是两个不同实例
                CacheTxSupport.putAfterCommit(CACHE_CONTAINER, CACHE_CUSTOMER_PREFIX + res2.getId(), copy(res2));
                return copy(res2);
            }
            return null;
        }
    }

    /**
     * 更新客户切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_CUSTOMER_UPDATE)
    public Object cacheCustomerUpdate(ProceedingJoinPoint joinPoint) throws Throwable {
        //取出第一个参数
        Customer customerVo = (Customer) joinPoint.getArgs()[0];
        Boolean isSuccess = (Boolean) joinPoint.proceed();
        if (isSuccess){
            // 更新成功后失效缓存（cache-aside）：下次读取自动回填最新值。
            // 避免 BeanUtils.copyProperties 把 Vo 中未传的 null 字段覆盖到缓存对象上，造成脏数据。
            // v1.8.51 / CON-04：提交后失效，避免 commit 前并发读回填旧值后无二次失效。
            CacheTxSupport.evictAfterCommit(CACHE_CONTAINER, CACHE_CUSTOMER_PREFIX + customerVo.getId());
            log.debug("客户对象缓存已登记提交后失效"+CACHE_CUSTOMER_PREFIX + customerVo.getId());
        }
        return isSuccess;
    }

    /**
     * 删除客户切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_CUSTOMER_DELETE)
    public Object cacheCustomerDelete(ProceedingJoinPoint joinPoint) throws Throwable {
        //取出第一个参数
        Integer id = (Integer) joinPoint.getArgs()[0];
        Boolean isSuccess = (Boolean) joinPoint.proceed();
        if (isSuccess){
            //删除缓存（v1.8.51 / CON-04：提交后失效，回滚时缓存与 DB 一起保持旧值）
            CacheTxSupport.evictAfterCommit(CACHE_CONTAINER, CACHE_CUSTOMER_PREFIX + id);
        }
        return isSuccess;
    }

    /**
     * 批量删除客户切入
     *
     * @throws Throwable
     */
    @Around(value = POINTCUT_CUSTOMER_BATCHDELETE)
    public Object cacheCustomerBatchDelete(ProceedingJoinPoint joinPoint) throws Throwable {
        // 取出第一个参数
        @SuppressWarnings("unchecked")
        Collection<Serializable> idList = (Collection<Serializable>) joinPoint.getArgs()[0];
        Boolean isSuccess = (Boolean) joinPoint.proceed();
        if (isSuccess) {
            // v1.8.51 / CON-04：先快照键列表再统一登记提交后失效（Iterable 内部会再快照一次）
            List<String> keys = new ArrayList<>();
            for (Serializable id : idList) {
                keys.add(CACHE_CUSTOMER_PREFIX + id);
                log.debug("客户对象缓存已登记提交后删除" + CACHE_CUSTOMER_PREFIX + id);
            }
            CacheTxSupport.evictAfterCommit(CACHE_CONTAINER, keys);
        }
        return isSuccess;
    }


    /**
     * 声明商品的切面表达式
     */
    private static final String POINTCUT_GOODS_ADD="execution(* com.sunlee.bus.service.impl.GoodsServiceImpl.save(..))";
    private static final String POINTCUT_GOODS_UPDATE="execution(* com.sunlee.bus.service.impl.GoodsServiceImpl.updateById(..))";
    private static final String POINTCUT_GOODS_GET="execution(* com.sunlee.bus.service.impl.GoodsServiceImpl.getById(..))";
    private static final String POINTCUT_GOODS_DELETE="execution(* com.sunlee.bus.service.impl.GoodsServiceImpl.removeById(..))";

    private static final String CACHE_GOODS_PREFIX="goods:";

    /**
     * 添加商品切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_GOODS_ADD)
    public Object cacheGoodsAdd(ProceedingJoinPoint joinPoint) throws Throwable {
        //取出第一个参数
        Goods object = (Goods) joinPoint.getArgs()[0];
        Boolean res = (Boolean) joinPoint.proceed();
        if (res){
            // v1.8.53 / C-03：存副本，切断调用方入参引用
            CacheTxSupport.putAfterCommit(CACHE_CONTAINER, CACHE_GOODS_PREFIX + object.getId(), copy(object));
        }
        return res;
    }

    /**
     * 查询商品切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_GOODS_GET)
    public Object cacheGoodsGet(ProceedingJoinPoint joinPoint) throws Throwable {
        //取出第一个参数
        Integer object = (Integer) joinPoint.getArgs()[0];
        //从缓存里面取
        Object res1 = CACHE_CONTAINER.get(CACHE_GOODS_PREFIX + object);
        if (res1!=null){
            log.debug("已从缓存里面找到商品对象"+CACHE_GOODS_PREFIX + object);
            return copy((Goods) res1);
        }else {
            log.debug("未从缓存里面找到商品对象，从数据库中查询并放入缓存");
            Goods res2 =(Goods) joinPoint.proceed();
            if (res2 != null) {
                // v1.8.53 / C-03：缓存副本与返回副本必须是两个不同实例
                CacheTxSupport.putAfterCommit(CACHE_CONTAINER, CACHE_GOODS_PREFIX + res2.getId(), copy(res2));
                return copy(res2);
            }
            return null;
        }
    }

    /**
     * 更新商品切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_GOODS_UPDATE)
    public Object cacheGoodsUpdate(ProceedingJoinPoint joinPoint) throws Throwable {
        //取出第一个参数
        Goods goodsVo = (Goods) joinPoint.getArgs()[0];
        Boolean isSuccess = (Boolean) joinPoint.proceed();
        if (isSuccess){
            CacheTxSupport.evictAfterCommit(CACHE_CONTAINER, CACHE_GOODS_PREFIX + goodsVo.getId());
            log.debug("商品对象缓存已登记提交后失效"+CACHE_GOODS_PREFIX + goodsVo.getId());
        }
        return isSuccess;
    }

    /**
     * 删除商品切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_GOODS_DELETE)
    public Object cacheGoodsDelete(ProceedingJoinPoint joinPoint) throws Throwable {
        //取出第一个参数
        Integer id = (Integer) joinPoint.getArgs()[0];
        Boolean isSuccess = (Boolean) joinPoint.proceed();
        if (isSuccess){
            CacheTxSupport.evictAfterCommit(CACHE_CONTAINER, CACHE_GOODS_PREFIX + id);
        }
        return isSuccess;
    }

    /**
     * 返回缓存对象的防御性副本，避免调用方修改共享缓存实例（如设置展示用字段 / 篡改库存）污染缓存。
     * 缓存容器本身只保存原始 DB 对象，对外一律返回副本。
     */
    private static Customer copy(Customer src) {
        if (src == null) return null;
        Customer c = new Customer();
        BeanUtils.copyProperties(src, c);
        return c;
    }

    private static Goods copy(Goods src) {
        if (src == null) return null;
        Goods c = new Goods();
        BeanUtils.copyProperties(src, c);
        return c;
    }

}
