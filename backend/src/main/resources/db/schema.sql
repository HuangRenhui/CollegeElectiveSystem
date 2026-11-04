-- =====================================================================
-- 高校选修课管理系统 - 数据库结构脚本
--
-- 数据库: MySQL 8.0+
-- 字符集: utf8mb4 / utf8mb4_general_ci
--
-- 【使用场景】
--   需要手动创建表结构时使用（创建 college_elective 库并建表）。
--
--   ⚠️ 开发环境通常无需执行本脚本：
--      应用启动时会自动创建缺失的数据表（见 config/DatabaseInitializer.java），
--      且不会删除已有数据。使用其他库名时，只需在 application-dev.yml 中
--      修改连接串的库名即可，无需改动本脚本。
--
-- 【执行方式】
--   mysql -uroot -p < schema.sql
--
-- 【风险提示】
--   ⚠️ 本脚本包含 DROP TABLE IF EXISTS 语句，会清空本系统 22 张表的既有数据，
--      但不会影响同库中其他业务表。生产环境请勿随意执行。
--
-- 【完整初始化顺序】
--   schema.sql → data.sql → demo-data.sql
--   或直接执行一键脚本：mysql -uroot -p < scripts/init-db.sql
-- =====================================================================

CREATE DATABASE IF NOT EXISTS `college_elective`
    DEFAULT CHARACTER SET utf8mb4
    COLLATE utf8mb4_general_ci;

USE `college_elective`;

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

DROP TABLE IF EXISTS `lottery_batch_snapshot`;
DROP TABLE IF EXISTS `lottery_result`;
DROP TABLE IF EXISTS `lottery_batch`;
DROP TABLE IF EXISTS `course_wish`;
DROP TABLE IF EXISTS `message_notice`;
DROP TABLE IF EXISTS `message_subscribe`;
DROP TABLE IF EXISTS `user_wx_bind`;
DROP TABLE IF EXISTS `sys_log`;
DROP TABLE IF EXISTS `course_review`;
DROP TABLE IF EXISTS `notice`;
DROP TABLE IF EXISTS `grade_change_log`;
DROP TABLE IF EXISTS `course_grade`;
DROP TABLE IF EXISTS `course_selection`;
DROP TABLE IF EXISTS `course_schedule`;
DROP TABLE IF EXISTS `course`;
DROP TABLE IF EXISTS `classroom`;
DROP TABLE IF EXISTS `semester`;
DROP TABLE IF EXISTS `student`;
DROP TABLE IF EXISTS `teacher`;
DROP TABLE IF EXISTS `major`;
DROP TABLE IF EXISTS `department`;
DROP TABLE IF EXISTS `sys_user`;

-- ---------------------------------------------------------------------
-- 用户表（统一身份认证，通过 role 区分角色）
-- ---------------------------------------------------------------------
CREATE TABLE `sys_user`
(
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `username`    VARCHAR(50)  NOT NULL COMMENT '登录账号（学号/工号/管理员账号）',
    `password`    VARCHAR(200) NOT NULL COMMENT '密码（Spring Security DelegatingPasswordEncoder 加密）',
    `real_name`   VARCHAR(50)  NOT NULL COMMENT '真实姓名',
    `role`        VARCHAR(20)  NOT NULL COMMENT '角色：STUDENT-学生 TEACHER-教师 ADMIN-管理员',
    `gender`      TINYINT      NOT NULL DEFAULT 0 COMMENT '性别：0-未知 1-男 2-女',
    `phone`       VARCHAR(20)           DEFAULT NULL COMMENT '手机号',
    `email`       VARCHAR(100)          DEFAULT NULL COMMENT '邮箱',
    `avatar`      VARCHAR(255)          DEFAULT NULL COMMENT '头像地址',
    `status`      TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：0-禁用 1-正常',
    `last_login_time` DATETIME          DEFAULT NULL COMMENT '最后登录时间',
    `last_login_ip`   VARCHAR(64)       DEFAULT NULL COMMENT '最后登录IP',
    `remark`      VARCHAR(255)          DEFAULT NULL COMMENT '备注',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0-未删除 1-已删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_username` (`username`),
    KEY `idx_role` (`role`),
    KEY `idx_status` (`status`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='系统用户表';

-- ---------------------------------------------------------------------
-- 院系表
-- ---------------------------------------------------------------------
CREATE TABLE `department`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `dept_code`   VARCHAR(30) NOT NULL COMMENT '院系编码',
    `dept_name`   VARCHAR(80) NOT NULL COMMENT '院系名称',
    `dean_name`   VARCHAR(50)          DEFAULT NULL COMMENT '负责人',
    `contact_phone` VARCHAR(20)        DEFAULT NULL COMMENT '联系电话',
    `description` VARCHAR(255)         DEFAULT NULL COMMENT '简介',
    `sort`        INT         NOT NULL DEFAULT 0 COMMENT '排序值',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_dept_code` (`dept_code`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='院系表';

-- ---------------------------------------------------------------------
-- 专业表
-- ---------------------------------------------------------------------
CREATE TABLE `major`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `major_code`  VARCHAR(30) NOT NULL COMMENT '专业编码',
    `major_name`  VARCHAR(80) NOT NULL COMMENT '专业名称',
    `dept_id`     BIGINT      NOT NULL COMMENT '所属院系ID',
    `degree_type` VARCHAR(20)          DEFAULT '本科' COMMENT '培养层次：本科/专科/研究生',
    `duration`    INT                  DEFAULT 4 COMMENT '学制（年）',
    `description` VARCHAR(255)         DEFAULT NULL COMMENT '专业简介',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_major_code` (`major_code`),
    KEY `idx_dept_id` (`dept_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='专业表';

-- ---------------------------------------------------------------------
-- 学生表（扩展信息，1:1 关联 sys_user）
-- ---------------------------------------------------------------------
CREATE TABLE `student`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `user_id`     BIGINT      NOT NULL COMMENT '用户ID',
    `stu_no`      VARCHAR(30) NOT NULL COMMENT '学号',
    `dept_id`     BIGINT      NOT NULL COMMENT '所属院系ID',
    `major_id`    BIGINT      NOT NULL COMMENT '所属专业ID',
    `class_name`  VARCHAR(50)          DEFAULT NULL COMMENT '行政班级',
    `grade_year`  INT         NOT NULL DEFAULT 1 COMMENT '年级（1-4）',
    `enroll_year` INT                  DEFAULT NULL COMMENT '入学年份',
    `total_credit` DECIMAL(6, 1) NOT NULL DEFAULT 0.0 COMMENT '已获总学分',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_stu_no` (`stu_no`),
    UNIQUE KEY `uk_user_id` (`user_id`),
    KEY `idx_major_id` (`major_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='学生信息表';

-- ---------------------------------------------------------------------
-- 教师表
-- ---------------------------------------------------------------------
CREATE TABLE `teacher`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `user_id`     BIGINT      NOT NULL COMMENT '用户ID',
    `teacher_no`  VARCHAR(30) NOT NULL COMMENT '工号',
    `dept_id`     BIGINT      NOT NULL COMMENT '所属院系ID',
    `title`       VARCHAR(30)          DEFAULT NULL COMMENT '职称：助教/讲师/副教授/教授',
    `research_area` VARCHAR(255)       DEFAULT NULL COMMENT '研究方向',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_teacher_no` (`teacher_no`),
    UNIQUE KEY `uk_user_id` (`user_id`),
    KEY `idx_dept_id` (`dept_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='教师信息表';

-- ---------------------------------------------------------------------
-- 学期表
-- ---------------------------------------------------------------------
CREATE TABLE `semester`
(
    `id`                BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `semester_code`     VARCHAR(30) NOT NULL COMMENT '学期编码，如 2026-2027-1',
    `semester_name`     VARCHAR(50) NOT NULL COMMENT '学期名称，如 2026-2027学年第一学期',
    `start_date`        DATE        NOT NULL COMMENT '学期开始日期',
    `end_date`          DATE        NOT NULL COMMENT '学期结束日期',
    `select_start_time` DATETIME             DEFAULT NULL COMMENT '选课开放时间',
    `select_end_time`   DATETIME             DEFAULT NULL COMMENT '选课截止时间',
    `review_start_time` DATETIME             DEFAULT NULL COMMENT '评价开放开始时间（NULL 表示不限制）',
    `review_end_time`   DATETIME             DEFAULT NULL COMMENT '评价开放结束时间（NULL 表示不限制）',
    `total_weeks`       INT         NOT NULL DEFAULT 20 COMMENT '总教学周数',
    `is_current`        TINYINT     NOT NULL DEFAULT 0 COMMENT '是否当前学期：0-否 1-是',
    `status`            TINYINT     NOT NULL DEFAULT 0 COMMENT '状态：0-未开始 1-选课中 2-进行中 3-已结束',
    `selection_mode`    VARCHAR(20) NOT NULL DEFAULT 'LOTTERY' COMMENT '选课模式：本分支固定 LOTTERY-志愿抽签',
    `lottery_phase`     VARCHAR(20) NOT NULL DEFAULT 'IDLE' COMMENT '抽签阶段：IDLE/R1_COLLECTING/R1_LOCKED/R1_DRAWING/R1_PUBLISHED/R2_COLLECTING/R2_LOCKED/R2_DRAWING/R2_PUBLISHED/CLOSED',
    `wish_start_time`   DATETIME             DEFAULT NULL COMMENT '志愿填报开始时间',
    `wish_end_time`     DATETIME             DEFAULT NULL COMMENT '志愿填报截止时间',
    `publish_time`      DATETIME             DEFAULT NULL COMMENT '结果公布时间',
    `r1_drop_deadline`  DATETIME             DEFAULT NULL COMMENT 'R1 退选截止时刻（须早于 R2 填报开始）',
    `force_adjust`      TINYINT     NOT NULL DEFAULT 1 COMMENT '是否强制接受调剂：1-是（按钮只读）0-否',
    `draw_mode`         VARCHAR(10) NOT NULL DEFAULT 'AUTO' COMMENT '抽签执行方式：AUTO-截止后自动出结果 MANUAL-管理员手动执行',
    `create_time`       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`       DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`           TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_semester_code` (`semester_code`),
    KEY `idx_is_current` (`is_current`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='学期表';

-- ---------------------------------------------------------------------
-- 教室表
-- ---------------------------------------------------------------------
CREATE TABLE `classroom`
(
    `id`          BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `room_no`     VARCHAR(30) NOT NULL COMMENT '教室编号',
    `building`    VARCHAR(50) NOT NULL COMMENT '教学楼',
    `capacity`    INT         NOT NULL DEFAULT 60 COMMENT '容纳人数',
    `room_type`   VARCHAR(20) NOT NULL DEFAULT 'NORMAL' COMMENT '类型：NORMAL-普通 MULTIMEDIA-多媒体 LAB-实验室 GYM-体育场',
    `status`      TINYINT     NOT NULL DEFAULT 1 COMMENT '状态：0-停用 1-可用',
    `create_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_room_no` (`room_no`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='教室表';

-- ---------------------------------------------------------------------
-- 课程表（含开课信息）
-- ---------------------------------------------------------------------
CREATE TABLE `course`
(
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `course_code`    VARCHAR(30)  NOT NULL COMMENT '课程编号',
    `course_name`    VARCHAR(100) NOT NULL COMMENT '课程名称',
    `semester_id`    BIGINT       NOT NULL COMMENT '开课学期ID',
    `dept_id`        BIGINT       NOT NULL COMMENT '开课院系ID',
    `teacher_id`     BIGINT                DEFAULT NULL COMMENT '授课教师ID',
    `credit`         DECIMAL(4, 1) NOT NULL DEFAULT 2.0 COMMENT '学分',
    `hours`          INT          NOT NULL DEFAULT 32 COMMENT '总学时',
    `course_type`    VARCHAR(20)  NOT NULL DEFAULT 'ELECTIVE' COMMENT '课程类型：REQUIRED-必修 ELECTIVE-选修 PUBLIC-公选',
    `exam_type`      VARCHAR(20)  NOT NULL DEFAULT 'EXAM' COMMENT '考核方式：EXAM-考试 CHECK-考查',
    `max_capacity`   INT          NOT NULL DEFAULT 60 COMMENT '最大容量',
    `selected_count` INT          NOT NULL DEFAULT 0 COMMENT '已选人数（Redis 为准，DB 异步/同步兜底）',
    `textbook`       VARCHAR(200)          DEFAULT NULL COMMENT '教材',
    `introduce`      VARCHAR(1000)         DEFAULT NULL COMMENT '课程简介',
    `selectable`     TINYINT      NOT NULL DEFAULT 1 COMMENT '是否可退选：0-不可 1-可',
    `status`         TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：0-下架 1-正常 2-已结课',
    `version`        INT          NOT NULL DEFAULT 0 COMMENT '乐观锁版本号',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`        TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_course_code_semester` (`course_code`, `semester_id`),
    KEY `idx_semester_id` (`semester_id`),
    KEY `idx_teacher_id` (`teacher_id`),
    KEY `idx_dept_id` (`dept_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='课程表';

-- ---------------------------------------------------------------------
-- 上课时间地点表（一门课可有多条排课记录）
-- ---------------------------------------------------------------------
CREATE TABLE `course_schedule`
(
    `id`            BIGINT  NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `course_id`     BIGINT  NOT NULL COMMENT '课程ID',
    `semester_id`   BIGINT  NOT NULL COMMENT '学期ID',
    `classroom_id`  BIGINT           DEFAULT NULL COMMENT '教室ID',
    `day_of_week`   TINYINT NOT NULL COMMENT '星期：1-7',
    `start_section` TINYINT NOT NULL COMMENT '开始节次：1-12',
    `end_section`   TINYINT NOT NULL COMMENT '结束节次：1-12',
    `start_week`    TINYINT NOT NULL DEFAULT 1 COMMENT '起始周',
    `end_week`      TINYINT NOT NULL DEFAULT 16 COMMENT '结束周',
    `week_type`     VARCHAR(10) NOT NULL DEFAULT 'ALL' COMMENT '周次类型：ALL-每周 ODD-单周 EVEN-双周',
    `create_time`   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       TINYINT  NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_course_id` (`course_id`),
    KEY `idx_semester_day` (`semester_id`, `day_of_week`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='课程排课表';

-- ---------------------------------------------------------------------
-- 选课记录表
-- ---------------------------------------------------------------------
CREATE TABLE `course_selection`
(
    `id`          BIGINT   NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `student_id`  BIGINT   NOT NULL COMMENT '学生ID',
    `course_id`   BIGINT   NOT NULL COMMENT '课程ID',
    `semester_id` BIGINT   NOT NULL COMMENT '学期ID',
    `select_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '选课时间',
    `drop_time`   DATETIME          DEFAULT NULL COMMENT '退课时间',
    `status`      TINYINT  NOT NULL DEFAULT 1 COMMENT '状态：0-已退选 1-已选课 2-已修完',
    `score`       DECIMAL(5, 1)      DEFAULT NULL COMMENT '总评成绩（冗余，便于查询）',
    `select_type` TINYINT  NOT NULL DEFAULT 1 COMMENT '选课方式：1-正常选课 2-管理员代选 3-抽签中签 4-调剂中签',
    `lottery_round` TINYINT NOT NULL DEFAULT 0 COMMENT '抽签轮次：0-非抽签 1-R1 2-R2',
    `drop_locked` TINYINT  NOT NULL DEFAULT 0 COMMENT '本轮结果是否禁止退选：0-可退 1-禁退',
    `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`     TINYINT  NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_student_course_semester` (`student_id`, `course_id`, `semester_id`),
    KEY `idx_course_id` (`course_id`),
    KEY `idx_student_semester` (`student_id`, `semester_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='选课记录表';

-- ---------------------------------------------------------------------
-- 成绩表
-- ---------------------------------------------------------------------
CREATE TABLE `course_grade`
(
    `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `selection_id` BIGINT       NOT NULL COMMENT '选课记录ID',
    `student_id`   BIGINT       NOT NULL COMMENT '学生ID',
    `course_id`    BIGINT       NOT NULL COMMENT '课程ID',
    `semester_id`  BIGINT       NOT NULL COMMENT '学期ID',
    `usual_score`  DECIMAL(5, 1)         DEFAULT NULL COMMENT '平时成绩',
    `exam_score`   DECIMAL(5, 1)         DEFAULT NULL COMMENT '期末成绩',
    `total_score`  DECIMAL(5, 1)         DEFAULT NULL COMMENT '总评成绩',
    `grade_point`  DECIMAL(3, 2)         DEFAULT NULL COMMENT '绩点',
    `is_pass`      TINYINT      NOT NULL DEFAULT 0 COMMENT '是否及格：0-否 1-是',
    `status`       TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0-草稿 1-已发布 2-已归档',
    `input_by`     BIGINT                DEFAULT NULL COMMENT '录入人ID',
    `input_time`   DATETIME              DEFAULT NULL COMMENT '录入时间',
    `publish_time` DATETIME              DEFAULT NULL COMMENT '发布时间',
    `remark`       VARCHAR(255)          DEFAULT NULL COMMENT '备注',
    `create_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_selection_id` (`selection_id`),
    KEY `idx_student_semester` (`student_id`, `semester_id`),
    KEY `idx_course_id` (`course_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='课程成绩表';

-- ---------------------------------------------------------------------
-- 成绩更正记录表（发布后对单个学生成绩的撤回/重新发布留痕）
--
-- 【为什么需要独立的留痕表】
--   全量「撤回发布」是整门课的动作，教师自己知道发生了什么；
--   而「单个学生改分」属于成绩更正，必须能回答「谁在什么时候、
--   因为什么、把多少分改成了多少分」，否则无法应对成绩复核。
--   因此即使 course_grade 已经被覆盖，也要把改前/改后的分数留在这里。
--
-- 【与 course_selection 的关系】
--   单生更正<b>不回退</b> course_selection.status（保持 2-已修完）：
--   学生确实修完了课程，只是成绩在更正；若回退为 1，该课会重新出现在
--   课表与时间冲突检测中，学生也会失去教学评价参评资格。
-- ---------------------------------------------------------------------
CREATE TABLE `grade_change_log`
(
    `id`                 BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `grade_id`           BIGINT       NOT NULL COMMENT '成绩记录ID',
    `selection_id`       BIGINT                DEFAULT NULL COMMENT '选课记录ID',
    `student_id`         BIGINT       NOT NULL COMMENT '学生ID',
    `course_id`          BIGINT       NOT NULL COMMENT '课程ID',
    `semester_id`        BIGINT                DEFAULT NULL COMMENT '学期ID',
    `change_type`        VARCHAR(20)  NOT NULL COMMENT '变更类型：REVOKE-撤回更正 PUBLISH-更正后重新发布',
    `before_status`      TINYINT               DEFAULT NULL COMMENT '变更前成绩状态：0-草稿 1-已发布 2-已归档',
    `after_status`       TINYINT               DEFAULT NULL COMMENT '变更后成绩状态',
    `before_usual_score` DECIMAL(5, 1)         DEFAULT NULL COMMENT '变更前平时成绩',
    `after_usual_score`  DECIMAL(5, 1)         DEFAULT NULL COMMENT '变更后平时成绩',
    `before_exam_score`  DECIMAL(5, 1)         DEFAULT NULL COMMENT '变更前期末成绩',
    `after_exam_score`   DECIMAL(5, 1)         DEFAULT NULL COMMENT '变更后期末成绩',
    `before_total_score` DECIMAL(5, 1)         DEFAULT NULL COMMENT '变更前总评成绩',
    `after_total_score`  DECIMAL(5, 1)         DEFAULT NULL COMMENT '变更后总评成绩',
    `reason`             VARCHAR(200) NOT NULL COMMENT '更正原因',
    `operator_id`        BIGINT                DEFAULT NULL COMMENT '操作人（sys_user.id）',
    `operator_name`      VARCHAR(50)           DEFAULT NULL COMMENT '操作人登录账号',
    `create_time`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`        DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`            TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_course_id` (`course_id`),
    KEY `idx_grade_id` (`grade_id`),
    KEY `idx_student_id` (`student_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='成绩更正记录表';

-- ---------------------------------------------------------------------
-- 课程评价表（学生评教）
--
-- 【设计要点】
--   1. UNIQUE KEY (selection_id) 保证「一选课一评价」，天然支持重修课程独立评价；
--   2. average_score 为四个维度的算术平均，冗余存储以便列表排序与统计；
--   3. anonymous = 1 时，教师端与公开列表需隐藏学生身份（VO 层过滤）；
--   4. status：1-已提交 2-已公开（教师可见）3-已隐藏（违规下架）；
--   5. 删除评价采用物理删除，否则 selection_id 唯一键会阻挡学生重新提交。
-- ---------------------------------------------------------------------
CREATE TABLE `course_review`
(
    `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `selection_id`   BIGINT       NOT NULL COMMENT '选课记录ID（唯一，一选课一评价）',
    `student_id`     BIGINT       NOT NULL COMMENT '学生ID',
    `course_id`      BIGINT       NOT NULL COMMENT '课程ID',
    `teacher_id`     BIGINT                DEFAULT NULL COMMENT '授课教师ID（冗余，便于按教师统计）',
    `semester_id`    BIGINT       NOT NULL COMMENT '学期ID',
    `score_content`  TINYINT      NOT NULL DEFAULT 5 COMMENT '教学内容评分：1-5',
    `score_teaching` TINYINT      NOT NULL DEFAULT 5 COMMENT '教学方法评分：1-5',
    `score_attitude` TINYINT      NOT NULL DEFAULT 5 COMMENT '教学态度评分：1-5',
    `score_gain`     TINYINT      NOT NULL DEFAULT 5 COMMENT '学习收获评分：1-5',
    `average_score`  DECIMAL(3, 1) NOT NULL DEFAULT 0.0 COMMENT '综合评分（四维平均）',
    `content`        VARCHAR(500)          DEFAULT NULL COMMENT '文字评价',
    `anonymous`      TINYINT      NOT NULL DEFAULT 1 COMMENT '是否匿名：0-实名 1-匿名',
    `status`         TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1-已提交 2-已公开 3-已隐藏',
    `submit_time`    DATETIME              DEFAULT NULL COMMENT '提交时间',
    `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_selection_id` (`selection_id`),
    KEY `idx_course_status` (`course_id`, `status`),
    KEY `idx_teacher_semester` (`teacher_id`, `semester_id`),
    KEY `idx_student_semester` (`student_id`, `semester_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='课程评价表';

-- ---------------------------------------------------------------------
-- 公告表
-- ---------------------------------------------------------------------
CREATE TABLE `notice`
(
    `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `title`        VARCHAR(150) NOT NULL COMMENT '标题',
    `content`      TEXT         NOT NULL COMMENT '内容',
    `notice_type`  VARCHAR(20)  NOT NULL DEFAULT 'SYSTEM' COMMENT '类型：SYSTEM-系统 SELECTION-选课 EXAM-考试',
    `target_role`  VARCHAR(20)  NOT NULL DEFAULT 'ALL' COMMENT '目标角色：ALL/STUDENT/TEACHER',
    `publisher_id` BIGINT                DEFAULT NULL COMMENT '发布人ID',
    `publisher`    VARCHAR(50)           DEFAULT NULL COMMENT '发布人姓名',
    `top_flag`     TINYINT      NOT NULL DEFAULT 0 COMMENT '是否置顶：0-否 1-是',
    `view_count`   INT          NOT NULL DEFAULT 0 COMMENT '浏览量',
    `status`       TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：0-草稿 1-已发布 2-已下架',
    `publish_time` DATETIME              DEFAULT NULL COMMENT '发布时间',
    `create_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_status_publish` (`status`, `publish_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='系统公告表';

-- ---------------------------------------------------------------------
-- 操作日志表
-- ---------------------------------------------------------------------
CREATE TABLE `sys_log`
(
    `id`            BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `user_id`       BIGINT                DEFAULT NULL COMMENT '操作人ID',
    `username`      VARCHAR(50)           DEFAULT NULL COMMENT '操作人账号',
    `module`        VARCHAR(50)           DEFAULT NULL COMMENT '业务模块',
    `operation`     VARCHAR(100)          DEFAULT NULL COMMENT '操作描述',
    `method`        VARCHAR(200)          DEFAULT NULL COMMENT '请求方法',
    `request_uri`   VARCHAR(255)          DEFAULT NULL COMMENT '请求地址',
    `request_param` TEXT                  DEFAULT NULL COMMENT '请求参数',
    `ip`            VARCHAR(64)           DEFAULT NULL COMMENT '操作IP',
    `cost_time`     BIGINT                DEFAULT NULL COMMENT '耗时（毫秒）',
    `success`       TINYINT      NOT NULL DEFAULT 1 COMMENT '是否成功：0-失败 1-成功',
    `error_msg`     VARCHAR(1000)         DEFAULT NULL COMMENT '异常信息',
    `create_time`   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    KEY `idx_user_id` (`user_id`),
    KEY `idx_create_time` (`create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='系统操作日志表';

-- ---------------------------------------------------------------------
-- 微信身份绑定表
--   说明：独立于 sys_user，便于同一系统账号绑定多个微信应用
--        （公众号 + 小程序），也避免侵入核心账号表。
--   安全：一个微信身份只能绑定一个系统账号（唯一索引兜底）。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `user_wx_bind`;
CREATE TABLE `user_wx_bind`
(
    `id`          BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `user_id`     BIGINT       NOT NULL COMMENT '系统用户ID',
    `wx_appid`    VARCHAR(64)  NOT NULL COMMENT '微信应用AppID',
    `open_id`     VARCHAR(64)  NOT NULL COMMENT '微信OpenID',
    `union_id`    VARCHAR(64)           DEFAULT NULL COMMENT '微信UnionID（开放平台）',
    `nickname`    VARCHAR(64)           DEFAULT NULL COMMENT '微信昵称',
    `avatar_url`  VARCHAR(255)          DEFAULT NULL COMMENT '微信头像地址',
    `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '绑定时间',
    `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_appid_openid` (`wx_appid`, `open_id`),
    KEY `idx_user_id` (`user_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='微信身份绑定表';

-- ---------------------------------------------------------------------
-- 消息订阅关系表
--   说明：微信订阅消息「一次授权只能发一条」，故记录剩余可发送次数，
--        每次授权 +1、每发送 -1，归零后需重新引导用户授权。
--   续期设计：小程序端在用户需要通知的时刻再引导，不在启动时打扰。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `message_subscribe`;
CREATE TABLE `message_subscribe`
(
    `id`            BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `user_id`       BIGINT      NOT NULL COMMENT '用户ID',
    `template_id`   VARCHAR(64) NOT NULL COMMENT '微信订阅消息模板ID',
    `scene`         VARCHAR(32) NOT NULL COMMENT '场景：REVIEW_OPEN-评价开放 GRADE_PUBLISH-成绩发布',
    `remain_count`  INT         NOT NULL DEFAULT 0 COMMENT '剩余可发送次数',
    `expire_time`   DATETIME    NOT NULL COMMENT '订阅关系过期时间（微信默认7天）',
    `create_time`   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '订阅时间',
    `update_time`   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`       TINYINT     NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_user_scene` (`user_id`, `scene`),
    KEY `idx_expire_time` (`expire_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='消息订阅关系表';

-- ---------------------------------------------------------------------
-- 站内信表
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `message_notice`;
CREATE TABLE `message_notice`
(
    `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `receiver_id`  BIGINT       NOT NULL COMMENT '接收人用户ID',
    `msg_type`     VARCHAR(30)  NOT NULL DEFAULT 'SYSTEM' COMMENT '消息类型：SYSTEM-系统 SELECTION-选课 GRADE-成绩 REVIEW-评价',
    `title`        VARCHAR(150) NOT NULL COMMENT '标题',
    `content`      VARCHAR(1000) NOT NULL COMMENT '内容',
    `biz_id`       BIGINT                DEFAULT NULL COMMENT '关联业务ID（如课程ID、学期ID），便于前端跳转',
    `biz_type`     VARCHAR(30)           DEFAULT NULL COMMENT '业务类型：COURSE/SEMESTER/GRADE',
    `read_flag`    TINYINT      NOT NULL DEFAULT 0 COMMENT '是否已读：0-未读 1-已读',
    `read_time`    DATETIME              DEFAULT NULL COMMENT '阅读时间',
    `create_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `deleted`      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    PRIMARY KEY (`id`),
    KEY `idx_receiver_read` (`receiver_id`, `read_flag`),
    KEY `idx_receiver_create` (`receiver_id`, `create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='站内信表';

-- ---------------------------------------------------------------------
-- 志愿填报表（抽签模式的「意愿快照」，中签结果只写 course_selection）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `course_wish`;
CREATE TABLE `course_wish`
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

-- ---------------------------------------------------------------------
-- 抽签批次表（审计与可复现：同 seed 同输入必得同结果）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `lottery_batch`;
CREATE TABLE `lottery_batch`
(
    `id`                BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `semester_id`       BIGINT       NOT NULL COMMENT '学期ID',
    `round_no`          INT          NOT NULL COMMENT '轮次：1-R1 2-R2',
    `attempt_no`        INT          NOT NULL DEFAULT 1 COMMENT '同一轮的第几次抽签，从 1 开始',
    `status`            VARCHAR(20)  NOT NULL DEFAULT 'EFFECTIVE' COMMENT 'EFFECTIVE-本次有效 SUPERSEDED-被重跑覆盖 REVERTED-已回滚',
    `void_time`         DATETIME              DEFAULT NULL COMMENT '失效/回滚时间（有效批次为空）',
    `void_by`           VARCHAR(50)           DEFAULT NULL COMMENT '失效/回滚操作人',
    `void_reason`       VARCHAR(200)          DEFAULT NULL COMMENT '作废原因（重跑/回滚/重开一轮）',
    `publish_time`      DATETIME              DEFAULT NULL COMMENT '结果公布时刻（未公布为空）',
    `publish_by`        VARCHAR(50)           DEFAULT NULL COMMENT '结果公布操作人',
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
    -- 同一轮允许多次抽签：每跑一次 attempt_no + 1，旧批次保留为历史
    UNIQUE KEY `uk_sem_round_attempt` (`semester_id`, `round_no`, `attempt_no`),
    KEY `idx_sem_time` (`semester_id`, `create_time`),
    -- 明细保留期清理按批次结束时间扫描
    KEY `idx_end_time` (`end_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='抽签批次表';

-- ---------------------------------------------------------------------
-- 抽签结果明细表（每个志愿一行，用于结果页解释与申诉）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `lottery_result`;
CREATE TABLE `lottery_result`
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
    -- 同一批次内「学生 × 课程」只能有一条结论：
    -- 抽签重跑若未清理旧明细，唯一键会让重复写入直接失败，而不是静默产生两套结果
    UNIQUE KEY `uk_batch_student_course` (`batch_id`, `student_id`, `course_id`),
    KEY `idx_batch_student` (`batch_id`, `student_id`),
    KEY `idx_batch_course` (`batch_id`, `course_id`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='抽签结果明细表';

-- ---------------------------------------------------------------------
-- 抽签输入快照表（审计复算：冻结本次抽签使用的课程、学生与志愿）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS `lottery_batch_snapshot`;
CREATE TABLE `lottery_batch_snapshot`
(
    `id`            BIGINT      NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `batch_id`      BIGINT      NOT NULL COMMENT '批次ID',
    `semester_id`   BIGINT      NOT NULL COMMENT '学期ID',
    `round_no`      INT         NOT NULL COMMENT '轮次：1-R1 2-R2',
    `attempt_no`    INT         NOT NULL DEFAULT 1 COMMENT '同一轮的第几次抽签',
    `content`       LONGBLOB    NOT NULL COMMENT 'gzip 压缩的抽签输入快照（JSON）',
    `content_hash`  CHAR(64)    NOT NULL COMMENT '快照原文 SHA-256，用于完整性校验',
    `content_size`  INT         NOT NULL DEFAULT 0 COMMENT '快照原文字节数',
    `create_time`   DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_batch` (`batch_id`),
    KEY `idx_sem_time` (`semester_id`, `create_time`)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4 COMMENT ='抽签输入快照表';

SET FOREIGN_KEY_CHECKS = 1;
