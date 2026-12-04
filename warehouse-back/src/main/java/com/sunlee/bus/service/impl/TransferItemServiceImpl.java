package com.sunlee.bus.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sunlee.bus.entity.TransferItem;
import com.sunlee.bus.mapper.TransferItemMapper;
import com.sunlee.bus.service.ITransferItemService;
import org.springframework.stereotype.Service;

@Service
public class TransferItemServiceImpl extends ServiceImpl<TransferItemMapper, TransferItem> implements ITransferItemService {
}
