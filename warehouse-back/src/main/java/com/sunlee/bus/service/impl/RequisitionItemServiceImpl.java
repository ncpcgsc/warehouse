package com.sunlee.bus.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sunlee.bus.entity.RequisitionItem;
import com.sunlee.bus.mapper.RequisitionItemMapper;
import com.sunlee.bus.service.IRequisitionItemService;
import org.springframework.stereotype.Service;

@Service
public class RequisitionItemServiceImpl extends ServiceImpl<RequisitionItemMapper, RequisitionItem> implements IRequisitionItemService {

}
