package com.college.elective.common;

/**
 * 全局业务常量。
 */
public final class Constants {

    private Constants() {
    }

    // ------------------------------ 角色 ------------------------------
    public static final String ROLE_STUDENT = "STUDENT";
    public static final String ROLE_TEACHER = "TEACHER";
    public static final String ROLE_ADMIN = "ADMIN";

    /** Spring Security 权限前缀 */
    public static final String ROLE_PREFIX = "ROLE_";

    // ------------------------------ 通用状态 ------------------------------
    public static final Integer STATUS_DISABLED = 0;
    public static final Integer STATUS_ENABLED = 1;

    /** 新建账号 / 批量重置密码使用的默认密码（与新增学生、教师的初始密码保持一致） */
    public static final String DEFAULT_PASSWORD = "123456";

    // ------------------------------ 登录失败锁定 ------------------------------
    /** 同一「账号 + 来源IP」的失败次数上限 */
    public static final int MAX_LOGIN_FAIL = 5;
    /**
     * 同一来源 IP 的失败次数上限（跨账号累计）。
     *
     * <p>单个账号的失败计数带 IP 后，攻击者仍可换个账号继续撞库：
     * 每对「账号+IP」都只有 1 次失败，永远触不到阈值。
     * 因此额外按来源 IP 累计，超过本阈值即整体拒绝。</p>
     */
    public static final int MAX_LOGIN_FAIL_PER_IP = 30;
    /** 登录失败锁定时长（分钟），失败计数 Key 的 TTL 与此一致 */
    public static final long LOGIN_LOCK_MINUTES = 15L;

    // ------------------------------ 课程 ------------------------------
    /** 课程类型：必修 */
    public static final String COURSE_TYPE_REQUIRED = "REQUIRED";
    /** 课程类型：选修 */
    public static final String COURSE_TYPE_ELECTIVE = "ELECTIVE";
    /** 课程类型：公选 */
    public static final String COURSE_TYPE_PUBLIC = "PUBLIC";

    /** 课程状态：下架 */
    public static final Integer COURSE_STATUS_OFF = 0;
    /** 课程状态：正常 */
    public static final Integer COURSE_STATUS_NORMAL = 1;
    /** 课程状态：已结课 */
    public static final Integer COURSE_STATUS_FINISHED = 2;

    // ------------------------------ 选课记录 ------------------------------
    /** 已退选 */
    public static final Integer SELECTION_DROPPED = 0;
    /** 已选课 */
    public static final Integer SELECTION_SELECTED = 1;
    /** 已修完 */
    public static final Integer SELECTION_FINISHED = 2;

    /** 选课方式：学生自主选课 */
    public static final Integer SELECT_TYPE_NORMAL = 1;
    /** 选课方式：管理员代选 */
    public static final Integer SELECT_TYPE_ADMIN = 2;
    /** 选课方式：抽签中签 */
    public static final Integer SELECT_TYPE_LOTTERY = 3;
    /** 选课方式：调剂中签 */
    public static final Integer SELECT_TYPE_ADJUST = 4;
    /** 非抽签记录（或未参与抽签）的轮次值 */
    public static final int LOTTERY_ROUND_NONE = 0;
    /** R1 中签记录：允许退选 */
    public static final int DROP_UNLOCKED = 0;
    /** R2 中签记录：最终结果，禁止退选 */
    public static final int DROP_LOCKED = 1;

    // ------------------------------ 抽签未中原因 ------------------------------
    /** 名额已满 */
    public static final String WISH_REASON_CAPACITY_FULL = "CAPACITY_FULL";
    /** 与已占用时段（已选/已中签）冲突 */
    public static final String WISH_REASON_TIME_CONFLICT = "TIME_CONFLICT";
    /** 超出本学期学分上限 */
    public static final String WISH_REASON_CREDIT_FULL = "CREDIT_FULL";
    /** 不满足选课资格（当前仅校验课程状态与学期归属） */
    public static final String WISH_REASON_NOT_ELIGIBLE = "NOT_ELIGIBLE";
    /** 未达最低开课人数，本轮停开 */
    public static final String WISH_REASON_COURSE_CANCELLED = "COURSE_CANCELLED";
    /** 指定志愿中签 */
    public static final String WISH_REASON_HIT = "HIT";
    /** 调剂中签（未填报的课程） */
    public static final String WISH_REASON_ADJUST = "ADJUST";

    // ------------------------------ 成绩 ------------------------------
    /** 成绩草稿 */
    public static final Integer GRADE_STATUS_DRAFT = 0;
    /** 成绩已发布 */
    public static final Integer GRADE_STATUS_PUBLISHED = 1;
    /** 成绩已归档 */
    public static final Integer GRADE_STATUS_ARCHIVED = 2;

    /** 成绩更正：撤回该生发布（已发布 → 草稿） */
    public static final String GRADE_CHANGE_REVOKE = "REVOKE";
    /** 成绩更正：更正后重新发布（草稿 → 已发布） */
    public static final String GRADE_CHANGE_PUBLISH = "PUBLISH";

    /** 及格线 */
    public static final double PASS_SCORE = 60.0;

    // ------------------------------ 教学评价 ------------------------------
    /** 评价草稿（预留，当前流程不产生） */
    public static final Integer REVIEW_STATUS_DRAFT = 0;
    /** 评价已提交（学生可修改，教师不可见） */
    public static final Integer REVIEW_STATUS_SUBMITTED = 1;
    /** 评价已公开（教师端可见） */
    public static final Integer REVIEW_STATUS_PUBLISHED = 2;
    /** 评价已隐藏（违规下架） */
    public static final Integer REVIEW_STATUS_HIDDEN = 3;

    /** 评价维度数量：教学内容、教学方法、教学态度、学习收获 */
    public static final int REVIEW_DIMENSION_COUNT = 4;
    /** 单个评价维度最低分 */
    public static final int REVIEW_MIN_SCORE = 1;
    /** 单个评价维度最高分 */
    public static final int REVIEW_MAX_SCORE = 5;
    /** 文字评价最短长度 */
    public static final int REVIEW_MIN_CONTENT_LENGTH = 5;
    /** 文字评价最长长度 */
    public static final int REVIEW_MAX_CONTENT_LENGTH = 500;

    /** 匿名评价 */
    public static final Integer REVIEW_ANONYMOUS_YES = 1;
    /** 实名评价 */
    public static final Integer REVIEW_ANONYMOUS_NO = 0;

    /** 管理员变更评价状态时，原因字段的最小长度 */
    public static final int REVIEW_REASON_MIN_LENGTH = 2;

    // ------------------------------ 学期 ------------------------------
    public static final Integer SEMESTER_STATUS_NOT_START = 0;
    public static final Integer SEMESTER_STATUS_SELECTING = 1;
    public static final Integer SEMESTER_STATUS_RUNNING = 2;
    public static final Integer SEMESTER_STATUS_FINISHED = 3;

    // ------------------------------ 周次类型 ------------------------------
    public static final String WEEK_TYPE_ALL = "ALL";
    public static final String WEEK_TYPE_ODD = "ODD";
    public static final String WEEK_TYPE_EVEN = "EVEN";

    // ------------------------------ 时间冲突 ------------------------------
    /** 上午第一节开始节次 */
    public static final int MAX_SECTION = 12;
    public static final int MAX_DAY_OF_WEEK = 7;
}
