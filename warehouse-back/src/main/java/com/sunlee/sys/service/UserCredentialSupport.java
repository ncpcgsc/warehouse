package com.sunlee.sys.service;

import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.PasswordUtil;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.vo.UserVo;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 用户凭据/个人资料协作者（阶段 4 / I-4：从 {@code UserController} 机械提取）。
 *
 * <p>职责：本人改密（{@link #changePassword}）与个人资料修改（{@link #updateUserInfo}）。
 * 逻辑、分支顺序、文案与原 Controller 内联实现逐字一致；端点签名仍留在 Controller 做薄委托。
 *
 * <p>放在 {@code com.sunlee.sys.service} 包（与 {@link SessionRevocationSupport} 同包）：
 * 不新增包、不改动 "sys 域仅 DataExcelService 反向引用 bus" 的既有分层门禁。
 */
@Component
@Slf4j
public class UserCredentialSupport {

    @Autowired
    private IUserService userService;

    /** v1.8.73 / P1-3：凭据变更后撤销目标会话 */
    @Autowired
    private SessionRevocationSupport sessionRevocationSupport;

    /**
     * 修改用户的密码
     *
     * @param oldPassword 用户的原密码
     * @param newPwdOne   用户第一次输入的新密码
     * @param newPwdTwo   用户第二次输入的新密码
     * @return 结果
     */
    public ResultObj changePassword(String oldPassword, String newPwdOne, String newPwdTwo) {
        // v1.5.1: 入口判空——oldPassword/newPwdOne 为 null 时会在哈希比较或 equals 处 NPE，
        // 冒泡成"系统繁忙"；空密码本就应判为修改失败
        if (StringUtils.isBlank(oldPassword) || StringUtils.isBlank(newPwdOne) || StringUtils.isBlank(newPwdTwo)) {
            return ResultObj.UPDATE_ERROR;
        }
        //1.先通过session获得当前用户的ID
        User user = WebUtils.currentUserOrNull();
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
        if (oldMatch) {
            if (newPwdOne.equals(newPwdTwo)) {
                //3.生成新的密码（统一使用 PBKDF2）
                user1.setPwd(PasswordUtil.hash(newPwdOne));
                userService.updateById(user1);
                // v1.8.73 / P1-3：本人改密后其它设备上的旧会话一并失效
                if (sessionRevocationSupport != null) sessionRevocationSupport.revoke(userId);
                return ResultObj.UPDATE_SUCCESS;
            } else {
                return ResultObj.UPDATE_ERROR;
            }
        } else {
            return ResultObj.UPDATE_ERROR;
        }
    }

    /**
     * 修改用户个人资料
     *
     * @param userVo 资料表单
     * @return 结果
     */
    public ResultObj updateUserInfo(UserVo userVo) {
        // H-1：个人资料修改同样收敛 type/available —— 防越权提权（与 updateUser 口径一致）
        User existing = (userVo != null && userVo.getId() != null) ? userService.getById(userVo.getId()) : null;
        if (existing == null) {
            return new ResultObj(Constast.ERROR, "用户不存在或ID为空");
        }
        userVo.setType(existing.getType());
        userVo.setAvailable(existing.getAvailable());
        userVo.setPwd(null);
        // v1.8.72 / P1-1：头像重命名与旧头像删除下沉到 Service，提交后执行。
        userService.updateUserInfo(userVo);
        User user = WebUtils.currentUserOrNull();
        if (user != null) {
            user.setImgpath(userVo.getImgpath());
            WebUtils.getSession().setAttribute("user", user);
        }
        return ResultObj.UPDATE_SUCCESS;
    }

    /**
     * 返回当前已登录的user（防御性副本：清除密码哈希/盐，避免污染 Session 共享对象）
     *
     * @return 副本；无登录态返回 null
     */
    public User getNowUser() {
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
}
