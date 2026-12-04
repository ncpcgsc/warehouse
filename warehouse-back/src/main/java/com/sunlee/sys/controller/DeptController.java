package com.sunlee.sys.controller;



import lombok.extern.slf4j.Slf4j;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.PaginationUtil;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.TreeNode;
import com.sunlee.sys.common.TreeNodeBuilder;
import com.sunlee.sys.entity.Dept;
import com.sunlee.sys.service.IDeptService;
import com.sunlee.sys.service.IUserService;
import com.sunlee.sys.vo.DeptVo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.*;
import com.sunlee.sys.exception.BusinessException;

/**
 * <p>
 * InnoDB free: 9216 kB 前端控制器
 * </p>
 *
 * @author sunlee
 * @since 2026-02-20
 */
@RestController
@RequestMapping("/dept")
@Slf4j
public class DeptController {

    @Autowired
    private IDeptService deptService;

    @Autowired
    private IUserService userService;

    /**
     * 加载部门左边的菜单树
     * @param deptVo
     * @return
     */
    @RequestMapping("loadDeptManagerLeftTreeJson")
    public DataGridView loadManagerLeftTreeJson(DeptVo deptVo){
        try {
            //查询出所有的部门，存放进list中
            List<Dept> list = deptService.list();

            List<TreeNode> treeNodes = new ArrayList<>();
            //将部门放入treeNodes中，组装成json
            // v1.1.10: sys_dept.open 可为 NULL，原写法 dept.getOpen()==1 会拆箱 NPE，
            // 冒泡到全局异常后前端只显示"系统繁忙"；改为常量前置，null 视为不展开。
            for (Dept dept : list) {
                Boolean open = Constast.OPEN_TRUE.equals(dept.getOpen());
                treeNodes.add(new TreeNode(dept.getId(),dept.getPid(),dept.getName(),open));
            }
            //构造层级关系
            List<TreeNode> tree = TreeNodeBuilder.build(treeNodes, 0);
            return new DataGridView(tree);
        } catch (Exception e) {
            // 兜底：返回空树，避免异常冒泡成"系统繁忙"，同时在日志留痕便于排查
            log.error("加载部门管理左侧部门树失败", e);
            return new DataGridView(new ArrayList<TreeNode>());
        }
    }

    /**
     * 查询所有部门数据
     * @param deptVo
     * @return
     */
    @RequestMapping("loadAllDept")
    public DataGridView loadAllDept(DeptVo deptVo){
        // v1.8.32 P2-3：limit<=0 在 MP 语义是「全表」，攻击者传 0/-1 即可拉爆
        int safePage = PaginationUtil.safePage(deptVo.getPage());
        long safeLimit = PaginationUtil.safeLimit(deptVo.getLimit(), 10);
        // v1.8.53 候选 / A-01：分页参数夹紧仍留在 Controller（输入边界），
        // 但模糊条件 / id|pid 分组包裹 / ordernum 排序的拼装下沉到
        // IDeptService#pageByCondition，Controller 不再持有 QueryWrapper。
        IPage<Dept> page = deptService.pageByCondition(safePage, safeLimit, deptVo);
        return new DataGridView(page.getTotal(), page.getRecords());
    }

    /**
     * 添加部门
     * @param deptVo
     * @return
     */
    @RequestMapping("addDept")
    public ResultObj addDept(DeptVo deptVo){
        try {
            deptVo.setCreatetime(new Date());
            deptService.save(deptVo);
            return ResultObj.ADD_SUCCESS;
        } catch (BusinessException be) {
            log.error("业务校验失败", be);
            return new ResultObj(Constast.ERROR, be.getMessage());
        } catch (Exception e) {
            log.error("系统操作失败", e);
            return ResultObj.ADD_ERROR;
        }
    }

    /**
     * 加载排序码
     * @return
     */
    @RequestMapping("loadDeptMaxOrderNum")
    public Map<String,Object> loadDeptMaxOrderNum(){
        Map<String,Object> map = new HashMap<String,Object>();
        try {
            // v1.8.53 候选 / A-01：查询与 NULL 排序码兜底下沉到 IDeptService#nextOrderNum，
            // Controller 只保留异常兜底（避免查询失败时前端拿不到默认值）。
            map.put("value", deptService.nextOrderNum());
        } catch (Exception e) {
            log.error("加载部门最大排序码失败", e);
            map.put("value", 1);
        }
        return map;
    }

    /**
     * 更新部门
     * @param deptVo
     * @return
     */
    @RequestMapping("updateDept")
    public ResultObj updateDept(DeptVo deptVo){
        try {
            deptService.updateById(deptVo);
            return ResultObj.UPDATE_SUCCESS;
        } catch (BusinessException be) {
            log.error("业务校验失败", be);
            return new ResultObj(Constast.ERROR, be.getMessage());
        } catch (Exception e) {
            log.error("系统操作失败", e);
            return ResultObj.UPDATE_ERROR;
        }
    }

    /**
     * 检查当前部门是否有子部门
     * @param deptVo
     * @return
     */
    @RequestMapping("checkDeptHasChildrenNode")
    public Map<String,Object> checkDeptHasChildrenNode(DeptVo deptVo){
        Map<String,Object> map = new HashMap<String, Object>();
        // v1.8.53 候选 / A-01：与 deleteDept 的子部门守卫共用同一 Service 判定，避免两处口径漂移
        map.put("value", deptService.hasChildren(deptVo.getId()));
        return map;
    }

    /**
     * 删除部门
     * @param deptVo
     * @return
     */
    @RequestMapping("deleteDept")
    public ResultObj deleteDept(DeptVo deptVo){
        try {
            // v1.5.1: id 判空 + 子部门/用户引用校验——删除后子部门与用户 deptid 悬空成孤儿
            if (deptVo == null || deptVo.getId() == null) {
                return new ResultObj(Constast.ERROR, "部门ID不能为空");
            }
            if (deptService.hasChildren(deptVo.getId())) {
                return new ResultObj(Constast.ERROR, "该部门下存在子部门，请先删除子部门后再删除本部门");
            }
            long userCount = userService.countByDept(deptVo.getId());
            if (userCount > 0) {
                return new ResultObj(Constast.ERROR, "该部门下存在 " + userCount + " 个用户，请先将这些用户调整到其它部门后再删除");
            }
            deptService.removeById(deptVo.getId());
            return ResultObj.DELETE_SUCCESS;
        } catch (BusinessException be) {
            log.error("业务校验失败", be);
            return new ResultObj(Constast.ERROR, be.getMessage());
        } catch (Exception e) {
            log.error("系统操作失败", e);
            return ResultObj.DELETE_ERROR;
        }
    }

}

