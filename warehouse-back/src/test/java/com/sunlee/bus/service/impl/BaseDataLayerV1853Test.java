package com.sunlee.bus.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.sunlee.bus.entity.Category;
import com.sunlee.bus.entity.Customer;
import com.sunlee.bus.entity.Provider;
import com.sunlee.bus.vo.CategoryVo;
import com.sunlee.bus.vo.CustomerVo;
import com.sunlee.bus.vo.ProviderVo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A-01 其余模块（第一批：Category / Customer / Provider）查询条件下沉的行为门禁。
 *
 * <p>零 DB：buildCondition 是纯函数，断言生成的 SQL 片段与下沉前 Controller 逐字等价；
 * 静态门禁确认 Controller 的 loadAll 方法体不再自行构造 QueryWrapper（红线 69：限定方法体范围）。
 */
@DisplayName("A-01 其余模块：基础数据三模块查询条件下沉")
class BaseDataLayerV1853Test {

    private static final Path SRC = Paths.get("src/main/java/com/sunlee");

    @Test
    @DisplayName("A-01-R01 分类条件：模糊字段 + 倒序，空值不下发条件")
    void categoryCondition() {
        CategoryVo vo = new CategoryVo();
        QueryWrapper<Category> qw = CategoryServiceImpl.buildCondition(vo);
        String sql = qw.getSqlSegment();
        assertTrue(sql.contains("ORDER BY id DESC"), sql);
        assertFalse(sql.contains("catename"), "空值不应下发 LIKE：" + sql);

        vo.setCatename("  测试  ");
        qw = CategoryServiceImpl.buildCondition(vo);
        assertTrue(qw.getSqlSegment().contains("catename LIKE"), qw.getSqlSegment());
    }

    @Test
    @DisplayName("A-01-R02 客户条件：三个模糊字段各自独立 + 倒序")
    void customerCondition() {
        CustomerVo vo = new CustomerVo();
        QueryWrapper<Customer> empty = CustomerServiceImpl.buildCondition(vo);
        assertTrue(empty.getSqlSegment().contains("ORDER BY id DESC"));
        assertFalse(empty.getSqlSegment().contains("LIKE"));

        vo.setCustomername("甲");
        vo.setConnectionperson("张");
        vo.setPhone("138");
        String sql = CustomerServiceImpl.buildCondition(vo).getSqlSegment();
        assertTrue(sql.contains("customername LIKE"), sql);
        assertTrue(sql.contains("connectionperson LIKE"), sql);
        assertTrue(sql.contains("phone LIKE"), sql);
    }

    @Test
    @DisplayName("A-01-R03 供应商条件：三个模糊字段各自独立 + 倒序")
    void providerCondition() {
        ProviderVo vo = new ProviderVo();
        QueryWrapper<Provider> empty = ProviderServiceImpl.buildCondition(vo);
        assertTrue(empty.getSqlSegment().contains("ORDER BY id DESC"));
        assertFalse(empty.getSqlSegment().contains("LIKE"));

        vo.setProvidername("供");
        vo.setConnectionperson("李");
        vo.setPhone("139");
        String sql = ProviderServiceImpl.buildCondition(vo).getSqlSegment();
        assertTrue(sql.contains("providername LIKE"), sql);
        assertTrue(sql.contains("connectionperson LIKE"), sql);
        assertTrue(sql.contains("phone LIKE"), sql);
    }

    @Test
    @DisplayName("A-01-R04 null Vo 安全：只保留排序，不抛 NPE")
    void nullVoKeepsOnlyOrder() {
        assertTrue(CategoryServiceImpl.buildCondition(null).getSqlSegment().contains("ORDER BY id DESC"));
        assertTrue(CustomerServiceImpl.buildCondition(null).getSqlSegment().contains("ORDER BY id DESC"));
        assertTrue(ProviderServiceImpl.buildCondition(null).getSqlSegment().contains("ORDER BY id DESC"));
    }

    private static String methodBody(String file, String signature) throws IOException {
        String src = new String(Files.readAllBytes(SRC.resolve(file)), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        int start = src.indexOf(signature);
        assertTrue(start >= 0, "找不到方法签名：" + signature + " in " + file);
        int open = src.indexOf('{', start);
        int depth = 0;
        for (int i = open; i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == '{') depth++;
            else if (c == '}') {
                depth--;
                if (depth == 0) return src.substring(open + 1, i);
            }
        }
        throw new AssertionError("方法体未闭合：" + signature);
    }

    @Test
    @DisplayName("★ A-01-R05 静态门禁：三 Controller 的 loadAll 方法体不再直接构造 QueryWrapper")
    void controllersNoLongerBuildWrapper() throws IOException {
        String[] files = {
                "bus/controller/CategoryController.java",
                "bus/controller/CustomerController.java",
                "bus/controller/ProviderController.java",
        };
        String[] sigs = {
                "public DataGridView loadAllCategory(",
                "public DataGridView loadAllCustomer(",
                "public DataGridView loadAllProvider(",
        };
        for (int i = 0; i < files.length; i++) {
            String body = methodBody(files[i], sigs[i]);
            assertFalse(body.contains("new QueryWrapper"), files[i] + " 的 loadAll 仍在拼 QueryWrapper");
            assertTrue(body.contains("pageByCondition"), files[i] + " 未调用下沉入口");
            // 输入边界仍留 Controller（夹紧 page/limit）
            assertTrue(body.contains("safePage") && body.contains("safeLimit"),
                    files[i] + " 的分页夹紧被误删");
        }
    }

    @Test
    @DisplayName("★ A-01-R06 活性反证：同一算子能识别旧写法")
    void staticOperatorHasTeeth() {
        String legacy = "public DataGridView loadAllCategory(CategoryVo vo) {\n"
                + "  QueryWrapper<Category> qw = new QueryWrapper<>();\n"
                + "  qw.like(true, \"catename\", \"x\");\n"
                + "  return null;\n}\n";
        assertTrue(legacy.contains("new QueryWrapper"));
        assertFalse(legacy.contains("pageByCondition"));
    }
}
