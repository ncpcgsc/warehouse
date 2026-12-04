package com.sunlee.bus.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sunlee.bus.entity.StocktakingItem;
import com.sunlee.bus.mapper.StocktakingItemMapper;
import com.sunlee.bus.service.IStocktakingItemService;
import org.springframework.stereotype.Service;

@Service
public class StocktakingItemServiceImpl extends ServiceImpl<StocktakingItemMapper, StocktakingItem> implements IStocktakingItemService {
}
