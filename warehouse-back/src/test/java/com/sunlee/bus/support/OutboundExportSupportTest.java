package com.sunlee.bus.support;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Goods;
import com.sunlee.bus.entity.Outbound;
import com.sunlee.bus.service.ICustomerService;
import com.sunlee.bus.service.IGoodsService;
import com.sunlee.bus.service.IOutboundService;
import com.sunlee.bus.vo.OutboundVo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletResponse;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阶段 4（I-4）：OutboundExportSupport（从 OutboundController 机械提取的导出协作者）行为单测。
 * 用例由 OutboundControllerBehaviorTest 平移，断言保持一致以证明提取前后等价。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("OutboundExportSupport：模板下载 / 按条件导出 / 空列表短路")
class OutboundExportSupportTest {

    @Mock
    private IOutboundService outboundService;
    @Mock
    private ICustomerService customerService;
    @Mock
    private IGoodsService goodsService;

    @InjectMocks
    private OutboundExportSupport support;

    @Test
    void writeTemplate_writesNonEmptyExcel() throws Exception {
        MockHttpServletResponse resp = new MockHttpServletResponse();
        support.writeTemplate(resp);
        assertTrue(resp.getContentAsByteArray().length > 0);
    }

    @Test
    void export_buildsRowsForMatchedCustomersAndGoods() throws Exception {
        Outbound o1 = new Outbound();
        o1.setCustomerid(1);
        o1.setGoodsid(10);
        o1.setNumber(new BigDecimal("3"));
        o1.setSaleprice(new BigDecimal("2.5"));
        o1.setPaytype("现金");
        o1.setSalestime(new Date(1700000000000L));
        o1.setRemark("r");
        o1.setMonth("202611");
        Outbound o2 = new Outbound();
        o2.setCustomerid(99);
        o2.setGoodsid(88);
        when(outboundService.list(any(QueryWrapper.class))).thenReturn(List.of(o1, o2));
        Customer c = new Customer();
        c.setId(1);
        c.setCustomername("南京一部");
        when(customerService.listByIds(anyCollection())).thenReturn(List.of(c));
        Goods g = new Goods();
        g.setId(10);
        g.setProductcode("P10");
        g.setGoodsname("轴承");
        g.setSize("6204");
        when(goodsService.listByIds(anyCollection())).thenReturn(List.of(g));

        MockHttpServletResponse resp = new MockHttpServletResponse();
        support.export(new OutboundVo(), resp);

        assertTrue(resp.getContentAsByteArray().length > 0);
    }

    @Test
    void export_emptyListSkipsLookups() throws Exception {
        when(outboundService.list(any(QueryWrapper.class))).thenReturn(List.of());
        MockHttpServletResponse resp = new MockHttpServletResponse();

        support.export(new OutboundVo(), resp);

        assertTrue(resp.getContentAsByteArray().length > 0);
        verify(customerService, never()).listByIds(anyCollection());
        verify(goodsService, never()).listByIds(anyCollection());
    }
}
