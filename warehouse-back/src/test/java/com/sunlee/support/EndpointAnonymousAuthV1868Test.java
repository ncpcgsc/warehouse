package com.sunlee.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * v1.8.68 / P1-5：调拨 / 盘点 / 数据备份 / 公告 四类端点的 HTTP 层鉴权覆盖。
 *
 * <p><b>为什么需要</b>：这四个控制器此前<b>没有任何 HTTP 层测试</b>（服务层有
 * {@code TransferServiceImplExecuteTest}、{@code StocktakingServiceImplP35Test} 等），
 * 于是 P0-2 的越权读取可以一路溜到线上 —— 端点层的「匿名可访问」与「跨部门可读」
 * 正是这类测试本该拦住的。盘点更是<b>唯一审核调账入口</b>，鉴权回归风险最高。
 *
 * <p><b>本类覆盖</b>：匿名访问（无 satoken）必须 401（v1.8.64 / ERR-02 语义），
 * 读端点与写端点各取代表；跨部门/越权 id 的行为由
 * {@code TransferItemsScopeV1868Test} 在服务层断言（那里能构造登录态）。
 *
 * <p><b>判别性</b>：同时用静态门禁确认这四个前缀<b>不在</b>放行清单里，
 * 否则「401 通过」可能只是断言没跑到拦截器。
 *
 * @author sunlee
 */
@AutoConfigureMockMvc
@DisplayName("v1.8.68 / P1-5：四类端点匿名访问必须 401")
class EndpointAnonymousAuthV1868Test extends AbstractDbTest {

    private static final Path MAIN_JAVA = Paths.get("src/main/java");
    private static final Path SA_TOKEN_CONFIG =
            MAIN_JAVA.resolve("com/sunlee/sys/config/SaTokenConfigure.java");

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("T-01 ★ 调拨明细读取（本次 IDOR 修复的端点）匿名 → 401")
    void transferItemsRequiresLogin() throws Exception {
        mockMvc.perform(get("/transfer/loadTransferItems").param("transferid", "1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("T-02 ★ 调拨列表匿名 → 401")
    void transferListRequiresLogin() throws Exception {
        mockMvc.perform(get("/transfer/loadAllTransfer"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("T-03 ★ 盘点列表与明细匿名 → 401（盘点是唯一审核调账入口）")
    void stocktakingRequiresLogin() throws Exception {
        mockMvc.perform(get("/stocktaking/loadAllStocktaking"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/stocktaking/loadStocktakingItems").param("stocktakingid", "1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("T-04 ★ 盘点审核（写）匿名 → 401")
    void stocktakingAuditRequiresLogin() throws Exception {
        mockMvc.perform(post("/stocktaking/auditStocktaking").param("id", "1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("T-05 ★ 数据备份列表匿名 → 401")
    void backupListRequiresLogin() throws Exception {
        mockMvc.perform(get("/sys/backup/list"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("T-06 ★ 公告读取匿名 → 401")
    void noticeRequiresLogin() throws Exception {
        mockMvc.perform(get("/notice/loadAllNotice"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("GATE-01 ★ 四类前缀均未出现在放行清单中（否则上面 401 断言是假通过）")
    void prefixesAreNotPublic() throws IOException {
        String src = Files.readString(SA_TOKEN_CONFIG, StandardCharsets.UTF_8);

        // 活性：确实读到了配置类，且放行清单存在
        assertTrue(src.contains("PUBLIC_PATHS"), "未找到放行清单，扫描对象可能已变");
        assertTrue(src.contains("LOGIN_ONLY_PATHS"), "未找到仅登录清单");

        for (String prefix : new String[]{"/transfer", "/stocktaking", "/sys/backup", "/notice"}) {
            assertFalse(src.contains("\"" + prefix + "\""),
                    "放行清单不得整前缀放行 " + prefix + "（否则业务端点将绕过鉴权）");
            assertFalse(src.contains("\"" + prefix + "/**\""),
                    "放行清单不得通配放行 " + prefix + "/**");
        }
    }
}
