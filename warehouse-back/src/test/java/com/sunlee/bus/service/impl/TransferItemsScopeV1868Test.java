package com.sunlee.bus.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.sunlee.bus.entity.Transfer;
import com.sunlee.bus.entity.TransferItem;
import com.sunlee.bus.enums.PermCodeEnum;
import com.sunlee.bus.mapper.TransferMapper;
import com.sunlee.bus.service.ITransferItemService;
import com.sunlee.bus.support.GoodsBatchSupport;
import com.sunlee.bus.support.PrivilegeSupport;
import com.sunlee.sys.common.Constast;
import com.sunlee.sys.common.WebUtils;
import com.sunlee.sys.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * v1.8.68 / P0-2：调拨明细读取的部门范围校验（IDOR 修复回归）。
 *
 * <p><b>缺陷</b>：{@code loadTransferItems} 原先只有 {@code eq("transferid", transferid)}
 * + 商品信息回填，<b>没有任何部门范围校验</b>；而同一服务的 {@code loadAllTransfer}
 * 明确写着「普通部门用户强制只看本部门」。持 {@code transfer:view} 的任意登录用户
 * 可遍历自增的 {@code transferid} 读取他部门调拨明细（商品/编码/规格/数量/bookstock）。
 *
 * <p><b>修复口径</b>：先按单据头判定范围，越权与单据不存在一律返回<b>空集</b>
 * （不抛 403，避免用「有无数据」反推单据存在性）；范围判定与列表查询共用
 * {@code resolveScope}，避免两处判定漂移。
 *
 * <p><b>判别性</b>：越权用例同时断言「明细查询与商品回填一次都没发生」，
 * 因此即使有人把范围校验挪到查询之后，本测试也会 FAIL。
 *
 * @author sunlee
 */
@DisplayName("v1.8.68 / P0-2：调拨明细越权读取（IDOR）回归")
class TransferItemsScopeV1868Test {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");
    private static final Path SERVICE_SRC =
            MAIN_JAVA.resolve("com/sunlee/bus/service/impl/TransferServiceImpl.java");
    private static final Path CONTROLLER_SRC =
            MAIN_JAVA.resolve("com/sunlee/bus/controller/TransferController.java");

    private TransferServiceImpl service;
    private TransferMapper baseMapper;
    private ITransferItemService transferItemService;
    private GoodsBatchSupport goodsBatchSupport;
    private PrivilegeSupport privilegeSupport;

    @BeforeEach
    void setUp() {
        service = new TransferServiceImpl();
        baseMapper = mock(TransferMapper.class);
        transferItemService = mock(ITransferItemService.class);
        goodsBatchSupport = mock(GoodsBatchSupport.class);
        privilegeSupport = mock(PrivilegeSupport.class);
        ReflectionTestUtils.setField(service, "baseMapper", baseMapper);
        ReflectionTestUtils.setField(service, "transferItemService", transferItemService);
        ReflectionTestUtils.setField(service, "goodsBatchSupport", goodsBatchSupport);
        ReflectionTestUtils.setField(service, "privilegeSupport", privilegeSupport);
    }

    private static User deptUser(int deptId) {
        return new User().setId(11).setType(1).setCustomerid(deptId).setLoginname("dept" + deptId);
    }

    private static Transfer transfer(int id, Integer from, Integer to) {
        Transfer t = new Transfer();
        t.setId(id);
        t.setFromcustomerid(from);
        t.setTocustomerid(to);
        return t;
    }

    private void stubItems() {
        List<TransferItem> items = new ArrayList<>();
        TransferItem item = new TransferItem();
        item.setTransferid(1);
        item.setGoodsid(100);
        item.setNumber(new java.math.BigDecimal("2.0000"));
        items.add(item);
        when(transferItemService.list(any(Wrapper.class))).thenReturn(items);
    }

    // ===================== 越权 =====================

    @Test
    @DisplayName("T-01 ★ 部门用户读取他部门调拨单明细 → 空集，且明细查询/回填零发生")
    void otherDeptTransferIsNotReadable() {
        when(baseMapper.selectById(1)).thenReturn(transfer(1, 5, 7));
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(deptUser(3));
            when(privilegeSupport.isSuperOrPermitted(any(), any())).thenReturn(false);

            List<TransferItem> items = service.loadTransferItems(1);

            assertTrue(items.isEmpty(), "越权必须返回空集，实际返回 " + items.size() + " 条");
        }
        verify(transferItemService, never()).list(any(Wrapper.class));
        verify(goodsBatchSupport, never()).fillGoodsInfo(any());
    }

    @Test
    @DisplayName("T-02 ★ 无登录态 → fail-closed 空集（不得退化成看全部）")
    void anonymousIsFailClosed() {
        when(baseMapper.selectById(1)).thenReturn(transfer(1, 5, 7));
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(null);

            assertTrue(service.loadTransferItems(1).isEmpty(), "无登录态必须 fail-closed");
        }
        verify(transferItemService, never()).list(any(Wrapper.class));
    }

    @Test
    @DisplayName("T-03 ★ 无归属部门的登录用户 → fail-closed 空集")
    void userWithoutDeptIsFailClosed() {
        when(baseMapper.selectById(1)).thenReturn(transfer(1, 5, 7));
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(deptUser(0).setCustomerid(null));
            when(privilegeSupport.isSuperOrPermitted(any(), any())).thenReturn(false);

            assertTrue(service.loadTransferItems(1).isEmpty(), "无归属部门必须 fail-closed");
        }
        verify(transferItemService, never()).list(any(Wrapper.class));
    }

    @Test
    @DisplayName("T-04 ★ 单据不存在 → 空集（不得用异常暴露差异）")
    void missingTransferReturnsEmpty() {
        when(baseMapper.selectById(999)).thenReturn(null);
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(deptUser(3));
            when(privilegeSupport.isSuperOrPermitted(any(), any())).thenReturn(false);

            assertTrue(service.loadTransferItems(999).isEmpty(), "单据不存在必须返回空集");
        }
        verify(transferItemService, never()).list(any(Wrapper.class));
    }

    @Test
    @DisplayName("T-05 ★ transferid 为 null → 空集，且不查库（防全表扫描）")
    void nullIdDoesNotQuery() {
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(deptUser(3));

            assertTrue(service.loadTransferItems(null).isEmpty(), "null 单号必须返回空集");
        }
        verify(baseMapper, never()).selectById(any());
        verify(transferItemService, never()).list(any(Wrapper.class));
    }

    // ===================== 合法访问 =====================

    @Test
    @DisplayName("T-06 本部门作为调出方 → 正常返回明细并回填商品信息")
    void ownDeptAsFromIsReadable() {
        when(baseMapper.selectById(1)).thenReturn(transfer(1, 3, 7));
        stubItems();
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(deptUser(3));
            when(privilegeSupport.isSuperOrPermitted(any(), any())).thenReturn(false);

            List<TransferItem> items = service.loadTransferItems(1);

            assertEquals(1, items.size(), "本部门调出单应可读");
        }
        verify(goodsBatchSupport).fillGoodsInfo(any());
    }

    @Test
    @DisplayName("T-07 本部门作为调入方 → 正常返回明细")
    void ownDeptAsToIsReadable() {
        when(baseMapper.selectById(1)).thenReturn(transfer(1, 5, 3));
        stubItems();
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(deptUser(3));
            when(privilegeSupport.isSuperOrPermitted(any(), any())).thenReturn(false);

            assertEquals(1, service.loadTransferItems(1).size(), "本部门调入单应可读");
        }
    }

    @Test
    @DisplayName("T-08 超管 / 持 transfer:execute 的角色 → 不受范围限制")
    void privilegedUserSeesAll() {
        when(baseMapper.selectById(1)).thenReturn(transfer(1, 5, 7));
        stubItems();
        User superAdmin = new User().setId(7).setType(Constast.USER_TYPE_SUPER).setLoginname("admin");
        try (MockedStatic<WebUtils> web = mockStatic(WebUtils.class)) {
            web.when(WebUtils::currentUserOrNull).thenReturn(superAdmin);
            when(privilegeSupport.isSuperOrPermitted(any(), any(PermCodeEnum.class))).thenReturn(true);

            assertEquals(1, service.loadTransferItems(1).size(), "特权角色应可读全部调拨明细");
        }
        verify(privilegeSupport).isSuperOrPermitted(any(), any(PermCodeEnum.class));
    }

    // ===================== 静态门禁 =====================

    private static String stripComments(String src) {
        String t = src.replaceAll("(?s)/\\*.*?\\*/", "");
        return t.replaceAll("(?m)//.*$", "");
    }

    @Test
    @DisplayName("GATE-01 ★ 范围校验必须发生在明细查询之前（顺序断言）")
    void scopeCheckPrecedesItemQuery() throws IOException {
        String src = stripComments(Files.readString(SERVICE_SRC, StandardCharsets.UTF_8));

        int methodStart = src.indexOf("public List<TransferItem> loadTransferItems(");
        assertTrue(methodStart > 0, "未找到 loadTransferItems");
        int methodEnd = src.indexOf("\n    }", methodStart);
        String body = src.substring(methodStart, methodEnd);

        // 活性：确实截到了方法体
        assertTrue(body.contains("transferItemService.list("), "方法体截取失败（未含明细查询）");

        int scopeIdx = body.indexOf("isTransferInScope(");
        int queryIdx = body.indexOf("transferItemService.list(");
        assertTrue(scopeIdx > 0, "明细读取必须调用 isTransferInScope 做范围校验");
        assertTrue(scopeIdx < queryIdx,
                "范围校验必须先于明细查询，否则越权请求已经读到了数据");
    }

    @Test
    @DisplayName("GATE-02 ★ 列表与明细共用 resolveScope，不得各自内联判定")
    void scopeIsSharedBetweenListAndItems() throws IOException {
        String src = stripComments(Files.readString(SERVICE_SRC, StandardCharsets.UTF_8));

        assertTrue(src.contains("private Integer resolveScope("), "缺少共享的范围解析方法");
        assertTrue(src.contains("final Integer scope = resolveScope(customerid);"),
                "列表查询必须复用 resolveScope");
        assertTrue(src.contains("Integer scope = resolveScope(null);"),
                "明细读取必须复用 resolveScope，且不接受请求参数指定部门");

        // 负向：明细读取不得接受任何部门过滤参数（否则又回到「参数优先于登录用户」的老坑）
        assertFalse(src.contains("loadTransferItems(Integer transferid, Integer customerid)"),
                "明细读取不得新增部门参数");
    }

    @Test
    @DisplayName("GATE-03 ★ Controller 不得自行做范围判定或透传部门参数")
    void controllerDoesNotBypassScope() throws IOException {
        String src = stripComments(Files.readString(CONTROLLER_SRC, StandardCharsets.UTF_8));

        int start = src.indexOf("public DataGridView loadTransferItems(");
        assertTrue(start > 0, "未找到 Controller#loadTransferItems");
        String signature = src.substring(start, src.indexOf(")", start) + 1);
        assertFalse(signature.contains("customerid"),
                "Controller 不得透传部门参数：范围判定只能在 service 内按登录用户归属完成");
        assertTrue(src.contains("transferService.loadTransferItems(transferid)"),
                "Controller 必须直接委派 service，不得自行查库");
    }
}
