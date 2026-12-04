package com.sunlee.sys.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.ToString;
import lombok.experimental.Accessors;
import org.springframework.format.annotation.DateTimeFormat;

import java.io.Serializable;
import java.util.Date;

/**
 * <p>
 * InnoDB free: 9216 kB; (`deptid`) REFER `warehouse/sys_dept`(`id`) ON UPDATE CASC
 * </p>
 *
 * @author sunlee
 * @since 2026-01-15
 */
@Data
@EqualsAndHashCode(callSuper = false)
@Accessors(chain = true)
@TableName("sys_user")
@ToString
public class User implements Serializable {

    private static final long serialVersionUID=1L;

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    private String name;

    private String loginname;

    /**
     * 登录密码（MD5+盐值哈希）。
     *
     * <p>标 {@code @JsonIgnore}：该实体会被 {@code LoginController#currentUser} 直接
     * {@code map.put("user", user)} 序列化给前端，不加忽略会把密码哈希与盐值一并暴露，
     * 攻击者可离线爆破。登录校验在 Service 内以 Java 对象读取，不受序列化影响。
     */
    @JsonIgnore
    private String pwd;

    private String address;

    private Integer sex;

    private String remark;

    private Integer deptid;

    /**
     * 所属领用部门（bus_customer.id），用于各部门自行提交出库申请单
     */
    private Integer customerid;

    @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss")
    private Date hiredate;

    /**
     * 上级领导id
     */
    private Integer mgr;

    /**
     * 是否可用，0不可用，1可用
     */
    private Integer available;

    /**
     * 排序码
     */
    private Integer ordernum;

    /**
     * 用户类型[0超级管理员，1管理员，2普通用户]
     */
    private Integer type;

    /**
     * 用户头像地址
     */
    private String imgpath;

    /**
     * 密码盐值。
     *
     * <p>与 {@code pwd} 同理标 {@code @JsonIgnore}：盐值泄露会削弱口令哈希的防护强度，
     * 配合哈希可被离线爆破，禁止随 {@code currentUser} 等接口序列化返回。
     */
    @JsonIgnore
    private String salt;

    /**
     * 领导名称
     */
    @TableField(exist = false)
    private String leadername;

    /**
     * 部门名称
     */
    @TableField(exist = false)
    private String deptname;

    /**
     * 所属领用部门名称
     */
    @TableField(exist = false)
    private String customername;


}
