package com.college.elective.common;

import lombok.Getter;

/**
 * 统一响应状态码。
 *
 * <p>约定：1xx 通用状态；2xxx 用户与权限；3xxx 课程与选课；4xxx 成绩；5xxx 系统。</p>
 */
@Getter
public enum ResultCode {

    SUCCESS(200, "操作成功"),
    FAIL(500, "操作失败"),
    PARAM_ERROR(400, "参数校验失败"),
    UNAUTHORIZED(401, "未登录或登录已过期"),
    FORBIDDEN(403, "没有操作权限"),
    NOT_FOUND(404, "请求资源不存在"),
    METHOD_NOT_ALLOWED(405, "请求方法不支持"),

    // ---------------- 用户与权限 ----------------
    LOGIN_FAILED(2001, "账号或密码错误"),
    ACCOUNT_DISABLED(2002, "账号已被禁用，请联系管理员"),
    TOKEN_INVALID(2003, "无效的身份凭证"),
    OLD_PASSWORD_ERROR(2004, "原密码不正确"),
    USERNAME_EXISTS(2005, "登录账号已存在"),
    USER_NOT_FOUND(2006, "用户不存在"),
    ROLE_NOT_ALLOWED(2007, "当前身份无法执行该操作"),
    STUDENT_NOT_FOUND(2008, "学生信息不存在"),
    TEACHER_NOT_FOUND(2009, "教师信息不存在"),
    /**
     * 同一来源 IP 登录尝试过多（跨账号累计）。
     *
     * <p>与 {@link #ACCOUNT_DISABLED}(2002) 区分：2002 是「某个账号被锁」，
     * 本码是「某个来源可疑」，两者处置建议不同（前者换个时间，后者换网络/联系管理员）。
     * 不复用 3011（系统繁忙），因为 3011 属于选课域，混用会让前端提示与排查方向都跑偏。</p>
     */
    LOGIN_ATTEMPT_LIMITED(2010, "登录尝试过于频繁，请稍后再试"),

    // ---------------- 课程与选课 ----------------
    COURSE_NOT_FOUND(3001, "课程不存在或已下架"),
    COURSE_FULL(3002, "课程余量不足，选课失败"),
    COURSE_ALREADY_SELECTED(3003, "您已选择该课程，请勿重复选课"),
    COURSE_NOT_SELECTED(3004, "您尚未选择该课程"),
    COURSE_TIME_CONFLICT(3005, "上课时间与已选课程冲突"),
    SELECTION_NOT_OPEN(3006, "当前不在选课开放时间内"),
    SELECTION_CLOSED(3007, "选课通道已关闭"),
    CREDIT_LIMIT_EXCEEDED(3008, "选课学分已超出上限"),
    DROP_NOT_ALLOWED(3009, "该课程不允许退选"),
    COURSE_CACHE_NOT_READY(3010, "课程缓存尚未就绪，请稍后重试"),
    SYSTEM_BUSY(3011, "系统繁忙，请稍后重试"),
    SELECTION_CONFLICT(3012, "选课冲突：%s"),
    /**
     * 抽签第二轮结果为最终结果，不允许退选。
     *
     * <p>不复用 {@link #DROP_NOT_ALLOWED}(3009)：3009 面向「课程本身不可退」，
     * 前端应给出不同文案与不同引导（3013 提示「联系教务处理」）。</p>
     */
    SELECTION_DROP_LOCKED(3013, "本轮分配结果为最终结果，不可退选"),
    LOTTERY_PHASE_INVALID(3014, "当前抽签阶段不允许该操作"),
    WISH_NOT_FOUND(3015, "志愿不存在"),
    WISH_LIMIT_EXCEEDED(3016, "志愿数量或点数超出上限"),
    LOTTERY_BATCH_NOT_FOUND(3017, "抽签批次不存在"),
    /**
     * 历史学期只读。
     *
     * <p>非当前学期或已过结束日期的学期只允许查看抽签记录，
     * 不能再开启填报、执行抽签、回滚或恢复流程。</p>
     */
    SEMESTER_ARCHIVED(3018, "该学期已结束，仅可查看历史记录"),
    COURSE_FINISHED_CANNOT_SELECT(3019, "该课程已修完，不可重复代选"),


    // ---------------- 成绩 ----------------
    GRADE_NOT_FOUND(4001, "成绩记录不存在"),
    GRADE_ALREADY_PUBLISHED(4002, "成绩已发布，无法修改"),
    GRADE_SCORE_ILLEGAL(4003, "成绩取值必须在 0-100 之间"),
    NOT_COURSE_TEACHER(4004, "您不是该课程的授课教师"),
    /**
     * 单生成绩更正未填写原因。
     *
     * <p>不复用 {@link #PARAM_ERROR}(400)：成绩更正的原因会写进
     * {@code grade_change_log} 供复核，属于业务强制项，前端需要单独提示。</p>
     */
    GRADE_CHANGE_REASON_REQUIRED(4005, "成绩更正必须填写原因"),
    /**
     * 只有已发布的成绩才需要更正。
     *
     * <p>与 {@link #GRADE_ALREADY_PUBLISHED}(4002) 恰好相反：4002 用于
     * 「已发布不能直接改」，本码用于「草稿不需要撤回」，两者不可混用。</p>
     */
    GRADE_NOT_PUBLISHED(4006, "该成绩尚未发布，无需撤回"),

    // ---------------- 系统 ----------------
    DATA_NOT_FOUND(5001, "数据不存在"),
    DATA_ALREADY_EXISTS(5002, "数据已存在"),
    OPERATION_FORBIDDEN(5003, "该数据禁止被删除或修改"),
    SEMESTER_NOT_FOUND(5004, "学期不存在"),
    CURRENT_SEMESTER_NOT_SET(5005, "尚未设置当前学期"),
    DATA_CONFLICT(5006, "数据已被其他操作修改，请刷新后重试"),

    // ---------------- 教学评价 ----------------
    REVIEW_NOT_FOUND(6001, "评价记录不存在"),
    REVIEW_ALREADY_EXISTS(6002, "该课程已提交过评价"),
    REVIEW_NOT_ALLOWED(6003, "该课程尚未修完，暂无评价资格"),
    REVIEW_CONTENT_ILLEGAL(6004, "评价评分需为 1-5 分；文字评价可留空，填写时需 5-500 字"),
    REVIEW_HIDDEN(6005, "该评价已被管理员隐藏，无法修改"),
    REVIEW_WINDOW_CLOSED(6006, "当前不在评价开放时间内"),

    // ---------------- 微信 / 订阅消息 ----------------
    WX_LOGIN_FAILED(7001, "微信登录失败，请重试"),
    WX_NOT_BOUND(7002, "首次使用请先绑定学号与密码"),
    WX_BIND_EXPIRED(7003, "绑定已过期，请重新发起微信登录"),
    WX_ALREADY_BOUND(7004, "该微信已绑定其他账号"),
    WX_SERVICE_UNAVAILABLE(7005, "微信服务暂不可用，请稍后再试"),
    SUBSCRIBE_FAILED(7006, "订阅失败，请稍后重试");

    private final Integer code;
    private final String message;

    ResultCode(Integer code, String message) {
        this.code = code;
        this.message = message;
    }
}
