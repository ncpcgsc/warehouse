package com.sunlee.sys.service;

import com.sunlee.sys.config.ExcelDataSchema;
import com.sunlee.sys.exception.BusinessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 「清空数据」的<b>事务内 DELETE 执行器</b>（v1.8.60 / Nit-2 自 {@link DataPurgeService} 抽出）。
 *
 * <p><b>为什么单独成类</b>：这是整个清空流程里唯一「直接拼 SQL 删数据」的地方，
 * 它的正确性依赖三条硬约束（白名单、事务绑定连接、会话变量复位），与编排逻辑（三道闸门、
 * 目标展开、守卫、事后校验）完全正交。混在 550 行的编排类里时，这三条约束的注释与实现
 * 容易被后续改动淹没。
 *
 * <p><b>三条硬约束</b>：
 * <ol>
 *   <li><b>表名白名单</b>：表名在本类内以字符串拼接进 {@code DELETE FROM}，
 *       故强制校验来源必须是 {@link ExcelDataSchema#PURGE_SCOPE}；非白名单一律
 *       <b>在触碰数据库之前</b>抛 {@link BusinessException}；</li>
 *   <li><b>事务绑定连接</b>：必须走 {@code jdbcTemplate.execute(ConnectionCallback)} 拿
 *       事务绑定的同一连接。若改用 {@code dataSource.getConnection()}，拿到的是事务外连接
 *       （autocommit），DELETE 会立即提交，后续失败回滚无效
 *       （v1.8.23 因此出过一次现场数据被清空的事故）；</li>
 *   <li><b>会话级变量同连接同批次</b>：{@code SET FOREIGN_KEY_CHECKS=0} 与 DELETE 必须在
 *       同一连接、同一批次执行（MariaDB 会话级变量不跨 JDBC 调用保留），
 *       且异常路径也必须复位为 1（v1.8.51 / CON-10）。</li>
 * </ol>
 *
 * <p><b>无状态</b>：本类为静态工具，{@link JdbcTemplate} 由调用方传入 ——
 * 这样 {@code SqlTableWhitelistV1860Test} 仍可按原方式
 * （{@code new DataPurgeService()} + 反射注入 {@code jdbcTemplate} + 反射调
 * {@code purgeSelected}）验证闸门前置性，无需加载 Spring 上下文。
 *
 * @Author: sunlee
 * @Date: 2026/12/04
 */
final class PurgeSqlExecutor {

    /**
     * 允许拼接进 DELETE 的表名白名单（v1.8.60 防退化闸门）。
     *
     * <p>来源为 {@link ExcelDataSchema#PURGE_SCOPE}（清空范围 7 张表），与
     * {@link DataPurgeService} 实际产出的表集合完全一致，对现有调用路径零行为变化。
     */
    static final Set<String> PURGEABLE_TABLES =
            Set.copyOf(ExcelDataSchema.PURGE_SCOPE.keySet());

    private PurgeSqlExecutor() {
        throw new AssertionError("工具类，禁止实例化");
    }

    /**
     * 事务内逐表 DELETE（可选：联动清交易时把商品库存数量归零）。
     *
     * @param jdbcTemplate    调用方提供的事务绑定模板（必须处于已开启的事务中）
     * @param tables          待清空的表名（全部必须在 {@link #PURGEABLE_TABLES} 内）
     * @param zeroGoodsNumber 联动清交易但保留商品主数据时，是否把 {@code bus_goods.number} 归零
     * @return 表名 → 实际删除行数（保序）
     * @throws BusinessException 表名不在白名单内（此时尚未触碰数据库）
     */
    static Map<String, Integer> execute(JdbcTemplate jdbcTemplate, List<String> tables, boolean zeroGoodsNumber) {
        // v1.8.60 防退化闸门：表名在本方法内以字符串拼接进 DELETE，
        // 当前调用方只产出 ExcelDataSchema 常量，无注入风险；
        // 此处强制白名单，避免未来改动把变量传进来时静默升级为高危漏洞。
        for (String t : tables) {
            if (t == null || !PURGEABLE_TABLES.contains(t)) {
                throw new BusinessException("内部错误：非法表名 " + t + "，已中止清空");
            }
        }
        Map<String, Integer> deleted = new LinkedHashMap<>();
        jdbcTemplate.execute((ConnectionCallback<Void>) c -> {
            try (Statement st = c.createStatement()) {
                // 会话级变量：必须与 DELETE 同一连接、同一批次，否则不生效
                st.execute("SET FOREIGN_KEY_CHECKS=0;");
                try {
                    for (String t : tables) {
                        int n = st.executeUpdate("DELETE FROM `" + t + "`;");
                        deleted.put(t, n);
                    }
                    // 联动清交易但保留商品主数据时：商品库存数量归零（账本恒等式 Σgoods.number 归 0）
                    if (zeroGoodsNumber) {
                        st.executeUpdate("UPDATE bus_goods SET number = 0 WHERE isdelete = 0;");
                    }
                } finally {
                    // v1.8.51 / CON-10：异常路径也必须复位会话级变量，详见 ExcelImportService#purgeTables
                    st.execute("SET FOREIGN_KEY_CHECKS=1;");
                }
            } catch (SQLException ex) {
                throw new RuntimeException(ex);
            }
            return null;
        });
        return deleted;
    }
}
