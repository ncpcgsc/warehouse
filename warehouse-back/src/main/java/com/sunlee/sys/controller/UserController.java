package com.sunlee.sys.controller;

import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.common.CollectUtils;


import cn.hutool.core.util.IdUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.sys.common.*;
import com.sunlee.sys.entity.Dept;
import com.sunlee.sys.entity.Role;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.exception.BusinessException;
import com.sunlee.sys.service.IDeptService;
import com.sunlee.sys.service.IRoleService;
import com.sunlee.sys.service.IUserService;
import com.sunlee.sys.vo.UserVo;
import org.apache.commons.lang3.StringUtils;
import cn.hutool.crypto.SecureUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * <p>
 * InnoDB free: 9216 kB; (`deptid`) REFER `warehouse/sys_dept`(`id`) ON UPDATE CASC 前端控制器
 * </p>
 *
 * @author sunlee
 * @since 2026-01-15
 */
@RestController
@RequestMapping("user")
@Slf4j
public class UserController {

    @Autowired
    private IUserService userService;

    @Autowired
    private IDeptService deptService;

    @Autowired
    private IRoleService roleService;

    /**
     * 取当前操作人标识（审计日志用），无登录态时兜底"未知用户"。
     */
    private String currentOperator() {
        User u = WebUtils.currentUserOrNull();
        return (u == null || u.getLoginname() == null) ? "未知用户" : u.getLoginname();
    }

    /**
     * 查询所有用户
     * @param userVo
     * @return
     */
    @RequestMapping("loadAllUser")
    public DataGridView loadAllUser(UserVo userVo){
        // A-01 第三批：查询条件（含 loginname/name 嵌套 OR、type=普通用户、deptid）下沉
        // UserServiceImpl.buildCondition；分页后名称回填仍留 Controller，避免展示逻辑侵入查询层。
        IPage<User> page = userService.pageByCondition(
                PaginationUtil.safePage(userVo.getPage()),
                PaginationUtil.safeLimit(userVo.getLimit(), PaginationUtil.DEFAULT_LIMIT), userVo);

        //将所有用户数据放入list中，批量填充部门名和领导名（消除 N+1 查询）
        List<User> list = page.getRecords();
        // 收集所有部门ID和领导ID，批量查询
        java.util.Set<Integer> deptIds = new java.util.HashSet<>();
        java.util.Set<Integer> mgrIds = new java.util.HashSet<>();
        for (User user : list) {
            if (user.getDeptid() != null) deptIds.add(user.getDeptid());
            if (user.getMgr() != null && user.getMgr() != 0) mgrIds.add(user.getMgr());
        }
        Map<Integer, String> deptNameMap = deptIds.isEmpty() ? java.util.Collections.emptyMap()
                : CollectUtils.toNameMap(deptService.listByIds(deptIds), com.sunlee.sys.entity.Dept::getId, com.sunlee.sys.entity.Dept::getName);
        Map<Integer, String> leaderNameMap = mgrIds.isEmpty() ? java.util.Collections.emptyMap()
                : CollectUtils.toNameMap(userService.listByIds(mgrIds), com.sunlee.sys.entity.User::getId, com.sunlee.sys.entity.User::getName);
        for (User user : list) {
            if (user.getDeptid() != null) {
                user.setDeptname(deptNameMap.get(user.getDeptid()));
            }
            if (user.getMgr() != null && user.getMgr() != 0) {
                user.setLeadername(leaderNameMap.get(user.getMgr()));
            }
        }
        return new DataGridView(page.getTotal(),list);
    }

    /**
     * 加载排序码
     * @return
     */
    @RequestMapping("loadUserMaxOrderNum")
    public Map<String,Object> loadUserMaxOrderNum(){
        Map<String,Object> map = new HashMap<String,Object>();
        try {
            QueryWrapper<User> queryWrapper = new QueryWrapper<User>();
            queryWrapper.orderByDesc("ordernum");
            IPage<User> page = new Page<>(1,1);
            List<User> list = userService.page(page,queryWrapper).getRecords();
            // v1.1.10: sys_user.ordernum 为 DEFAULT NULL，原写法直接 +1 会拆箱 NPE
            Integer max = list.size() > 0 ? list.get(0).getOrdernum() : null;
            map.put("value", max == null ? 1 : max + 1);
        } catch (Exception e) {
            log.error("加载用户最大排序码失败", e);
            map.put("value", 1);
        }
        return map;
    }

    /**
     * 根据部门ID查询用户
     * @param deptId
     * @return
     */
    @RequestMapping("loadUsersByDeptId")
    public DataGridView loadUsersByDeptIp(Integer deptId){
        QueryWrapper<User> queryWrapper = new QueryWrapper<User>();
        queryWrapper.eq(deptId!=null,"deptid",deptId);
        queryWrapper.eq("available",Constast.AVAILABLE_TRUE);
        queryWrapper.eq("type",Constast.USER_TYPE_NORMAL);
        List<User> list = userService.list(queryWrapper);
        return new DataGridView(list);
    }

    /**
     * 把用户名转成拼音
     * @param username
     * @return
     */
    @RequestMapping("changeChineseToPinyin")
    public Map<String,Object> changeChineseToPinyin(String username){
        Map<String,Object> map = new HashMap<String, Object>(16);
        if (null!=username){
            map.put("value", PinyinUtils.getPingYin(username));
        }else {
            map.put("value","");
        }
        return map;
    }

    /**
     * 添加用户
     * @param userVo
     * @return
     */
    @RequestMapping("addUser")
    public ResultObj addUser(UserVo userVo){
        // v1.8.47 M5：必填/唯一性校验与默认值下沉 UserService.createUser（Controller 只接参，
        // 校验链与文案逐字不变）。v1.7.3 背景：该接口为表单绑定，任意/缺失参数会得到全空
        // UserVo，历史上已产生多条 loginname=NULL 脏数据 —— 校验现由 Service 统一把关。
        try {
            // v1.8.60 Major-2：未显式传密码时由 Service 生成随机初始口令，明文只在本次响应
            // 的 data 中返回一次（不落库、不写日志）。管理员须线下告知用户本人。
            String tempPwd = userService.createUser(userVo);
            if (tempPwd != null) {
                log.warn("[审计] 新建用户 loginname={} operator={}（已生成随机初始口令，仅本次响应返回一次）",
                        userVo.getLoginname(), currentOperator());
                // 注意：绝不可复用 ResultObj.ADD_SUCCESS 静态实例再 setData —— 那是全局共享对象，
                // 写入临时口令会泄漏到其它接口的响应里。
                ResultObj ok = new ResultObj(Constast.OK, "添加成功");
                ok.setData(tempPwd);
                return ok;
            }
            return ResultObj.ADD_SUCCESS;
        } catch (BusinessException e) {
            return new ResultObj(Constast.ERROR, e.getMessage());
        } catch (Exception e) {
            log.error("系统操作失败", e);
            return ResultObj.ADD_ERROR;
        }
    }

    /**
     * 根据id查询一个用户
     * @param id  用户id
     * @return
     */
    @RequestMapping("loadUserById")
    public DataGridView loadUserById(Integer id){
        return new DataGridView(userService.getById(id));
    }

    /**
     * 修改用户
     * @param userVo
     * @return
     */
    @RequestMapping("updateUser")
    public ResultObj updateUser(UserVo userVo){
        try {
            // H-1：越权提权收敛 —— 目标用户类型(type)与启用状态(available)一律以库中原值为准，
            // 前端/请求体传什么都被强制覆盖，杜绝通过本接口把普通用户提权为超管或绕过停用。
            User existing = (userVo != null && userVo.getId() != null) ? userService.getById(userVo.getId()) : null;
            if (existing == null) {
                return new ResultObj(Constast.ERROR, "用户不存在或ID为空");
            }
            if (existing.getType() != null && existing.getType() == Constast.USER_TYPE_SUPER) {
                return new ResultObj(Constast.ERROR, "超级管理员账号不允许通过此接口修改");
            }
            userVo.setType(existing.getType());
            userVo.setAvailable(existing.getAvailable());
            userVo.setPwd(null);  // 防止通过此接口篡改密码字段
            userService.updateById(userVo);
            return ResultObj.UPDATE_SUCCESS;
        } catch (BusinessException be) {
            log.error("修改用户失败", be);
            return new ResultObj(Constast.ERROR, be.getMessage());
        } catch (Exception e) {
            log.error("系统操作失败", e);
            return ResultObj.UPDATE_ERROR;
        }
    }

    /**
     * 删除用户
     * @param id
     * @return
     */
    @RequestMapping("deleteUser/{id}")
    public ResultObj deleteUser(@PathVariable("id") Integer id){
        try {
            // H-2：删除用户守卫 —— 超管账号禁删、禁止自删；成功/拒绝均记审计日志
            User target = userService.getById(id);
            if (target == null) {
                return ResultObj.DELETE_ERROR;
            }
            if (target.getType() != null && target.getType() == Constast.USER_TYPE_SUPER) {
                log.warn("[审计] 拒绝删除超级管理员账号 id={} loginname={} operator={}",
                        id, target.getLoginname(), currentOperator());
                return new ResultObj(Constast.ERROR, "超级管理员账号不允许删除");
            }
            User operator = WebUtils.currentUserOrNull();
            if (operator != null && id.equals(operator.getId())) {
                log.warn("[审计] 拒绝用户自删 id={} loginname={}", id, target.getLoginname());
                return new ResultObj(Constast.ERROR, "不允许删除当前登录账号");
            }
            userService.removeById(id);
            log.warn("[审计] 删除用户 id={} loginname={} operator={}",
                    id, target.getLoginname(), currentOperator());
            return ResultObj.DELETE_SUCCESS;
        } catch (BusinessException be) {
            log.error("删除用户失败", be);
            return new ResultObj(Constast.ERROR, be.getMessage());
        } catch (Exception e) {
            log.error("系统操作失败", e);
            return ResultObj.DELETE_ERROR;
        }
    }

    /**
     * 重置用户密码为随机临时口令（v1.8.60：不再重置为固定口令）
     */
    @RequestMapping("resetPwd/{id}")
    public ResultObj resetPwd(@PathVariable("id") Integer id){
        try {
            User user = userService.getById(id);
            if (user == null) {
                return ResultObj.UPDATE_ERROR;
            }
            // H-2：重置密码守卫 —— 超管账号禁止被重置
            if (user.getType() != null && user.getType() == Constast.USER_TYPE_SUPER) {
                log.warn("[审计] 拒绝重置超级管理员密码 id={} loginname={} operator={}",
                        id, user.getLoginname(), currentOperator());
                return new ResultObj(Constast.ERROR, "超级管理员账号密码不允许在此重置");
            }
            // v1.8.60 Major-2：随机临时口令取代固定 "123456"。
            // 明文只在本次响应 data 中返回一次；审计日志只记「已重置」，不记明文。
            String tempPwd = Constast.randomInitialPwd();
            user.setPwd(PasswordUtil.hash(tempPwd));
            userService.updateById(user);
            log.warn("[审计] 重置用户密码 id={} loginname={} operator={}（随机临时口令仅本次响应返回一次）",
                    id, user.getLoginname(), currentOperator());
            ResultObj ok = new ResultObj(Constast.OK, "密码已重置");
            ok.setData(tempPwd);
            return ok;
        } catch (BusinessException be) {
            log.error("重置密码失败", be);
            return new ResultObj(Constast.ERROR, be.getMessage());
        } catch (Exception e) {
            log.error("重置密码失败", e);
            return ResultObj.UPDATE_ERROR;
        }
    }

    /**
     * 根据用户ID查询当前用户是否是其他用户的直属领导
     * @param userId
     * @return
     */
    @RequestMapping("queryMgrByUserId")
    public ResultObj queryMgrByUserId(Integer userId){
        Boolean isMgr = userService.queryMgrByUserId(userId);
        if (isMgr){
            return ResultObj.DELETE_ERROR_NEWS;
        }else {
            return ResultObj.DELETE_QUERY;
        }
    }

    /**
     * 根据用户id查询角色并选中已拥有的角色
     * @param id 用户id
     * @return
     */
    @RequestMapping("initRoleByUserId")
    public DataGridView initRoleByUserId(Integer id){
        //1.查询所有可用的角色
        QueryWrapper<Role> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("available",Constast.AVAILABLE_TRUE);
        List<Map<String, Object>> listMaps = roleService.listMaps(queryWrapper);
        //2.查询当前用户拥有的角色ID集合
        List<Integer> currentUserRoleIds = roleService.queryUserRoleIdsByUid(id);
        for (Map<String, Object> map : listMaps) {
            Boolean LAY_CHECKED=false;
            Integer roleId = (Integer) map.get("id");
            for (Integer rid : currentUserRoleIds) {
                //如果当前用户已有该角色，则让LAY_CHECKED为true。LAY_CHECKED为true时，复选框选中
                // v1.5.1: 关联表脏数据可能带回 null 的 rid，原写法 null.equals 触发 NPE
                if (rid != null && rid.equals(roleId)){
                    LAY_CHECKED=true;
                    break;
                }
            }
            map.put("LAY_CHECKED",LAY_CHECKED);
        }
        return new DataGridView(Long.valueOf(listMaps.size()),listMaps);
    }

    /**
     * 保存用户和角色的关系
     * @param uid 用户的ID
     * @param ids 用户拥有的角色的ID的数组
     * @return
     */
    @RequestMapping("saveUserRole")
    public ResultObj saveUserRole(Integer uid,Integer[] ids){
        try {
            userService.saveUserRole(uid,ids);
            return ResultObj.DISPATCH_SUCCESS;
        } catch (Exception e) {
            log.error("系统操作失败", e);
            return ResultObj.DISPATCH_ERROR;
        }
    }

    /**
     * 修改用户的密码
     * @param oldPassword  用户的原密码
     * @param newPwdOne     用户第一次输入的新密码
     * @param newPwdTwo     用户第二次输入的新密码
     * @return
     */
    @RequestMapping("changePassword")
    public ResultObj changePassword(String oldPassword,String newPwdOne,String newPwdTwo){
        // v1.5.1: 入口判空——oldPassword/newPwdOne 为 null 时会在哈希比较或 equals 处 NPE，
        // 冒泡成"系统繁忙"；空密码本就应判为修改失败
        if (StringUtils.isBlank(oldPassword) || StringUtils.isBlank(newPwdOne) || StringUtils.isBlank(newPwdTwo)) {
            return ResultObj.UPDATE_ERROR;
        }
        //1.先通过session获得当前用户的ID
        User user =WebUtils.currentUserOrNull();
        if (user == null) {
            return new ResultObj(-1, "会话已过期，请重新登录");
        }
        //2.将oldPassword与数据库中的密码对比（兼容旧 MD5 与新 PBKDF2）
        Integer userId = user.getId();
        User user1 = userService.getById(userId);
        if (user1 == null) {
            return new ResultObj(-1, "用户不存在");
        }
        String stored = user1.getPwd();
        boolean oldMatch;
        if (PasswordUtil.isLegacy(stored)) {
            oldMatch = stored.equalsIgnoreCase(PasswordUtil.legacyMd5Hash(oldPassword, user1.getSalt(), Constast.HASHITERATIONS));
        } else {
            oldMatch = PasswordUtil.matches(oldPassword, stored);
        }
        if (oldMatch){
            if (newPwdOne.equals(newPwdTwo)){
                //3.生成新的密码（统一使用 PBKDF2）
                user1.setPwd(PasswordUtil.hash(newPwdOne));
                userService.updateById(user1);
                return ResultObj.UPDATE_SUCCESS;
            }else {
                return ResultObj.UPDATE_ERROR;
            }
        }else {
            return ResultObj.UPDATE_ERROR;
        }
    }

    /**
     * 返回当前已登录的user
     * @return
     */
    @RequestMapping("getNowUser")
    public User getNowUser(){
        // 返回防御性副本：避免直接修改 Session 中共享的 User 对象（如清空密码）污染后续会话读取
        User user = WebUtils.currentUserOrNull();
        if (user == null) {
            return null;
        }
        User copy = new User();
        org.springframework.beans.BeanUtils.copyProperties(user, copy);
        // 返回前清除敏感字段（密码哈希 / 盐）
        copy.setPwd(null);
        copy.setSalt(null);
        return copy;
    }


    /**
     * 修改用户
     * @param userVo
     * @return
     */
    @RequestMapping("updateUserInfo")
    public ResultObj updateUserInfo(UserVo userVo){
        try {
            // H-1：个人资料修改同样收敛 type/available —— 防越权提权（与 updateUser 口径一致）
            User existing = (userVo != null && userVo.getId() != null) ? userService.getById(userVo.getId()) : null;
            if (existing == null) {
                return new ResultObj(Constast.ERROR, "用户不存在或ID为空");
            }
            userVo.setType(existing.getType());
            userVo.setAvailable(existing.getAvailable());
            userVo.setPwd(null);
            //用户头像不是默认图片
            if (!(userVo.getImgpath()!=null&&userVo.getImgpath().equals(Constast.DEFAULT_IMG_GOODS))){
                // v1.5.1: imgpath 为 null 时外层条件为 true 会进入本分支，原写法直接 endsWith 触发 NPE
                if (userVo.getImgpath() != null && userVo.getImgpath().endsWith("_temp")){
                    String newName = AppFileUtils.renameFile(userVo.getImgpath());
                    userVo.setImgpath(newName);
                    //删除原先的图片
                    User oldUser = userService.getById(userVo.getId());
                    if (oldUser != null) {
                        String oldPath = oldUser.getImgpath();
                        AppFileUtils.removeFileByPath(oldPath);
                    }
                    //获取存储在session中的user并重新设置user中的图片地址
                    User user = WebUtils.currentUserOrNull();
                    if (user != null) {
                        user.setImgpath(newName);
                        //重新设置user
                        WebUtils.getSession().setAttribute("user", user);
                    }
                }
            }
            userService.updateById(userVo);
            return ResultObj.UPDATE_SUCCESS;
        } catch (BusinessException be) {
            log.error("修改用户失败", be);
            return new ResultObj(Constast.ERROR, be.getMessage());
        } catch (Exception e) {
            log.error("系统操作失败", e);
            return ResultObj.UPDATE_ERROR;
        }
    }

}

