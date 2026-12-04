package com.sunlee.bus.controller;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.sunlee.bus.entity.OperationLog;
import com.sunlee.bus.service.IOperationLogService;
import com.sunlee.bus.vo.OperationLogVo;
import com.sunlee.sys.common.DataGridView;
import com.sunlee.sys.common.PaginationUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/operationLog")
public class OperationLogController {

    @Autowired
    private IOperationLogService operationLogService;

    @RequestMapping("loadAllOperationLog")
    public DataGridView loadAllOperationLog(OperationLogVo operationLogVo) {
        // v1.8.32 P2-3：limit<=0 在 MP 语义是「全表」，攻击者传 0/-1 即可拉爆；
        // 页号兜底为 1，每页上限 500
        int safePage = PaginationUtil.safePage(operationLogVo.getPage());
        long safeLimit = PaginationUtil.safeLimit(operationLogVo.getLimit(), 10);
        // A-01 第二批：page/limit 夹紧仍留 Controller（输入边界），查询条件下沉 Service
        // Q-03 的 eq / likeRight 语义随条件一起迁移到 OperationLogServiceImpl#buildCondition。
        IPage<OperationLog> page = operationLogService.pageByCondition(safePage, safeLimit, operationLogVo);
        return new DataGridView(page.getTotal(), page.getRecords());
    }
}
