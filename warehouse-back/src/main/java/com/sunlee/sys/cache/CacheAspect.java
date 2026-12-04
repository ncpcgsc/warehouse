package com.sunlee.sys.cache;

import com.sunlee.sys.entity.Dept;
import com.sunlee.sys.entity.User;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * @Author: sunlee
 * @Date: 2026/02/15 18:42
 *
 * <p><b>v1.8.51 / CON-04</b>：全部 8 个写通知与读穿透回填统一走 {@link CacheTxSupport}。
 * 此前 sys 侧 ADD 在 {@code proceed()} 后立即 put，若外层事务回滚，缓存会残留一个
 * 数据库里根本不存在的实体（C2 形态漏到 Dept/User）；update/delete 同理为提交前 remove。
 *
 * <p><b>v1.8.53 候选 / C-03</b>：miss 分支（CON-05）与 hit 分支（v1.5.3）早已做副本隔离，
 * 但两处 ADD 仍把 {@code save(entity)} 的<b>入参原对象</b>放进容器：Controller 在 save
 * 之后继续修改这个 entity 会直接改脏缓存。现补齐写入侧副本，与 bus 侧
 * {@code BusinessCacheAspect} 统一为「容器永远持有副本」。
 */
@Aspect
@Component
@EnableAspectJAutoProxy
public class CacheAspect {

    /**
     * 日志出处
     */
    private Log log = LogFactory.getLog(CacheAspect.class);

    /**
     * 声明一个缓存容器
     */
    private Map<String,Object> CACHE_CONTAINER = CachePool.CACHE_CONTAINER;

    /**
     * 声明部门的切面表达式
     */
    private static final String POINTCUT_DEPT_ADD="execution(* com.sunlee.sys.service.impl.DeptServiceImpl.save(..))";
    private static final String POINTCUT_DEPT_UPDATE="execution(* com.sunlee.sys.service.impl.DeptServiceImpl.updateById(..))";
    private static final String POINTCUT_DEPT_GET="execution(* com.sunlee.sys.service.impl.DeptServiceImpl.getById(..))";
    private static final String POINTCUT_DEPT_DELETE="execution(* com.sunlee.sys.service.impl.DeptServiceImpl.removeById(..))";

    private static final String CACHE_DEPT_PROFIX="dept:";

    /**
     * 添加部门切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_DEPT_ADD)
    public Object cacheDeptAdd(ProceedingJoinPoint joinPoint) throws Throwable {
        //取出第一个参数
        Dept object = (Dept) joinPoint.getArgs()[0];
        Boolean res = (Boolean) joinPoint.proceed();
        if (res){
            // v1.8.51 / CON-04：提交后写入，回滚时不残留未提交部门
            // v1.8.53 / C-03：存副本，切断调用方入参引用
            CacheTxSupport.putAfterCommit(CACHE_CONTAINER, CACHE_DEPT_PROFIX + object.getId(), copyDept(object));
        }
        return res;
    }

    /**
     * 查询部门切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_DEPT_GET)
    public Object cacheDeptGet(ProceedingJoinPoint joinPoint) throws Throwable {
        //取出第一个参数
        Integer object = (Integer) joinPoint.getArgs()[0];
        //从缓存里面取
        Object res1 = CACHE_CONTAINER.get(CACHE_DEPT_PROFIX + object);
        if (res1!=null){
            log.debug("已从缓存里面找到部门对象"+CACHE_DEPT_PROFIX + object);
            // v1.5.3: 返回防御性拷贝（与 BusinessCacheAspect 同款）——命中时若直接返回共享
            // 引用，调用方修改返回对象会污染缓存，后续 getById 全部拿到被改脏的数据
            return copyDept((Dept) res1);
        }else {
            log.debug("未从缓存里面找到部门对象，从数据库中查询并放入缓存");
            Dept res2 =(Dept) joinPoint.proceed();
            if (res2 != null) {
                // v1.8.51 / CON-05：miss 分支同样要隔离缓存引用。
                // v1.5.3 只修了 hit 路径；原先这里把 DB 原对象放进缓存又原样返回，
                // 调用方修改返回对象即直接污染缓存，后续所有 getById 拿到脏数据。
                // v1.8.51 / CON-04：回填同样推迟到提交后。
                CacheTxSupport.putAfterCommit(CACHE_CONTAINER, CACHE_DEPT_PROFIX + res2.getId(), copyDept(res2));
            }
            return res2;
        }
    }

    /**
     * 更新部门切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_DEPT_UPDATE)
    public Object cacheDeptUpdate(ProceedingJoinPoint joinPoint) throws Throwable {
        //取出第一个参数
        Dept deptVo = (Dept) joinPoint.getArgs()[0];
        Boolean isSuccess = (Boolean) joinPoint.proceed();
        if (isSuccess){
            // 直接失效（remove），与 BusinessCacheAspect 的更新策略保持一致。
            // 原实现是取出缓存中的共享对象后 BeanUtils.copyProperties(deptVo, dept) 就地改写：
            //  1) deptVo 中未传的字段为 null，会把 null 覆盖进缓存对象 → 后续 getById 命中缓存拿到残缺部门；
            //  2) 并发两次更新同一对象时，就地拷贝互相覆盖 → 缓存脏数据；
            //  3) 缓存里存的是活引用，调用方持有对象后修改也会污染缓存。
            // 改为移除后由下一次 getById 回源 DB 重新加载，缓存内容始终与库一致。
            // v1.8.51 / CON-04：提交后才失效，避免 commit 前并发读回填旧值。
            CacheTxSupport.evictAfterCommit(CACHE_CONTAINER, CACHE_DEPT_PROFIX + deptVo.getId());
            log.debug("部门对象缓存已登记提交后失效"+CACHE_DEPT_PROFIX + deptVo.getId());
        }
        return isSuccess;
    }

    /**
     * 删除部门切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_DEPT_DELETE)
    public Object cacheDeptDelete(ProceedingJoinPoint joinPoint) throws Throwable {

        //取出第一个参数
        Integer id = (Integer) joinPoint.getArgs()[0];
        Boolean isSuccess = (Boolean) joinPoint.proceed();
        if (isSuccess){
            //删除缓存（v1.8.51 / CON-04：提交后失效）
            CacheTxSupport.evictAfterCommit(CACHE_CONTAINER, CACHE_DEPT_PROFIX + id);
        }
        return isSuccess;
    }

    /**
     * 声明用户的切面表达式
     */
    private static final String POINTCUT_USER_UPDATE="execution(* com.sunlee.sys.service.impl.UserServiceImpl.updateById(..))";
    private static final String POINTCUT_USER_ADD="execution(* com.sunlee.sys.service.impl.UserServiceImpl.save(..))";
    private static final String POINTCUT_USER_GET="execution(* com.sunlee.sys.service.impl.UserServiceImpl.getById(..))";
    private static final String POINTCUT_USER_DELETE="execution(* com.sunlee.sys.service.impl.UserServiceImpl.removeById(..))";

    private static final String CACHE_USER_PROFIX="user:";

    /**
     * 添加用户切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_USER_ADD)
    public Object cacheUserAdd(ProceedingJoinPoint joinPoint) throws Throwable {
        //取出第一个参数
        User object = (User) joinPoint.getArgs()[0];
        Boolean res = (Boolean) joinPoint.proceed();
        if (res){
            // v1.8.53 / C-03：存副本，切断调用方入参引用
            CacheTxSupport.putAfterCommit(CACHE_CONTAINER, CACHE_USER_PROFIX + object.getId(), copyUser(object));
        }
        return res;
    }

    /**
     * 查询用户切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_USER_GET)
    public Object cacheUserGet(ProceedingJoinPoint joinPoint) throws Throwable {
        //取出第一个参数
        Integer object = (Integer) joinPoint.getArgs()[0];
        //从缓存里面取
        Object res1 = CACHE_CONTAINER.get(CACHE_USER_PROFIX + object);
        if (res1!=null){
            log.debug("已从缓存里面找到用户对象"+CACHE_USER_PROFIX + object);
            // v1.5.3: 返回防御性拷贝，理由同 cacheDeptGet
            return copyUser((User) res1);
        }else {
            log.debug("未从缓存里面找到用户对象，从数据库中查询并放入缓存");
            User res2 =(User) joinPoint.proceed();
            if (res2 != null) {
                // v1.8.51 / CON-05：与 cacheDeptGet 同款，miss 分支也要隔离缓存引用
                // v1.8.51 / CON-04：回填推迟到提交后
                CacheTxSupport.putAfterCommit(CACHE_CONTAINER, CACHE_USER_PROFIX + res2.getId(), copyUser(res2));
            }
            return res2;
        }
    }

    /**
     * 更新用户切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_USER_UPDATE)
    public Object cacheUserUpdate(ProceedingJoinPoint joinPoint) throws Throwable {
        //取出第一个参数
        User userVo = (User) joinPoint.getArgs()[0];
        Boolean isSuccess = (Boolean) joinPoint.proceed();
        if (isSuccess){
            // 直接失效（remove），与 BusinessCacheAspect 的更新策略保持一致，理由同 cacheDeptUpdate：
            // 原就地 copyProperties(userVo, user) 会把 Vo 中的 null 字段写进缓存共享对象
            //（部分更新场景：只改手机号时，地址/备注等被 null 覆盖），且并发更新会互相覆盖。
            // 移除后下一次 getById 回源 DB，保证缓存与库一致。
            // v1.8.51 / CON-04：提交后才失效。
            CacheTxSupport.evictAfterCommit(CACHE_CONTAINER, CACHE_USER_PROFIX + userVo.getId());
            log.debug("用户对象缓存已登记提交后失效"+CACHE_USER_PROFIX + userVo.getId());
        }
        return isSuccess;
    }

    /**
     * 删除用户切入
     * @param joinPoint
     * @return
     */
    @Around(value = POINTCUT_USER_DELETE)
    public Object cacheUserDelete(ProceedingJoinPoint joinPoint) throws Throwable {

        //取出第一个参数
        Integer id = (Integer) joinPoint.getArgs()[0];
        Boolean isSuccess = (Boolean) joinPoint.proceed();
        if (isSuccess){
            //删除缓存（v1.8.51 / CON-04：提交后失效）
            CacheTxSupport.evictAfterCommit(CACHE_CONTAINER, CACHE_USER_PROFIX + id);
        }
        return isSuccess;
    }

    /**
     * v1.5.3: 防御性拷贝（与 {@code BusinessCacheAspect#copy} 同款）——
     * 缓存命中返回共享活引用时，调用方对返回对象的任何修改都会直接写进缓存。
     */
    private static Dept copyDept(Dept src) {
        Dept target = new Dept();
        org.springframework.beans.BeanUtils.copyProperties(src, target);
        return target;
    }

    private static User copyUser(User src) {
        User target = new User();
        org.springframework.beans.BeanUtils.copyProperties(src, target);
        return target;
    }

}
