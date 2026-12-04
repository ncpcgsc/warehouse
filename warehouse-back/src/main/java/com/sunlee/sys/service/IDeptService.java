package com.sunlee.sys.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sunlee.sys.entity.Dept;
import com.baomidou.mybatisplus.extension.service.IService;
import com.sunlee.sys.vo.DeptVo;

/**
 * <p>
 * InnoDB free: 9216 kB 服务类
 * </p>
 *
 * @author sunlee
 * @since 2026-02-20
 */
public interface IDeptService extends IService<Dept> {

    /**
     * v1.8.53 候选 / A-01：部门分页查询（查询条件下沉到 Service）。
     *
     * <p>Controller 只负责分页参数的安全夹紧与 Vo 绑定，不再自行拼 QueryWrapper；
     * 条件语义（名称/备注/地址模糊匹配、id/pid 分组包裹、ordernum 升序）由本方法统一持有。
     *
     * @param pageNo 已夹紧的页码
     * @param limit  已夹紧的每页条数
     * @param vo     查询条件（可空字段表示不过滤）
     */
    IPage<Dept> pageByCondition(long pageNo, long limit, DeptVo vo);

    /**
     * v1.8.53 候选 / A-01：下一个可用排序码（当前最大值 +1，无数据时为 1）。
     */
    Integer nextOrderNum();

    /**
     * v1.8.53 候选 / A-01：是否存在子部门（删除守卫与左侧树提示共用同一判定）。
     */
    boolean hasChildren(Integer deptId);
}
