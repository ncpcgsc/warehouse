package com.sunlee.sys.controller;



import lombok.extern.slf4j.Slf4j;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.PaginationUtil;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.entity.Loginfo;
import com.sunlee.sys.service.ILoginfoService;
import com.sunlee.sys.vo.LoginfoVo;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import com.sunlee.sys.exception.BusinessException;

/**
 * <p>
 * InnoDB free: 9216 kB 前端控制器
 * </p>
 *
 * @author sunlee
 * @since 2026-02-01
 */
@RestController
@RequestMapping("loginfo")
@Slf4j
public class LoginfoController {

    @Autowired
    private ILoginfoService loginfoService;

    /**
     * 查询所有登陆日志的信息
     *
     * @param loginfoVo
     * @return
     */
    @RequestMapping("loadAllLoginfo")
    public DataGridView loadAllLoginfo(LoginfoVo loginfoVo) {
        IPage<Loginfo> page = new Page<Loginfo>(PaginationUtil.safePage(loginfoVo.getPage()), PaginationUtil.safeLimit(loginfoVo.getLimit(), PaginationUtil.DEFAULT_LIMIT));
        QueryWrapper<Loginfo> queryWrapper = new QueryWrapper<Loginfo>();
        //进行模糊查询
        queryWrapper.like(StringUtils.isNotBlank(loginfoVo.getLoginname()), "loginname", loginfoVo.getLoginname());
        queryWrapper.like(StringUtils.isNotBlank(loginfoVo.getLoginip()), "loginip", loginfoVo.getLoginip());
        //数据库中登陆时间要大于用户输入的开始时间且小于用户登陆的结束时间
        queryWrapper.ge(loginfoVo.getStartTime() != null, "logintime", loginfoVo.getStartTime());
        queryWrapper.le(loginfoVo.getEndTime() != null, "logintime", loginfoVo.getEndTime());
        //根据登陆时间进行降序排序
        queryWrapper.orderByDesc("logintime");
        loginfoService.page(page, queryWrapper);
        return new DataGridView(page.getTotal(), page.getRecords());
    }

    /**
     * 删除单条日志
     *
     * @param id
     * @return
     */
    @RequestMapping("deleteLoginfo")
    public ResultObj deleteLoginfo(Integer id) {
        try {
            // v1.5.3: id 为 null 时 removeById 生成 id=NULL 条件删 0 行仍返回"删除成功"
            //（与已修复的 batchDelete 同族），入口短路给出可读提示
            if (id == null) {
                return new ResultObj(Constast.ERROR, "请选择要删除的记录");
            }
            loginfoService.removeById(id);
            return ResultObj.DELETE_SUCCESS;
        } catch (BusinessException be) {
            log.error("业务校验失败", be);
            return new ResultObj(Constast.ERROR, be.getMessage());
        } catch (Exception e) {
            log.error("系统操作失败", e);
            return ResultObj.DELETE_ERROR;
        }
    }

    /**
     * 批量删除
     *
     * @param loginfoVo
     * @return
     */
    @RequestMapping("batchDeleteLoginfo")
    public ResultObj batchDeleteLoginfo(LoginfoVo loginfoVo) {
        try {
            // v1.5.1: ids 为 null 时 for 循环 NPE、为空数组时 removeByIds 生成非法 IN ()，入口短路
            if (loginfoVo.getIds() == null || loginfoVo.getIds().length == 0) {
                return new ResultObj(Constast.ERROR, "请选择要删除的记录");
            }
            Collection<Serializable> idList = new ArrayList<Serializable>();
            for (Integer id : loginfoVo.getIds()) {
                idList.add(id);
            }
            this.loginfoService.removeByIds(idList);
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

