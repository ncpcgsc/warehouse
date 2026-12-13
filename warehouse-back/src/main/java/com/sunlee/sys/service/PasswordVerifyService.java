package com.sunlee.sys.service;


import lombok.extern.slf4j.Slf4j;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.PasswordUtil;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import org.springframework.stereotype.Service;

/**
 * 「再次输入登录密码」二次验证（v1.8.23）。
 *
 * <p>用于备份/恢复数据等高危操作前的身份再确认：会话登录只证明"一次登录"，
 * 而破坏性数据操作要求操作人当场再次证明自己是账号主人，防止会话被他人
 * 借用（离开工位未锁屏）时直接执行覆盖导入/恢复。
 *
 * <p><b>为什么单独成类而不是内联到控制器</b>：{@code DataExcelController} 与
 * {@code DataBackupController} 两个高危控制器共用同一校验；抽出来后口径只有一份，
 * 不会出现"备份要密码、恢复不要密码"的割裂。
 *
 * <p><b>与 {@code LoginController#login} 的关系</b>：校验逻辑（旧 MD5 迭代 +
 * PBKDF2 双兼容、忽略大小写比较）从登录侧逐行对照复制而来。v1.8.43 起旧 MD5
 * 散列统一收敛到 {@link PasswordUtil#legacyMd5Hash}（三处共用一份实现），
 * 登录侧与本服务的口径天然一致，不再各自维护。
 */
@Service
@Slf4j
public class PasswordVerifyService {

    /**
     * 校验当前登录用户输入的明文密码。
     *
     * @param rawPwd 用户本次输入的明文密码
     * @return true=验证通过；未登录/密码不符/密码为空均为 false
     */
    public boolean matchesCurrentUser(String rawPwd) {
        if (rawPwd == null || rawPwd.isEmpty()) {
            return false;
        }
        User user = WebUtils.currentUserOrNull();
        if (user == null) {
            return false;
        }
        // v1.8.81：密码口径收敛到 PasswordUtil.verify（旧 MD5 迭代 + PBKDF2 双兼容、
        // salt NULL 兜底空串、忽略大小写），与 LoginController#login 共用单一真源。
        // verify 内部已含旧 MD5 计算异常兜底（返回 false），语义与收敛前逐字一致。
        return PasswordUtil.verify(rawPwd, user.getPwd(), user.getSalt(), Constast.HASHITERATIONS);
    }
}
