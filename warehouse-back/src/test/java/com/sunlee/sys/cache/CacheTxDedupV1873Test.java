package com.sunlee.sys.cache;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.AbstractMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW;

/**
 * v1.8.73 / P2-2：同一事务内重复失效同一缓存键只登记一次回调。
 *
 * <p>批量单据里同一商品会被多次 adjustStock，原实现每次都登记一个 afterCommit
 * 回调，提交时重复 remove 同一个 key。这里用独立事务 + 计数 Map 精确验证
 * 「提交前不执行、提交后按不同 key 各执行一次」。
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("v1.8.73 / P2-2：事务内缓存失效去重")
class CacheTxDedupV1873Test {

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void assertNotProductionSchema() {
        String schema = jdbcTemplate.queryForObject("SELECT DATABASE()", String.class);
        assertFalse("warehouse".equalsIgnoreCase(schema), "测试不得连接生产库 warehouse");
    }

    @Test
    @DisplayName("T-01 ★ 同键登记 3 次只 remove 1 次；不同键各自 remove")
    void duplicateEvictionsAreDeduplicated() {
        AtomicInteger removals = new AtomicInteger();
        Map<String, Object> countingMap = new CountingMap(removals);

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(PROPAGATION_REQUIRES_NEW);
        tx.execute(status -> {
            CacheTxSupport.evictAfterCommit(countingMap, "goods:1");
            CacheTxSupport.evictAfterCommit(countingMap, "goods:1");
            CacheTxSupport.evictAfterCommit(countingMap, "goods:1");
            CacheTxSupport.evictAfterCommit(countingMap, "goods:2");
            assertEquals(0, removals.get(), "事务提交前不得执行 remove");
            return null;
        });

        assertEquals(2, removals.get(),
                "同键重复登记应去重：goods:1 与 goods:2 各 remove 一次");
    }

    /** 只统计 remove 调用次数的 Map，其余方法抛错避免误用 */
    private static final class CountingMap extends AbstractMap<String, Object> {
        private final AtomicInteger removals;

        private CountingMap(AtomicInteger removals) {
            this.removals = removals;
        }

        @Override
        public Object remove(Object key) {
            removals.incrementAndGet();
            return null;
        }

        @Override
        public Set<Entry<String, Object>> entrySet() {
            return Set.of();
        }
    }
}
