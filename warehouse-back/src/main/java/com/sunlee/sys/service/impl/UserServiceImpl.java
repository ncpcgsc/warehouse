package com.sunlee.sys.service.impl;

import cn.hutool.core.util.IdUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sunlee.sys.common.BizAssert;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.PasswordUtil;
import com.sunlee.sys.exception.BusinessException;
import com.sunlee.sys.entity.User;
import com.sunlee.sys.mapper.RoleMapper;
import com.sunlee.sys.mapper.UserMapper;
import com.sunlee.sys.service.IUserService;
import com.sunlee.sys.service.UploadImageService;
import com.sunlee.sys.vo.UserVo;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.Serializable;
import java.util.List;

/**
 * <p>
 * InnoDB free: 9216 kB; (`deptid`) REFER `warehouse/sys_dept`(`id`) ON UPDATE CASC 服务实现类
 * </p>
 *
 * @author sunlee
 * @since 2026-01-15
 */
@Service
@Transactional
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements IUserService {

    @Autowired
    private RoleMapper roleMapper;

    @Autowired
    private UserMapper userMapper;

    @Autowired
    private UploadImageService uploadImageService;

    @Override
    public void updateUserInfo(UserVo userVo) {
        User existing = getById(userVo.getId());
        if (existing == null) {
            throw new BusinessException("用户不存在或ID为空");
        }
        String submittedImage = userVo.getImgpath();
        String normalizedImage = uploadImageService.normalizeBoundPath(submittedImage);
        // 未提交头像字段时保持原图，避免 MyBatis 忽略 null 后误删磁盘文件。
        if (normalizedImage == null || normalizedImage.isBlank()) {
            normalizedImage = existing.getImgpath();
        }
        userVo.setImgpath(normalizedImage);
        updateById(userVo);
        uploadImageService.renameTemporaryAfterCommit(submittedImage);
        if (normalizedImage != null && !normalizedImage.isBlank()
                && !java.util.Objects.equals(existing.getImgpath(), normalizedImage)) {
            uploadImageService.deleteAfterCommit(existing.getImgpath());
        }
    }

    @Override
    public boolean save(User entity) {
        return super.save(entity);
    }

    @Override
    public boolean updateById(User entity) {
        return super.updateById(entity);
    }

    @Override
    public User getById(Serializable id) {
        return super.getById(id);
    }

    @Override
    public boolean removeById(Serializable id) {
        //根据用户id删除用户角色中间表的数据
        roleMapper.deleteRoleUserByUid(id);
        // v1.5.3: 先在删除前读出待删头像路径（User 为物理删除，删后查不到），
        // DB 删除成功后再删文件——原实现在 removeById 之前删文件，若 DB 删除失败
        // 事务回滚，文件已物理消失且不可恢复（库还在但头像 404）
        User user = this.getBaseMapper().selectById(id);
        boolean removed = super.removeById(id);
        if (removed && user != null) {
            uploadImageService.deleteAfterCommit(user.getImgpath());
        }
        return removed;
    }

    /**
     * 保存用户和角色的关系
     * @param uid 用户的ID
     * @param ids 用户拥有的角色的ID的数组
     */
    @Override
    public void saveUserRole(Integer uid, Integer[] ids) {
        //1.根据用户ID删除sys_user_role里面的数据
        roleMapper.deleteRoleUserByUid(uid);
        if (null!=ids&&ids.length>0){
            // 2026-09-06 性能：原为 for 循环逐条 insert，多角色授权 = 多次往返；
            // 改为单条多值 INSERT（语义等价，同事务内整体成功或回滚）。
            roleMapper.insertUserRoles(uid, ids);
        }
    }

    /**
     * 查询当前用户是否是其他用户的直属领导
     * @param userId        当前用户ID
     * @return              true:是  false:否
     */
    @Override
    public Boolean queryMgrByUserId(Integer userId) {
        QueryWrapper<User> queryWrapper = new QueryWrapper<User>();
        queryWrapper.eq("mgr",userId);
        List<User> users = userMapper.selectList(queryWrapper);
        if (null!=users&&users.size()>0){
            return true;
        }else {
            return false;
        }
    }

    /**
     * 新建用户（校验 + 默认值 + 落库）（v1.8.47 M5 校验下沉，自 UserController.addUser 迁入）。
     *
     * <p>校验链与文案与历史逐字一致：登录名非空 → 用户姓名非空 → 登录名唯一（trim 后比对）。
     * 默认值设置（普通用户类型、盐、PBKDF2 初始密码、默认头像）一并内聚到本方法。
     */
    @Override
    public String createUser(UserVo userVo) {
        BizAssert.notBlank(userVo.getLoginname(), "登录名不能为空");
        BizAssert.notBlank(userVo.getName(), "用户姓名不能为空");
        Long dup = count(new QueryWrapper<User>().eq("loginname", userVo.getLoginname().trim()));
        BizAssert.isTrue(dup == null || dup == 0,
                "登录名已存在：" + userVo.getLoginname().trim());
        // 设置类型
        userVo.setType(Constast.USER_TYPE_NORMAL);
        // 设置盐
        String salt = IdUtil.simpleUUID().toUpperCase();
        userVo.setSalt(salt);
        // v1.8.60 Major-2：不再使用固定默认口令 "123456"。
        //  · 表单显式传了密码 → 采用该密码（管理员自定，兼容既有脚本与习惯），不回显；
        //  · 未传 → 生成随机初始口令，明文仅通过返回值交给调用方一次性展示给管理员。
        // 无论哪种路径，落库的都只是 PBKDF2 强哈希，明文不写日志、不落库。
        String explicit = userVo.getPwd();
        boolean hasExplicit = explicit != null && !explicit.trim().isEmpty();
        String initialPwd = hasExplicit ? explicit : Constast.randomInitialPwd();
        userVo.setPwd(PasswordUtil.hash(initialPwd));
        // 设置用户默认头像
        userVo.setImgpath(Constast.DEFAULT_IMG_USER);
        save(userVo);
        return hasExplicit ? null : initialPwd;
    }

    /** v1.8.53 候选 / A-01：部门下用户计数（原 DeptController 的 QueryWrapper 下沉）。 */
    @Override
    public long countByDept(Integer deptId) {
        if (deptId == null) {
            return 0L;
        }
        return count(new QueryWrapper<User>().eq("deptid", deptId));
    }

    /** A-01 第三批：用户列表条件下沉（原 UserController.loadAllUser 逐行搬移）。 */
    @Override
    public IPage<User> pageByCondition(long pageNo, long limit, UserVo vo) {
        return page(new Page<>(pageNo, limit), buildCondition(vo));
    }

    /**
     * 包级纯函数。★{@code loginname/name} 必须整体包在 and(...) 内：
     * 拆成裸 OR 会让非普通用户或跨部门的行绕过后面的 type/deptid 过滤（越权读到超管/他部门）。
     */
    static QueryWrapper<User> buildCondition(UserVo vo) {
        QueryWrapper<User> qw = new QueryWrapper<>();
        if (vo != null) {
            String name = vo.getName();
            qw.and(StringUtils.isNotBlank(name),
                    w -> w.like("loginname", name).or().like("name", name));
            qw.like(StringUtils.isNotBlank(vo.getAddress()), "address", vo.getAddress());
        }
        qw.eq("type", Constast.USER_TYPE_NORMAL);
        if (vo != null && vo.getDeptid() != null) {
            qw.eq("deptid", vo.getDeptid());
        }
        qw.orderByDesc("id");
        return qw;
    }

    @Override
    public User getByLoginname(String loginname) {
        return getOne(buildLoginnameCondition(loginname));
    }

    /** 登录名等值（原 LoginController.login 的 QueryWrapper 逐行搬移）。 */
    static QueryWrapper<User> buildLoginnameCondition(String loginname) {
        return new QueryWrapper<User>().eq("loginname", loginname);
    }

    /**
     * v1.8.75 / P2-4：最大排序码 +1；无数据或列为 NULL 时从 1 开始（原 Controller 口径不变）。
     *
     * <p>{@code sys_user.ordernum} 为 {@code DEFAULT NULL}，原实现直接 {@code max + 1}
     * 会拆箱 NPE（v1.1.10 已修），此处保持同一兜底语义。
     */
    @Override
    public Integer nextOrderNum() {
        QueryWrapper<User> qw = new QueryWrapper<>();
        qw.orderByDesc("ordernum");
        List<User> list = page(new Page<>(1, 1), qw).getRecords();
        Integer max = list.isEmpty() ? null : list.get(0).getOrdernum();
        return max == null ? 1 : max + 1;
    }
}
