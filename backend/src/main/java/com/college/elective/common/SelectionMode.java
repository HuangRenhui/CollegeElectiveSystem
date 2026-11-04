package com.college.elective.common;

/**
 * 选课机制。
 *
 * <p>系统通过「志愿填报 + 统一抽签」产生名额：学生在填报期内提交志愿，
 * 截止后由后台批算分配，结果一次性写入 {@code course_selection}。</p>
 *
 * <p>枚举保留为单值，用于 {@code semester.selection_mode} 列的写入与展示；
 * 历史库中该列的其他取值只作为数据存在，不参与任何分支判断。</p>
 */
public enum SelectionMode {

    /** 志愿填报 + 抽签 */
    LOTTERY;

    /**
     * 解析数据库中的字符串值。
     *
     * <p>恒返回 {@link #LOTTERY}：无论传入 {@code null} 还是历史脏值，
     * 都按抽签处理，避免存量库升级后学期意外「没有选课入口」。</p>
     */
    public static SelectionMode of(String value) {
        return LOTTERY;
    }
}
