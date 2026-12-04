package com.sunlee.support;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.Rollback;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * 依赖真实数据库的集成测试基类（红线 39/56：需 DB 在线）。
 *
 * <p><b>动机</b>：现有 4 个 {@code @SpringBootTest} 测试类各自散落
 * {@code @SpringBootTest + @Transactional + @Rollback} 三个注解，且均未声明 profile，
 * 直连现场库。本基类把这三注解与 {@code @ActiveProfiles("test")} 收敛到一处，
 * 新增测试类继承本基类即可，避免注解漂移，并显式切换到
 * {@code application-test.yml}（支持 {@code TEST_DB_*} 环境变量指向独立测试库）。
 *
 * <p><b>v1.8.49（批次 5 · T1）独立 schema 落地</b>：
 * <ol>
 *   <li>测试默认连 {@code warehouse_test}（{@code application-test.yml} 的
 *       {@code TEST_DB_NAME} 默认值），与现场库 {@code warehouse} 完全隔离 ——
 *       「现场库零测试写入」从靠 {@code @Rollback} 纪律升级为<b>物理隔离</b>；</li>
 *   <li>本基类 {@code @BeforeEach} 断言 {@code SELECT DATABASE()} 不是生产库名
 *       {@code warehouse}，误连即当场 FAIL（而不是跑完才发现污染了现场）；</li>
 *   <li>测试库构建（一次性）：见 {@code warehouse-back/src/test/resources/sql/README-test-db.md}，
 *       一条 mysqldump 管道即可从现场库刷新夹具；</li>
 *   <li><b>Testcontainers 路径（报告 T1-②，中期）</b>：本机无 Docker，二期改造为
 *       {@code @ServiceConnection MariaDBContainer} + 夹具 SQL 固化挂载到
 *       {@code src/test/resources/sql/}，届时 CI 可完全离线跑。当前阶段先用
 *       独立 schema 达到「现场库零写入 + 可并行 CI 建库」两个目标。</li>
 * </ol>
 *
 * <p><b>零副作用保证</b>：{@code @Transactional} 使每个测试方法包在同一事务，
 * {@code @Rollback} 结束强制回滚，测试期间的 insert/update/delete 均不落库
 * （注意：MyBatis-Plus 批量 updateBatchById / JDBC batchUpdate 同事务内同样回滚）。
 *
 * <p><b>红线 64</b>：子类夹具必须动态选取真实存在的主键（如
 * {@code .orderByAsc("id").last("LIMIT 1")} + 显式 assertNotNull 报「夹具失效」），
 * 禁止硬编码会漂移的业务主键。
 *
 * @author sunlee
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@Rollback
public abstract class AbstractDbTest {

    /** 现场生产库 schema 名（本项目红线固定为 warehouse）——误连即 FAIL */
    private static final String PRODUCTION_SCHEMA = "warehouse";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /**
     * 生产库守卫（T1）：测试绝不允许落进现场库。
     * 每条用例前执行（开销为一条 SELECT，可忽略），晚发现不如不发生。
     */
    @BeforeEach
    void assertNotConnectedToProductionSchema() {
        String schema = jdbcTemplate.queryForObject("SELECT DATABASE()", String.class);
        assertFalse(PRODUCTION_SCHEMA.equalsIgnoreCase(schema),
                "测试连到了生产库 [" + schema + "]！请通过 TEST_DB_NAME 环境变量指向 "
                        + "warehouse_test（默认），或刷新测试库后重试。"
                        + "构建测试库：mysqldump 一条管道，见 src/test/resources/sql/README-test-db.md");
    }
}
