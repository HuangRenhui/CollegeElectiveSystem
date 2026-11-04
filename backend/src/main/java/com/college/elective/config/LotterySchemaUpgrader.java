package com.college.elective.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 抽签改造的「加列」增量升级器（仅非 prod 环境）。
 *
 * <p><b>为什么需要它</b>：{@link DatabaseInitializer} 只会创建缺失的<b>表</b>，
 * 对已存在的表不会做任何改动。老库升级到抽签版本时，
 * {@code semester} 与 {@code course_selection} 缺列会让所有相关 SQL 直接报错。</p>
 *
 * <p><b>安全保障</b>：</p>
 * <ul>
 *   <li>只执行 {@code ADD COLUMN}，不删列、不改类型、不搬数据；</li>
 *   <li>逐列先用 {@link DatabaseMetaData} 判断是否存在，天然幂等；</li>
 *   <li>失败只记录日志，不阻断启动（与建表器口径一致）；</li>
 *   <li>生产环境不启用，改由 {@code scripts/upgrade-lottery-selection.sql} 人工执行。</li>
 * </ul>
 */
@Slf4j
@Component
@Profile("!prod")
@Order(2)
@RequiredArgsConstructor
public class LotterySchemaUpgrader {

    private final DataSource dataSource;
    private final Environment environment;

    /**
     * 表名 → (列名 → 列定义)。
     *
     * <p>列定义（类型 / 默认值 / COMMENT）必须与 {@code db/schema.sql} 和
     * {@code scripts/upgrade-lottery-selection.sql} 保持一致：生产库靠 SQL 脚本升级，
     * 开发库靠本类升级，三处注释不一致会让 {@code SHOW FULL COLUMNS} 查不到枚举取值。</p>
     */
    private static final Map<String, Map<String, String>> COLUMNS = new LinkedHashMap<>();

    static {
        Map<String, String> semester = new LinkedHashMap<>();
        semester.put("selection_mode", "VARCHAR(20) NOT NULL DEFAULT 'LOTTERY' COMMENT '选课模式：本分支固定 LOTTERY-志愿抽签'");
        semester.put("lottery_phase", "VARCHAR(20) NOT NULL DEFAULT 'IDLE' COMMENT '抽签阶段：IDLE/R1_COLLECTING/R1_LOCKED/R1_DRAWING/R1_PUBLISHED/R2_COLLECTING/R2_LOCKED/R2_DRAWING/R2_PUBLISHED/CLOSED'");
        semester.put("wish_start_time", "DATETIME NULL COMMENT '志愿填报开始时间'");
        semester.put("wish_end_time", "DATETIME NULL COMMENT '志愿填报截止时间'");
        semester.put("publish_time", "DATETIME NULL COMMENT '结果公布时间'");
        semester.put("r1_drop_deadline", "DATETIME NULL COMMENT 'R1 退选截止时刻（须早于 R2 填报开始）'");
        semester.put("force_adjust", "TINYINT NOT NULL DEFAULT 1 COMMENT '是否强制接受调剂：1-是（按钮只读）0-否'");
        semester.put("draw_mode", "VARCHAR(10) NOT NULL DEFAULT 'AUTO' COMMENT '抽签执行方式：AUTO-截止后自动出结果 MANUAL-管理员手动执行'");
        COLUMNS.put("semester", semester);

        Map<String, String> selection = new LinkedHashMap<>();
        selection.put("lottery_round", "TINYINT NOT NULL DEFAULT 0 COMMENT '抽签轮次：0-非抽签 1-R1 2-R2'");
        selection.put("drop_locked", "TINYINT NOT NULL DEFAULT 0 COMMENT '本轮结果是否禁止退选：0-可退 1-禁退'");
        COLUMNS.put("course_selection", selection);

        Map<String, String> batch = new LinkedHashMap<>();
        batch.put("attempt_no", "INT NOT NULL DEFAULT 1 COMMENT '同一轮的第几次抽签，从 1 开始'");
        batch.put("status", "VARCHAR(20) NOT NULL DEFAULT 'EFFECTIVE' COMMENT 'EFFECTIVE-本次有效 SUPERSEDED-被重跑覆盖 REVERTED-已回滚'");
        batch.put("void_time", "DATETIME NULL COMMENT '失效/回滚时间（有效批次为空）'");
        batch.put("void_by", "VARCHAR(50) NULL COMMENT '失效/回滚操作人'");
        batch.put("void_reason", "VARCHAR(200) NULL COMMENT '作废原因（重跑/回滚/重开一轮）'");
        batch.put("publish_time", "DATETIME NULL COMMENT '结果公布时刻（未公布为空）'");
        batch.put("publish_by", "VARCHAR(50) NULL COMMENT '结果公布操作人'");
        COLUMNS.put("lottery_batch", batch);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void upgrade() {
        if (!isAutoInitEnabled()) {
            log.debug("数据库自动初始化已关闭，跳过抽签加列检查");
            return;
        }
        try (Connection connection = dataSource.getConnection()) {
            int added = 0;
            for (Map.Entry<String, Map<String, String>> tableEntry : COLUMNS.entrySet()) {
                String table = tableEntry.getKey();
                if (!tableExists(connection, table)) {
                    // 表都不存在时（全新库），建表器已按新 schema 建好，无需加列
                    continue;
                }
                for (Map.Entry<String, String> columnEntry : tableEntry.getValue().entrySet()) {
                    if (columnExists(connection, table, columnEntry.getKey())) {
                        continue;
                    }
                    if (addColumn(connection, table, columnEntry.getKey(), columnEntry.getValue())) {
                        added++;
                    }
                }
            }
            // 批次留档：旧唯一键 (semester_id, round_no) 必须换成带 attempt_no 的键，
            // 否则同一轮第二次抽签仍会 Duplicate entry
            upgradeBatchIndexes(connection);
            createSnapshotTableIfMissing(connection);

            if (added > 0) {
                log.info("抽签改造增量升级完成，新增 {} 个字段", added);
            } else {
                log.debug("抽签改造字段检查完成，无需升级");
            }
        } catch (Exception ex) {
            log.error("抽签改造增量升级失败，应用继续启动。"
                + "请手工执行 scripts/upgrade-lottery-selection.sql。原因：{}", ex.getMessage());
            log.debug("升级异常详情", ex);
        }
    }

    /**
     * 批次表索引升级：删旧唯一键、补新唯一键与查询索引。
     *
     * <p>本类原本只做 {@code ADD COLUMN}，索引不会自动跟随；
     * 若不在这里处理，开发库升级后第二次抽签会直接被旧唯一键拦住。</p>
     */
    private void upgradeBatchIndexes(Connection connection) throws SQLException {
        if (!tableExists(connection, "lottery_batch")) {
            return;
        }
        dropIndexIfExists(connection, "lottery_batch", "uk_sem_round");
        addIndexIfMissing(connection, "lottery_batch", "uk_sem_round_attempt",
            "ALTER TABLE `lottery_batch` ADD UNIQUE KEY `uk_sem_round_attempt` "
                + "(`semester_id`, `round_no`, `attempt_no`)");
        addIndexIfMissing(connection, "lottery_batch", "idx_sem_time",
            "ALTER TABLE `lottery_batch` ADD KEY `idx_sem_time` (`semester_id`, `create_time`)");
        addIndexIfMissing(connection, "lottery_batch", "idx_end_time",
            "ALTER TABLE `lottery_batch` ADD KEY `idx_end_time` (`end_time`)");
    }

    /**
     * 快照表随版本新增，开发库可能早于 {@code DatabaseInitializer} 的建表逻辑，
     * 这里补一次 {@code CREATE TABLE IF NOT EXISTS}，保证抽签落库不会因缺表失败。
     */
    private void createSnapshotTableIfMissing(Connection connection) {
        String ddl = "CREATE TABLE IF NOT EXISTS `lottery_batch_snapshot` ("
            + "`id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID',"
            + "`batch_id` BIGINT NOT NULL COMMENT '批次ID',"
            + "`semester_id` BIGINT NOT NULL COMMENT '学期ID',"
            + "`round_no` INT NOT NULL COMMENT '轮次：1-R1 2-R2',"
            + "`attempt_no` INT NOT NULL DEFAULT 1 COMMENT '同一轮的第几次抽签',"
            + "`content` LONGBLOB NOT NULL COMMENT 'gzip 压缩的抽签输入快照（JSON）',"
            + "`content_hash` CHAR(64) NOT NULL COMMENT '快照原文 SHA-256，用于完整性校验',"
            + "`content_size` INT NOT NULL DEFAULT 0 COMMENT '快照原文字节数',"
            + "`create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',"
            + "PRIMARY KEY (`id`),"
            + "UNIQUE KEY `uk_batch` (`batch_id`),"
            + "KEY `idx_sem_time` (`semester_id`, `create_time`)"
            + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='抽签输入快照表'";
        try (Statement statement = connection.createStatement()) {
            statement.execute(ddl);
        } catch (SQLException ex) {
            log.error("  创建表 [lottery_batch_snapshot] 失败：{}", ex.getMessage());
        }
    }

    private void dropIndexIfExists(Connection connection, String table, String index) {
        try {
            if (!indexExists(connection, table, index)) {
                return;
            }
            try (Statement statement = connection.createStatement()) {
                statement.execute("ALTER TABLE `" + table + "` DROP INDEX `" + index + "`");
                log.info("  删除索引 [{}.{}] 成功", table, index);
            }
        } catch (SQLException ex) {
            log.error("  删除索引 [{}.{}] 失败：{}", table, index, ex.getMessage());
        }
    }

    private void addIndexIfMissing(Connection connection, String table, String index, String sql) {
        try {
            if (indexExists(connection, table, index)) {
                return;
            }
            try (Statement statement = connection.createStatement()) {
                statement.execute(sql);
                log.info("  新增索引 [{}.{}] 成功", table, index);
            }
        } catch (SQLException ex) {
            // 并发启动时另一实例可能刚建完，按已存在处理
            if (ex.getMessage() != null && ex.getMessage().contains("Duplicate key name")) {
                return;
            }
            log.error("  新增索引 [{}.{}] 失败：{}", table, index, ex.getMessage());
        }
    }

    private boolean indexExists(Connection connection, String table, String index) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        try (ResultSet rs = metaData.getIndexInfo(connection.getCatalog(), null, table, false, false)) {
            while (rs.next()) {
                if (index.equalsIgnoreCase(rs.getString("INDEX_NAME"))) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isAutoInitEnabled() {
        String configured = environment.getProperty("elective.database.auto-init");
        return configured == null || Boolean.parseBoolean(configured);
    }

    private boolean tableExists(Connection connection, String table) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        try (ResultSet rs = metaData.getTables(connection.getCatalog(), null, table,
            new String[]{"TABLE"})) {
            return rs.next();
        }
    }

    private boolean columnExists(Connection connection, String table, String column) throws SQLException {
        DatabaseMetaData metaData = connection.getMetaData();
        try (ResultSet rs = metaData.getColumns(connection.getCatalog(), null, table, column)) {
            return rs.next();
        }
    }

    private boolean addColumn(Connection connection, String table, String column, String definition) {
        String sql = "ALTER TABLE `" + table + "` ADD COLUMN `" + column + "` " + definition;
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
            log.info("  新增字段 [{}.{}] 成功", table, column);
            return true;
        } catch (SQLException ex) {
            // 并发启动时另一实例可能刚加完，按已存在处理
            if (ex.getErrorCode() == 1060 || (ex.getMessage() != null
                && ex.getMessage().contains("Duplicate column"))) {
                return false;
            }
            log.error("  新增字段 [{}.{}] 失败：{}", table, column, ex.getMessage());
            return false;
        }
    }
}
