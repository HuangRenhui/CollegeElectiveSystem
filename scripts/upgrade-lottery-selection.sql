-- =====================================================================
-- 选课机制改造（志愿 + 抽签）增量升级脚本
--
-- 适用：已按旧版 schema.sql 建库、且不希望重建数据的库
--
-- 说明：
--   1. 本脚本只做「加表 / 加列」，不删除、不改写任何既有数据；
--   2. 本分支（feature/wish-lottery-selection）只有志愿抽签，
--      selection_mode 默认值为 'LOTTERY'；老库中的 'FCFS' 值不再参与分支判断；
--   3. 幂等：加列前先用 information_schema 探测，已存在的列直接跳过；
--      建表使用 CREATE TABLE IF NOT EXISTS。本脚本可反复执行，不会报
--      Duplicate column / Table already exists；
--   4. 目标库 = 连接时指定的库（不做默认回退）。开发库可能叫 andon_test 等，
--      务必用 <库名> 参数显式指定，避免升级到错误的库；
--   5. 开发环境（非 prod）应用启动时会自动补齐下列列与表
--      （见 config/LotterySchemaUpgrader.java），本脚本主要用于生产环境手工执行。
--
-- 执行方式（库名必填）：
--   mysql -uroot -p college_elective < scripts/upgrade-lottery-selection.sql
-- =====================================================================

SET NAMES utf8mb4;

-- ---------------------------- 目标库校验 ----------------------------
-- 未指定库时立刻失败：下面的语句会报 "No database selected"，
-- 避免把列加到错误的库上（注意：USE 语句不能被 PREPARE，故不做动态切库）。
SET @guard := IF(DATABASE() IS NULL,
                 'SELECT 1 FROM `__请用_mysql_库名_参数指定目标库__`',
                 'SELECT 1');
PREPARE guard_stmt FROM @guard;
EXECUTE guard_stmt;
DEALLOCATE PREPARE guard_stmt;

-- 加列只作用于已存在的表；全新空库由下面的 CREATE TABLE IF NOT EXISTS 负责
SET @has_semester := (SELECT COUNT(*)
                      FROM information_schema.TABLES
                      WHERE TABLE_SCHEMA = DATABASE()
                        AND TABLE_NAME = 'semester');
SET @has_selection := (SELECT COUNT(*)
                       FROM information_schema.TABLES
                       WHERE TABLE_SCHEMA = DATABASE()
                         AND TABLE_NAME = 'course_selection');

-- ---------------------------- 学期：抽签阶段 ----------------------------
-- 每列独立判断：MySQL 8.0 不支持 ADD COLUMN IF NOT EXISTS，
-- 因此用 information_schema 探测 + 动态 SQL 实现幂等。

-- semester.selection_mode
SET @ddl := (SELECT IF(@has_semester = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `semester` ADD COLUMN `selection_mode` VARCHAR(20) NOT NULL DEFAULT ''LOTTERY'' COMMENT ''选课模式：本分支固定 LOTTERY-志愿抽签''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'semester' AND COLUMN_NAME = 'selection_mode');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- semester.lottery_phase
SET @ddl := (SELECT IF(@has_semester = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `semester` ADD COLUMN `lottery_phase` VARCHAR(20) NOT NULL DEFAULT ''IDLE'' COMMENT ''抽签阶段：IDLE/R1_COLLECTING/R1_LOCKED/R1_DRAWING/R1_PUBLISHED/R2_COLLECTING/R2_LOCKED/R2_DRAWING/R2_PUBLISHED/CLOSED''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'semester' AND COLUMN_NAME = 'lottery_phase');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- semester.wish_start_time
SET @ddl := (SELECT IF(@has_semester = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `semester` ADD COLUMN `wish_start_time` DATETIME DEFAULT NULL COMMENT ''志愿填报开始时间''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'semester' AND COLUMN_NAME = 'wish_start_time');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- semester.wish_end_time
SET @ddl := (SELECT IF(@has_semester = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `semester` ADD COLUMN `wish_end_time` DATETIME DEFAULT NULL COMMENT ''志愿填报截止时间''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'semester' AND COLUMN_NAME = 'wish_end_time');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- semester.publish_time
SET @ddl := (SELECT IF(@has_semester = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `semester` ADD COLUMN `publish_time` DATETIME DEFAULT NULL COMMENT ''结果公布时间''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'semester' AND COLUMN_NAME = 'publish_time');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- semester.r1_drop_deadline
SET @ddl := (SELECT IF(@has_semester = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `semester` ADD COLUMN `r1_drop_deadline` DATETIME DEFAULT NULL COMMENT ''R1 退选截止时刻（须早于 R2 填报开始）''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'semester' AND COLUMN_NAME = 'r1_drop_deadline');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- semester.force_adjust
SET @ddl := (SELECT IF(@has_semester = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `semester` ADD COLUMN `force_adjust` TINYINT NOT NULL DEFAULT 1 COMMENT ''是否强制接受调剂：1-是（按钮只读）0-否''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'semester' AND COLUMN_NAME = 'force_adjust');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- semester.draw_mode
SET @ddl := (SELECT IF(@has_semester = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `semester` ADD COLUMN `draw_mode` VARCHAR(10) NOT NULL DEFAULT ''AUTO'' COMMENT ''抽签执行方式：AUTO-截止后自动出结果 MANUAL-管理员手动执行''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'semester' AND COLUMN_NAME = 'draw_mode');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- ---------------------------- 选课记录：轮次与禁退 ----------------------------
-- course_selection.lottery_round
SET @ddl := (SELECT IF(@has_selection = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `course_selection` ADD COLUMN `lottery_round` TINYINT NOT NULL DEFAULT 0 COMMENT ''抽签轮次：0-非抽签 1-R1 2-R2''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'course_selection' AND COLUMN_NAME = 'lottery_round');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- course_selection.drop_locked
SET @ddl := (SELECT IF(@has_selection = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `course_selection` ADD COLUMN `drop_locked` TINYINT NOT NULL DEFAULT 0 COMMENT ''本轮结果是否禁止退选：0-可退 1-禁退''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'course_selection' AND COLUMN_NAME = 'drop_locked');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- ---------------------------- 志愿表 ----------------------------
CREATE TABLE IF NOT EXISTS `course_wish`
(
    `id`            BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `semester_id`   BIGINT   NOT NULL COMMENT '学期ID',
    `student_id`    BIGINT   NOT NULL COMMENT '学生ID',
    `course_id`     BIGINT   NOT NULL COMMENT '课程ID',
    `round_no`      TINYINT  NOT NULL DEFAULT 1 COMMENT '轮次：1-R1 2-R2',
    `priority`      TINYINT  NOT NULL DEFAULT 1 COMMENT '志愿序，1 为最优先',
    `points`        INT      NOT NULL DEFAULT 0 COMMENT '投入选课点数（表达意愿强度）',
    `accept_adjust` TINYINT  NOT NULL DEFAULT 1 COMMENT '是否接受调剂：0-否 1-是',
    `create_time`   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       TINYINT  NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_student_course_sem_round` (`student_id`, `course_id`, `semester_id`, `round_no`),
    KEY `idx_course_round` (`course_id`, `semester_id`, `round_no`),
    KEY `idx_student_round` (`student_id`, `semester_id`, `round_no`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='选课志愿填报表';

-- ---------------------------- 批次表 ----------------------------
CREATE TABLE IF NOT EXISTS `lottery_batch`
(
    `id`                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `semester_id`       BIGINT       NOT NULL COMMENT '学期ID',
    `round_no`          INT          NOT NULL COMMENT '轮次：1-R1 2-R2',
    `attempt_no`        INT          NOT NULL DEFAULT 1 COMMENT '同一轮的第几次抽签，从 1 开始',
    `status`            VARCHAR(20)  NOT NULL DEFAULT 'EFFECTIVE' COMMENT 'EFFECTIVE-本次有效 SUPERSEDED-被重跑覆盖 REVERTED-已回滚',
    `void_time`         DATETIME              DEFAULT NULL COMMENT '失效/回滚时间（有效批次为空）',
    `void_by`           VARCHAR(50)           DEFAULT NULL COMMENT '失效/回滚操作人',
    `seed`              VARCHAR(128) NOT NULL COMMENT '随机种子（公开，可复算）',
    `weight_strategy`   VARCHAR(20)  NOT NULL DEFAULT 'MIXED' COMMENT '权重策略：RANDOM/POINTS/MIXED',
    `participant_count` INT          NOT NULL DEFAULT 0 COMMENT '参与学生数',
    `wish_count`        INT          NOT NULL DEFAULT 0 COMMENT '志愿总数',
    `hit_count`         INT          NOT NULL DEFAULT 0 COMMENT '中签志愿数（含调剂）',
    `satisfy_rate`      DECIMAL(5, 2)         DEFAULT NULL COMMENT '学生满足率（%）',
    `start_time`        DATETIME     NOT NULL COMMENT '抽签开始时刻',
    `end_time`          DATETIME     NOT NULL COMMENT '抽签结束时刻',
    `operator`          VARCHAR(50)           DEFAULT NULL COMMENT '触发人',
    `create_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`           TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_sem_round_attempt` (`semester_id`, `round_no`, `attempt_no`),
    KEY `idx_sem_time` (`semester_id`, `create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='抽签批次表';

-- ---------------------------- 批次表：逐次留档（存量库升级） ----------------------------
-- 旧版一个学期每轮只允许一条批次（uk_sem_round），重跑/回滚会物理删除，
-- 导致「每次抽签记录」无法保留。这里改为 (semester, round, attempt_no) 唯一，
-- 旧批次保留并标记 status，历史记录不再丢失。
SET @has_lottery_batch := (SELECT COUNT(*)
                           FROM information_schema.TABLES
                           WHERE TABLE_SCHEMA = DATABASE()
                             AND TABLE_NAME = 'lottery_batch');

-- lottery_batch.attempt_no
SET @ddl := (SELECT IF(@has_lottery_batch = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `lottery_batch` ADD COLUMN `attempt_no` INT NOT NULL DEFAULT 1 COMMENT ''同一轮的第几次抽签，从 1 开始''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'lottery_batch' AND COLUMN_NAME = 'attempt_no');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- lottery_batch.status
SET @ddl := (SELECT IF(@has_lottery_batch = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `lottery_batch` ADD COLUMN `status` VARCHAR(20) NOT NULL DEFAULT ''EFFECTIVE'' COMMENT ''EFFECTIVE-本次有效 SUPERSEDED-被重跑覆盖 REVERTED-已回滚''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'lottery_batch' AND COLUMN_NAME = 'status');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- lottery_batch.void_time
SET @ddl := (SELECT IF(@has_lottery_batch = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `lottery_batch` ADD COLUMN `void_time` DATETIME DEFAULT NULL COMMENT ''失效/回滚时间（有效批次为空）''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'lottery_batch' AND COLUMN_NAME = 'void_time');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- lottery_batch.void_by
SET @ddl := (SELECT IF(@has_lottery_batch = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `lottery_batch` ADD COLUMN `void_by` VARCHAR(50) DEFAULT NULL COMMENT ''失效/回滚操作人''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'lottery_batch' AND COLUMN_NAME = 'void_by');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- lottery_batch.void_reason（作废必须留原因）
SET @ddl := (SELECT IF(@has_lottery_batch = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `lottery_batch` ADD COLUMN `void_reason` VARCHAR(200) DEFAULT NULL COMMENT ''作废原因（重跑/回滚/重开一轮）''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'lottery_batch' AND COLUMN_NAME = 'void_reason');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- lottery_batch.publish_time（批次级官方公布时刻）
SET @ddl := (SELECT IF(@has_lottery_batch = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `lottery_batch` ADD COLUMN `publish_time` DATETIME DEFAULT NULL COMMENT ''结果公布时刻（未公布为空）''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'lottery_batch' AND COLUMN_NAME = 'publish_time');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- lottery_batch.publish_by
SET @ddl := (SELECT IF(@has_lottery_batch = 1 AND COUNT(*) = 0,
                       'ALTER TABLE `lottery_batch` ADD COLUMN `publish_by` VARCHAR(50) DEFAULT NULL COMMENT ''结果公布操作人''',
                       'SELECT 1')
             FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'lottery_batch' AND COLUMN_NAME = 'publish_by');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- 必须先删旧唯一键：它仍会阻止同一轮写入第二条批次
SET @has_uk_sem_round := (SELECT COUNT(*)
                          FROM information_schema.STATISTICS
                          WHERE TABLE_SCHEMA = DATABASE()
                            AND TABLE_NAME = 'lottery_batch'
                            AND INDEX_NAME = 'uk_sem_round');
SET @ddl := IF(@has_uk_sem_round > 0,
               'ALTER TABLE `lottery_batch` DROP INDEX `uk_sem_round`',
               'SELECT 1');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

SET @has_uk_sem_round_attempt := (SELECT COUNT(*)
                                  FROM information_schema.STATISTICS
                                  WHERE TABLE_SCHEMA = DATABASE()
                                    AND TABLE_NAME = 'lottery_batch'
                                    AND INDEX_NAME = 'uk_sem_round_attempt');
SET @ddl := IF(@has_lottery_batch = 1 AND @has_uk_sem_round_attempt = 0,
               'ALTER TABLE `lottery_batch` ADD UNIQUE KEY `uk_sem_round_attempt` (`semester_id`, `round_no`, `attempt_no`)',
               'SELECT 1');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

SET @has_idx_sem_time := (SELECT COUNT(*)
                          FROM information_schema.STATISTICS
                          WHERE TABLE_SCHEMA = DATABASE()
                            AND TABLE_NAME = 'lottery_batch'
                            AND INDEX_NAME = 'idx_sem_time');
SET @ddl := IF(@has_lottery_batch = 1 AND @has_idx_sem_time = 0,
               'ALTER TABLE `lottery_batch` ADD KEY `idx_sem_time` (`semester_id`, `create_time`)',
               'SELECT 1');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- 明细保留期清理按批次结束时间扫描
SET @has_idx_end_time := (SELECT COUNT(*)
                          FROM information_schema.STATISTICS
                          WHERE TABLE_SCHEMA = DATABASE()
                            AND TABLE_NAME = 'lottery_batch'
                            AND INDEX_NAME = 'idx_end_time');
SET @ddl := IF(@has_lottery_batch = 1 AND @has_idx_end_time = 0,
               'ALTER TABLE `lottery_batch` ADD KEY `idx_end_time` (`end_time`)',
               'SELECT 1');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- 存量批次回填公布时刻：升级前没有批次级公布信息，只能用批次结束时间近似；
-- 仅对所在学期已进入「已公布/已结束」阶段的有效批次生效，避免把未公布批次误标
SET @has_publish_time := (SELECT COUNT(*)
                          FROM information_schema.COLUMNS
                          WHERE TABLE_SCHEMA = DATABASE()
                            AND TABLE_NAME = 'lottery_batch'
                            AND COLUMN_NAME = 'publish_time');
SET @has_semester_phase := (SELECT COUNT(*)
                            FROM information_schema.COLUMNS
                            WHERE TABLE_SCHEMA = DATABASE()
                              AND TABLE_NAME = 'semester'
                              AND COLUMN_NAME = 'lottery_phase');
SET @ddl := IF(@has_lottery_batch = 1 AND @has_publish_time = 1 AND @has_semester_phase = 1,
               'UPDATE `lottery_batch` b JOIN `semester` s ON s.id = b.semester_id SET b.publish_time = COALESCE(b.publish_time, b.end_time) WHERE b.status = ''EFFECTIVE'' AND b.publish_time IS NULL AND s.lottery_phase IN (''R1_PUBLISHED'', ''R2_PUBLISHED'', ''CLOSED'')',
               'SELECT 1');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;

-- ---------------------------- 抽签输入快照表 ----------------------------
CREATE TABLE IF NOT EXISTS `lottery_batch_snapshot`
(
    `id`           BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `batch_id`     BIGINT   NOT NULL COMMENT '批次ID',
    `semester_id`  BIGINT   NOT NULL COMMENT '学期ID',
    `round_no`     INT      NOT NULL COMMENT '轮次：1-R1 2-R2',
    `attempt_no`   INT      NOT NULL DEFAULT 1 COMMENT '同一轮的第几次抽签',
    `content`      LONGBLOB NOT NULL COMMENT 'gzip 压缩的抽签输入快照（JSON）',
    `content_hash` CHAR(64) NOT NULL COMMENT '快照原文 SHA-256，用于完整性校验',
    `content_size` INT      NOT NULL DEFAULT 0 COMMENT '快照原文字节数',
    `create_time`  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_batch` (`batch_id`),
    KEY `idx_sem_time` (`semester_id`, `create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='抽签输入快照表';

-- ---------------------------- 结果明细表 ----------------------------
CREATE TABLE IF NOT EXISTS `lottery_result`
(
    `id`             BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `batch_id`       BIGINT      NOT NULL COMMENT '批次ID',
    `student_id`     BIGINT      NOT NULL COMMENT '学生ID',
    `course_id`      BIGINT      NOT NULL COMMENT '课程ID',
    `wish_priority`  TINYINT              DEFAULT NULL COMMENT '志愿序',
    `points`         INT                  DEFAULT NULL COMMENT '投入点数',
    `hit`            TINYINT     NOT NULL DEFAULT 0 COMMENT '是否中签：0-未中 1-中签',
    `reason`         VARCHAR(50)          DEFAULT NULL COMMENT '未中原因：CAPACITY_FULL/TIME_CONFLICT/CREDIT_FULL/NOT_ELIGIBLE/COURSE_CANCELLED；中签为 HIT/ADJUST',
    `rank_in_course` INT                  DEFAULT NULL COMMENT '在该课程的投档顺位',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_batch_student_course` (`batch_id`, `student_id`, `course_id`),
    KEY `idx_batch_student` (`batch_id`, `student_id`),
    KEY `idx_batch_course` (`batch_id`, `course_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='抽签结果明细表';

-- ---------------------------- 结果明细：同批次去重唯一键 ----------------------------
-- 存量库可能已有重复明细，直接加唯一键会失败。先执行下面的查询确认：
--   SELECT batch_id, student_id, course_id, COUNT(*) AS cnt
--   FROM lottery_result GROUP BY batch_id, student_id, course_id HAVING cnt > 1;
-- 有结果时先保留 id 最小的一行、删除其余重复行，再执行本脚本的 ALTER。
SET @has_lottery_result := (SELECT COUNT(*)
                            FROM information_schema.TABLES
                            WHERE TABLE_SCHEMA = DATABASE()
                              AND TABLE_NAME = 'lottery_result');
SET @has_uk_batch_student_course := (SELECT COUNT(*)
                                     FROM information_schema.STATISTICS
                                     WHERE TABLE_SCHEMA = DATABASE()
                                       AND TABLE_NAME = 'lottery_result'
                                       AND INDEX_NAME = 'uk_batch_student_course');
SET @ddl := IF(@has_lottery_result = 1 AND @has_uk_batch_student_course = 0,
               'ALTER TABLE `lottery_result` ADD UNIQUE KEY `uk_batch_student_course` (`batch_id`, `student_id`, `course_id`)',
               'SELECT 1');
PREPARE ddl_stmt FROM @ddl;
EXECUTE ddl_stmt;
DEALLOCATE PREPARE ddl_stmt;
