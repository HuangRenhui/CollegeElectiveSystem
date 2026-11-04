package com.college.elective.lottery;

import java.math.BigDecimal;
import java.util.List;

/**
 * 抽签算法的输入 / 输出载体。
 *
 * <p>这里的类型全部是「纯数据」的记录（{@code record}），不带任何行为，
 * 目的是让算法本身可以脱离 Spring / 数据库 / Redis 独立单测。</p>
 */
public final class LotteryModels {

    private LotteryModels() {
    }

    /**
     * 一个上课时段。
     *
     * <p>字段与 {@code course_schedule} 对齐，空周次/空周类型在构造时即填默认值，
     * 算法内部不再做空判断——默认值只允许在「数据装载」这一处产生。</p>
     */
    public record Slot(Long courseId,
                       String courseName,
                       Integer dayOfWeek,
                       Integer startSection,
                       Integer endSection,
                       int startWeek,
                       int endWeek,
                       String weekType) {
    }

    /**
     * 参与投档的课程。
     *
     * @param remaining 本轮可用名额（{@code maxCapacity - 已选人数}），运行时会被扣减
     */
    public record CourseInfo(Long courseId,
                             String courseName,
                             String courseType,
                             Long deptId,
                             BigDecimal credit,
                             int remaining,
                             List<Slot> slots) {
    }

    /**
     * 参与投档的学生。
     *
     * @param earnedCredit 已获总学分（作为同点数时的学业权重，替代性能开销过大的实时 GPA）
     * @param points       本轮投入的最高点数（表达意愿强度）
     * @param occupiedSlots 已确定占用时段（已选 / 已中签 / 教务预置）
     * @param occupiedCredit 已确定占用学分
     */
    public record StudentInfo(Long studentId,
                              Long deptId,
                              BigDecimal earnedCredit,
                              int points,
                              List<Slot> occupiedSlots,
                              BigDecimal occupiedCredit) {
    }

    /** 一条志愿 */
    public record Wish(Long studentId,
                       Long courseId,
                       int priority,
                       int points,
                       boolean acceptAdjust) {
    }

    /**
     * 一条分配结果（要落库的「结果」，不是「志愿」）。
     *
     * @param selectType 3-抽签中签 4-调剂中签
     */
    public record Assignment(Long studentId,
                             Long courseId,
                             int selectType,
                             int roundNo,
                             Integer wishPriority,
                             Integer rankInCourse,
                             String reason) {
    }

    /**
     * 一条志愿的处理结论（用于结果页解释「为什么没中」）。
     *
     * <p>调剂产生的结论 {@code priority} 为空且 {@code courseId} 不在原志愿里，
     * 前端必须显式标注「调剂中签（未填报）」。</p>
     */
    public record WishOutcome(Long studentId,
                              Long courseId,
                              Integer priority,
                              Integer points,
                              boolean hit,
                              String reason,
                              Integer rankInCourse) {
    }

    /** 一轮批算的完整产出 */
    public record Outcome(List<Assignment> assignments,
                          List<WishOutcome> outcomes,
                          int participantCount,
                          int wishCount,
                          int hitCount,
                          int hitStudents) {
    }
}
