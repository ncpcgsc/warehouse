package com.sunlee.sys.controller;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.ResultObj;
import com.sunlee.sys.entity.Notice;
import com.sunlee.sys.service.INoticeService;
import com.sunlee.sys.vo.NoticeVo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collection;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 1（I-1）：NoticeController 端点行为直连单测。
 * 重点覆盖历史静默失效点：删除必须按 id、ids 为空短路、批量删除集合装配。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("NoticeController：分页条件 / 按 id 删除 / 批量删除短路")
class NoticeControllerBehaviorTest {

    @Mock
    private INoticeService noticeService;

    @InjectMocks
    private NoticeController controller;

    @Test
    void loadAllNotice_buildsConditionsAndReturnsPage() {
        when(noticeService.page(any(Page.class), any(Wrapper.class))).thenAnswer(inv -> inv.getArgument(0));
        NoticeVo vo = new NoticeVo();
        vo.setTitle("停水");
        vo.setOpername("admin");
        vo.setStartTime(new Date(1000L));
        vo.setEndTime(new Date(2000L));

        var view = controller.loadAllNotice(vo);

        assertEquals(0L, view.getCount());
        verify(noticeService).page(any(Page.class), any(Wrapper.class));
    }

    @Test
    void loadAllNotice_worksWithEmptyFilters() {
        when(noticeService.page(any(Page.class), any(Wrapper.class))).thenAnswer(inv -> inv.getArgument(0));
        assertEquals(0L, controller.loadAllNotice(new NoticeVo()).getCount());
    }

    @Test
    void loadNoticeById_returnsEntity() {
        Notice n = new Notice();
        n.setTitle("t");
        when(noticeService.getById(1)).thenReturn(n);

        var view = controller.loadNoticeById(1);

        assertSame(n, view.getData());
    }

    @Test
    void addNotice_setsCreatetimeAndOperatorFallback() {
        NoticeVo vo = new NoticeVo();

        ResultObj r = controller.addNotice(vo);

        assertSame(ResultObj.ADD_SUCCESS, r);
        assertNotNull(vo.getCreatetime());
        assertEquals("未知用户", vo.getOpername());
        verify(noticeService).save(vo);
    }

    @Test
    void updateNotice_delegates() {
        NoticeVo vo = new NoticeVo();
        assertSame(ResultObj.UPDATE_SUCCESS, controller.updateNotice(vo));
        verify(noticeService).updateById(vo);
    }

    @Test
    void deleteNotice_rejectsNullOrMissingId_andDeletesByIdOnly() {
        assertEquals("公告ID不能为空", controller.deleteNotice(new NoticeVo()).getMsg());
        NoticeVo nullVo = null;
        assertEquals(Constast.ERROR, controller.deleteNotice(nullVo).getCode());

        NoticeVo vo = new NoticeVo();
        vo.setId(12);
        assertSame(ResultObj.DELETE_SUCCESS, controller.deleteNotice(vo));
        verify(noticeService).removeById(12);
        verify(noticeService, never()).removeById(vo);
    }

    @Test
    void batchDeleteNotice_shortCircuitsOnEmptyIds() {
        assertEquals("请选择要删除的记录", controller.batchDeleteNotice(new NoticeVo()).getMsg());
        NoticeVo empty = new NoticeVo();
        empty.setIds(new Integer[0]);
        assertEquals("请选择要删除的记录", controller.batchDeleteNotice(empty).getMsg());
        verify(noticeService, never()).removeByIds(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void batchDeleteNotice_passesIntegerIdsAsCollection() {
        NoticeVo vo = new NoticeVo();
        vo.setIds(new Integer[]{3, 4});

        assertSame(ResultObj.DELETE_SUCCESS, controller.batchDeleteNotice(vo));

        org.mockito.ArgumentCaptor<Collection<Object>> captor =
                org.mockito.ArgumentCaptor.forClass((Class) Collection.class);
        verify(noticeService).removeByIds(captor.capture());
        assertEquals(2, captor.getValue().size());
        assertTrue(captor.getValue().containsAll(java.util.List.of(3, 4)));
    }
}
