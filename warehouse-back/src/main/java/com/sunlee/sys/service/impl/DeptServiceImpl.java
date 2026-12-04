package com.sunlee.sys.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.sys.entity.Dept;
import com.sunlee.sys.mapper.DeptMapper;
import com.sunlee.sys.service.IDeptService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sunlee.sys.vo.DeptVo;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.Serializable;
import java.util.List;

/**
 * <p>
 * InnoDB free: 9216 kB 服务实现类
 * </p>
 *
 * @author sunlee
 * @since 2026-02-20
 */
@Service
@Transactional
public class DeptServiceImpl extends ServiceImpl<DeptMapper, Dept> implements IDeptService {

    @Override
    public Dept getById(Serializable id) {
        return super.getById(id);
    }

    @Override
    public boolean update(Dept entity, Wrapper<Dept> updateWrapper){
        return super.update(entity,updateWrapper);
    }

    @Override
    public boolean updateById(Dept entity){
        return super.updateById(entity);
    }

    @Override
    public boolean removeById(Serializable id){
        return super.removeById(id);
    }

    @Override
    public boolean save(Dept entity) {
        return super.save(entity);
    }

    /**
     * v1.8.53 候选 / A-01：部门分页查询条件下沉（原 DeptController.loadAllDept 的
     * QueryWrapper 逐行搬移，<b>行为零改动</b>）。
     *
     * <p>特别保留 {@code and(w -> ...)} 的整体包裹：早期版本写成
     * {@code eq(条件,"id",..).or().eq(条件,"pid",..)}，曾因 AND/OR 优先级让 pid 命中行
     * 绕过全部模糊条件，并在 id 为空时留下悬挂 OR。此处不可简化为两个 eq。
     */
    @Override
    public IPage<Dept> pageByCondition(long pageNo, long limit, DeptVo vo) {
        return page(new Page<>(pageNo, limit), buildCondition(vo));
    }

    /**
     * 构造部门查询条件（纯函数，无 DB / 无 Spring 依赖，便于断言下沉前后 SQL 完全等价）。
     *
     * <p>包级可见即为单测入口，不作为对外 API。
     */
    static QueryWrapper<Dept> buildCondition(DeptVo vo) {
        QueryWrapper<Dept> qw = new QueryWrapper<>();
        if (vo != null) {
            qw.like(StringUtils.isNotBlank(vo.getName()), "name", vo.getName());
            qw.like(StringUtils.isNotBlank(vo.getRemark()), "remark", vo.getRemark());
            qw.like(StringUtils.isNotBlank(vo.getAddress()), "address", vo.getAddress());
            Integer deptId = vo.getId();
            qw.and(deptId != null, w -> w.eq("id", deptId).or().eq("pid", deptId));
        }
        qw.orderByAsc("ordernum");
        return qw;
    }

    /** v1.8.53 候选 / A-01：最大排序码 +1；无数据或列为 NULL 时从 1 开始（原 Controller 口径）。 */
    @Override
    public Integer nextOrderNum() {
        QueryWrapper<Dept> qw = new QueryWrapper<>();
        qw.orderByDesc("ordernum");
        List<Dept> list = page(new Page<>(1, 1), qw).getRecords();
        Integer max = list.isEmpty() ? null : list.get(0).getOrdernum();
        return max == null ? 1 : max + 1;
    }

    /** v1.8.53 候选 / A-01：子部门存在性；用 count 替代原 list().size()，语义等价且少拉数据。 */
    @Override
    public boolean hasChildren(Integer deptId) {
        if (deptId == null) {
            return false;
        }
        QueryWrapper<Dept> qw = new QueryWrapper<>();
        qw.eq("pid", deptId);
        return count(qw) > 0;
    }

}
