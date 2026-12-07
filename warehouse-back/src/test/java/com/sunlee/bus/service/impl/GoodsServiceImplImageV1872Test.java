package com.sunlee.bus.service.impl;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.vo.GoodsVo;
import com.sunlee.sys.service.UploadImageService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v1.8.72 / P1-1：商品更新时库存以数据库为准，图片路径未变不得删除原图。
 */
class GoodsServiceImplImageV1872Test {

    @Test
    @SuppressWarnings("unchecked")
    void updateGoods_sameImagePath_doesNotDeleteCurrentImage() {
        GoodsServiceImpl service = new GoodsServiceImpl();
        BaseMapper<Goods> mapper = mock(BaseMapper.class);
        UploadImageService imageService = mock(UploadImageService.class);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        ReflectionTestUtils.setField(service, "uploadImageService", imageService);

        Goods existing = new Goods();
        existing.setId(1);
        existing.setGoodsimg("same.png");
        existing.setNumber(new BigDecimal("12.3456"));
        when(mapper.selectById(1)).thenReturn(existing);
        when(mapper.updateById(any(Goods.class))).thenReturn(1);
        when(imageService.normalizeBoundPath("same.png")).thenReturn("same.png");

        GoodsVo vo = new GoodsVo();
        vo.setId(1);
        vo.setGoodsimg("same.png");
        vo.setNumber(BigDecimal.ZERO);

        service.updateGoods(vo);

        assertEquals(new BigDecimal("12.3456"), vo.getNumber(), "库存必须保留数据库原值");
        verify(imageService, never()).deleteAfterCommit(anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void updateGoods_nullImagePath_keepsExistingFile() {
        GoodsServiceImpl service = new GoodsServiceImpl();
        BaseMapper<Goods> mapper = mock(BaseMapper.class);
        UploadImageService imageService = mock(UploadImageService.class);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        ReflectionTestUtils.setField(service, "uploadImageService", imageService);

        Goods existing = new Goods();
        existing.setId(2);
        existing.setGoodsimg("keep.png");
        existing.setNumber(BigDecimal.ONE);
        when(mapper.selectById(2)).thenReturn(existing);
        when(mapper.updateById(any(Goods.class))).thenReturn(1);

        GoodsVo vo = new GoodsVo();
        vo.setId(2);
        vo.setGoodsimg(null);

        service.updateGoods(vo);

        assertEquals("keep.png", vo.getGoodsimg(), "未提交图片时应保留数据库原路径");
        verify(imageService, never()).deleteAfterCommit(anyString());
    }
}
