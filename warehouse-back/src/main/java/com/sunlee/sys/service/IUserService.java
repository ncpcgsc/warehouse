package com.sunlee.sys.service;

import com.sunlee.sys.entity.User;
import com.sunlee.sys.vo.UserVo;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;

/**
 * <p>
 * InnoDB free: 9216 kB; (`deptid`) REFER `warehouse/sys_dept`(`id`) ON UPDATE CASC 服务类
 * </p>
 *
 * @author sunlee
 * @since 2026-01-15
 */
public interface IUserService extends IService<User> {

    /**
     * A-01 第三批：用户分页列表（loginname/name 嵌套 OR、address 模糊、type=普通用户、
     * deptid 等值、id 倒序）。名称回填仍在 Controller 分页后进行，避免把展示逻辑塞进查询层。
     */
    IPage<User> pageByCondition(long pageNo, long limit, UserVo vo);

    /** A-01 第三批：按登录名取用户（login 端点的等值条件从 Controller 迁入）。 */
    User getByLoginname(String loginname);

    /** 修改个人资料：图片绑定与旧头像清理在服务层完成。 */
    void updateUserInfo(UserVo userVo);

    /**
     * 保存用户和角色的关系
     * @param uid 用户的ID
     * @param ids 用户拥有的角色的ID的数组
     */
    void saveUserRole(Integer uid, Integer[] ids);

    /**
     * 查询当前用户是否是其他用户的直属领导
     * @param userId
     * @return
     */
    Boolean queryMgrByUserId(Integer userId);

    /**
     * 新建用户（校验 + 默认值 + 落库）（v1.8.47 M5 校验下沉）。
     *
     * <p>必填与登录名唯一性校验、默认类型/盐/初始密码/头像的设置全部在本方法内完成，
     * Controller 只接参并把 {@code BusinessException} 翻译为错误响应 ——
     * 与 bus 域「Service 校验」分层一致。
     *
     * <p>背景（v1.7.3）：该接口为表单绑定，任意/缺失参数会得到全空 UserVo，
     * 历史上已产生多条 loginname=NULL 脏数据，故校验不可省略。
     *
     * @param userVo 表单绑定的新用户信息
     * @return 系统生成的随机初始口令明文（仅在未显式传密码时非 null）；
     *         若表单显式传了密码则采用该密码并返回 {@code null}（管理员已知，无需回显）
     * @throws com.sunlee.sys.exception.BusinessException 必填缺失或登录名已存在
     */
    String createUser(UserVo userVo);

    /**
     * v1.8.53 候选 / A-01：统计归属某部门的用户数（部门删除守卫）。
     *
     * <p>原 DeptController.deleteDept 直接对 {@code IUserService} 拼
     * {@code new QueryWrapper<User>().eq("deptid", id)}；查询条件下沉后由本方法持有，
     * Controller 只传 deptId。
     */
    long countByDept(Integer deptId);

    /**
     * v1.8.75 / P2-4：下一个可用排序码（当前最大值 +1，无数据或列为 NULL 时为 1）。
     *
     * <p>原 {@code UserController#loadUserMaxOrderNum} 在 Controller 内拼
     * {@code orderByDesc("ordernum") + page(1,1)} 并做 NULL 兜底；
     * 现统一由本方法持有查询条件，Controller 只保留异常兜底（与
     * {@code IDeptService#nextOrderNum} 同一范式）。
     */
    Integer nextOrderNum();
}
