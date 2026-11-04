package com.college.elective.common;

/**
 * 抽签阶段。
 *
 * <p>流转（两轮闭环）：</p>
 * <pre>
 * IDLE → R1_COLLECTING → R1_LOCKED → R1_DRAWING → R1_PUBLISHED
 *      → R2_COLLECTING → R2_LOCKED → R2_DRAWING → R2_PUBLISHED → CLOSED
 * </pre>
 *
 * <p>之所以不复用 {@code semester.status}：后者的语义是「教学进程」
 * （未开始/选课中/进行中/已结束），被作业、评价等多个模块共同依赖；
 * 抽签阶段是选课模块内部的状态机，单独成列才能互不干扰。</p>
 */
public enum LotteryPhase {

    /** 未进入抽签流程（学期创建时的默认值） */
    IDLE,

    /** 第一轮志愿填报中 */
    R1_COLLECTING,
    /** 第一轮已截止，等待抽签 */
    R1_LOCKED,
    /** 第一轮抽签执行中 */
    R1_DRAWING,
    /** 第一轮结果已公布（开放退选窗口） */
    R1_PUBLISHED,

    /** 第二轮志愿填报中（仅剩余名额课程） */
    R2_COLLECTING,
    /** 第二轮已截止，等待抽签 */
    R2_LOCKED,
    /** 第二轮抽签执行中 */
    R2_DRAWING,
    /** 第二轮结果已公布（结果禁退） */
    R2_PUBLISHED,

    /** 本轮选课全部结束 */
    CLOSED;

    /**
     * 解析数据库值；非法值回落为 {@link #IDLE}，避免脏数据把状态机打乱。
     */
    public static LotteryPhase of(String value) {
        if (value == null || value.isBlank()) {
            return IDLE;
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException ex) {
            return IDLE;
        }
    }

    /** 是否处于「可填报/修改志愿」阶段 */
    public boolean isCollecting() {
        return this == R1_COLLECTING || this == R2_COLLECTING;
    }

    /** 是否处于「结果已公布」阶段 */
    public boolean isPublished() {
        return this == R1_PUBLISHED || this == R2_PUBLISHED;
    }

    /** 当前阶段对应的轮次：第二轮阶段返回 2，其余返回 1 */
    public int roundNo() {
        return name().startsWith("R2_") ? 2 : 1;
    }

    /** 是否属于第二轮阶段 */
    public boolean isRound2() {
        return roundNo() == 2;
    }
}
