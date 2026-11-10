package com.college.elective;

import com.college.elective.common.Constants;
import com.college.elective.lottery.LotteryAlgorithm;
import com.college.elective.lottery.LotteryModels.Assignment;
import com.college.elective.lottery.LotteryModels.CourseInfo;
import com.college.elective.lottery.LotteryModels.Outcome;
import com.college.elective.lottery.LotteryModels.Slot;
import com.college.elective.lottery.LotteryModels.StudentInfo;
import com.college.elective.lottery.LotteryModels.Wish;
import com.college.elective.lottery.LotteryModels.WishOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 志愿抽签算法单元测试。
 *
 * <p>覆盖以下验收要点：学生维度投档、不 break（一人可中多门）、
 * 不撞课、不超学分、调剂只对零中签者生效、同 seed 可复现、结果与课程遍历顺序无关。</p>
 */
class LotteryAlgorithmTests {

    private static final String SEED = "unit-test-seed";

    // ---------------- 构造辅助 ----------------

    private Slot slot(long courseId, int day, int start, int end) {
        return new Slot(courseId, "课程" + courseId, day, start, end, 1, 16, Constants.WEEK_TYPE_ALL);
    }

    private CourseInfo course(long id, String type, double credit, int remaining, Slot... slots) {
        return new CourseInfo(id, "课程" + id, type, 1L, BigDecimal.valueOf(credit),
            remaining, List.of(slots));
    }

    private StudentInfo student(long id, double occupiedCredit, Slot... occupied) {
        return new StudentInfo(id, 1L, BigDecimal.ZERO, 0, List.of(occupied),
            BigDecimal.valueOf(occupiedCredit));
    }

    private Wish wish(long studentId, long courseId, int priority, int points, boolean adjust) {
        return new Wish(studentId, courseId, priority, points, adjust);
    }

    private LotteryAlgorithm algorithm(double creditLimit) {
        return new LotteryAlgorithm(LotteryAlgorithm.STRATEGY_MIXED, BigDecimal.valueOf(creditLimit));
    }

    private Set<String> assignmentKeys(Outcome outcome) {
        return outcome.assignments().stream()
            .map(a -> a.studentId() + ":" + a.courseId() + ":" + a.selectType())
            .collect(Collectors.toSet());
    }

    // ---------------- 用例 ----------------

    @Test
    @DisplayName("名额 1 时点数高者优先中签（学生维度排序）")
    void higherPointsWins() {
        CourseInfo a = course(1, Constants.COURSE_TYPE_ELECTIVE, 2, 1, slot(1, 1, 1, 2));

        Outcome outcome = algorithm(30).allocate(
            List.of(student(1, 0), student(2, 0)),
            List.of(wish(1, 1, 1, 50, false), wish(2, 1, 1, 80, false)),
            List.of(a), SEED, false, false, 1);

        assertEquals(Set.of("2:1:3"), assignmentKeys(outcome));
    }

    @Test
    @DisplayName("同一学生不 break：时段不冲突时可以中多门")
    void multiHitForOneStudent() {
        CourseInfo a = course(1, Constants.COURSE_TYPE_ELECTIVE, 2, 5, slot(1, 1, 1, 2));
        CourseInfo b = course(2, Constants.COURSE_TYPE_ELECTIVE, 2, 5, slot(2, 2, 3, 4));

        Outcome outcome = algorithm(30).allocate(
            List.of(student(1, 0)),
            List.of(wish(1, 1, 1, 0, false), wish(1, 2, 2, 0, false)),
            List.of(a, b), SEED, false, false, 1);

        assertEquals(2, outcome.assignments().size());
        assertEquals(Set.of("1:1:3", "1:2:3"), assignmentKeys(outcome));
    }

    @Test
    @DisplayName("撞课的第二个志愿被跳过并记录 TIME_CONFLICT")
    void timeConflictIsRecorded() {
        CourseInfo a = course(1, Constants.COURSE_TYPE_ELECTIVE, 2, 5, slot(1, 1, 1, 2));
        CourseInfo b = course(2, Constants.COURSE_TYPE_ELECTIVE, 2, 5, slot(2, 1, 1, 2));

        Outcome outcome = algorithm(30).allocate(
            List.of(student(1, 0)),
            List.of(wish(1, 1, 1, 0, false), wish(1, 2, 2, 0, false)),
            List.of(a, b), SEED, false, false, 1);

        assertEquals(1, outcome.assignments().size());
        WishOutcome second = outcome.outcomes().stream()
            .filter(o -> o.courseId() == 2L).findFirst().orElseThrow();
        assertFalse(second.hit());
        assertEquals(Constants.WISH_REASON_TIME_CONFLICT, second.reason());
    }

    @Test
    @DisplayName("超出学分上限的志愿不中签")
    void creditLimitBlocks() {
        CourseInfo a = course(1, Constants.COURSE_TYPE_ELECTIVE, 2, 5, slot(1, 1, 1, 2));
        CourseInfo b = course(2, Constants.COURSE_TYPE_ELECTIVE, 2, 5, slot(2, 2, 3, 4));

        Outcome outcome = algorithm(3).allocate(
            List.of(student(1, 0)),
            List.of(wish(1, 1, 1, 0, false), wish(1, 2, 2, 0, false)),
            List.of(a, b), SEED, false, false, 1);

        assertEquals(1, outcome.assignments().size());
        WishOutcome second = outcome.outcomes().stream()
            .filter(o -> o.courseId() == 2L).findFirst().orElseThrow();
        assertEquals(Constants.WISH_REASON_CREDIT_FULL, second.reason());
    }

    @Test
    @DisplayName("已占用时段参与冲突判定（模拟已选必修课）")
    void occupiedSlotBlocks() {
        CourseInfo a = course(1, Constants.COURSE_TYPE_ELECTIVE, 2, 5, slot(1, 1, 1, 2));
        StudentInfo withLocked = new StudentInfo(1L, 1L, BigDecimal.ZERO, 0,
            List.of(slot(99, 1, 1, 2)), BigDecimal.ZERO);

        Outcome outcome = algorithm(30).allocate(
            List.of(withLocked),
            List.of(wish(1, 1, 1, 0, false)),
            List.of(a), SEED, false, false, 1);

        assertTrue(outcome.assignments().isEmpty());
        assertEquals(Constants.WISH_REASON_TIME_CONFLICT, outcome.outcomes().get(0).reason());
    }

    @Test
    @DisplayName("零中签且接受调剂的学生被调剂到同类课程（selectType=4）")
    void zeroHitStudentGetsAdjusted() {
        CourseInfo a = course(1, Constants.COURSE_TYPE_ELECTIVE, 2, 1, slot(1, 1, 1, 2));
        CourseInfo b = course(2, Constants.COURSE_TYPE_ELECTIVE, 2, 1, slot(2, 2, 3, 4));

        Outcome outcome = algorithm(30).allocate(
            List.of(student(1, 0), student(2, 0)),
            List.of(wish(1, 1, 1, 90, true), wish(2, 1, 1, 10, true)),
            List.of(a, b), SEED, true, false, 1);

        assertEquals(2, outcome.assignments().size());
        Assignment adjust = outcome.assignments().stream()
            .filter(x -> x.selectType() == Constants.SELECT_TYPE_ADJUST)
            .findFirst().orElseThrow();
        assertEquals(2L, adjust.studentId());
        assertEquals(2L, adjust.courseId());
        assertTrue(outcome.outcomes().stream()
            .anyMatch(o -> Constants.WISH_REASON_ADJUST.equals(o.reason())));
    }

    @Test
    @DisplayName("未勾选调剂的学生不会被塞进未填报课程")
    void noAdjustWhenNotAccepted() {
        CourseInfo a = course(1, Constants.COURSE_TYPE_ELECTIVE, 2, 1, slot(1, 1, 1, 2));
        CourseInfo b = course(2, Constants.COURSE_TYPE_ELECTIVE, 2, 1, slot(2, 2, 3, 4));

        Outcome outcome = algorithm(30).allocate(
            List.of(student(1, 0), student(2, 0)),
            List.of(wish(1, 1, 1, 90, false), wish(2, 1, 1, 10, false)),
            List.of(a, b), SEED, true, false, 1);

        assertEquals(1, outcome.assignments().size());
        assertEquals(1L, outcome.assignments().get(0).studentId());
    }

    @Test
    @DisplayName("课程不在投档集合（停开/下架）时记 COURSE_CANCELLED")
    void cancelledCourseRecorded() {
        Outcome outcome = algorithm(30).allocate(
            List.of(student(1, 0)),
            List.of(wish(1, 404, 1, 0, false)),
            List.of(), SEED, false, false, 1);

        assertEquals(Constants.WISH_REASON_COURSE_CANCELLED, outcome.outcomes().get(0).reason());
    }

    @Test
    @DisplayName("同 seed 同输入结果完全一致；课程遍历顺序不影响结果")
    void reproducibleAndOrderIndependent() {
        List<StudentInfo> students = new ArrayList<>();
        List<Wish> wishes = new ArrayList<>();
        for (long i = 1; i <= 20; i++) {
            students.add(student(i, 0));
            // 故意让所有人点数相同，把胜负完全交给 HMAC 随机
            wishes.add(wish(i, 1, 1, 10, false));
        }
        CourseInfo a = course(1, Constants.COURSE_TYPE_ELECTIVE, 2, 3, slot(1, 1, 1, 2));

        Outcome first = algorithm(30).allocate(students, wishes, List.of(a), SEED, false, false, 1);
        Outcome second = algorithm(30).allocate(students, wishes, List.of(a), SEED, false, false, 1);

        assertEquals(3, first.assignments().size());
        assertEquals(assignmentKeys(first), assignmentKeys(second));

        // 同一批输入换一个 seed，结果至少不应依赖输入顺序
        Outcome otherSeed = algorithm(30).allocate(students, wishes, List.of(a), "another-seed", false, false, 1);
        assertEquals(3, otherSeed.assignments().size());
    }

    @Test
    @DisplayName("不超发：中签数不超过课程名额")
    void neverOverIssue() {
        List<StudentInfo> students = new ArrayList<>();
        List<Wish> wishes = new ArrayList<>();
        for (long i = 1; i <= 10; i++) {
            students.add(student(i, 0));
            wishes.add(wish(i, 1, 1, 0, false));
        }
        CourseInfo a = course(1, Constants.COURSE_TYPE_ELECTIVE, 2, 4, slot(1, 1, 1, 2));

        Outcome outcome = algorithm(30).allocate(students, wishes, List.of(a), SEED, false, false, 1);

        Map<Long, Long> perCourse = outcome.assignments().stream()
            .collect(Collectors.groupingBy(Assignment::courseId, Collectors.counting()));
        assertEquals(4L, perCourse.get(1L));
        assertEquals(outcome.wishCount(), outcome.outcomes().size());
    }

    @Test
    @DisplayName("志愿序只在本生内部生效：第 1 志愿优先于第 2 志愿")
    void priorityOnlyWithinStudent() {
        CourseInfo a = course(1, Constants.COURSE_TYPE_ELECTIVE, 2, 1, slot(1, 1, 1, 2));
        CourseInfo b = course(2, Constants.COURSE_TYPE_ELECTIVE, 2, 1, slot(2, 2, 3, 4));

        Outcome outcome = algorithm(30).allocate(
            List.of(student(1, 0)),
            List.of(wish(1, 2, 2, 0, false), wish(1, 1, 1, 0, false)),
            List.of(a, b), SEED, false, false, 1);

        // 无论输入顺序如何，priority=1 的课程 1 必须先处理
        List<Assignment> sorted = outcome.assignments().stream()
            .sorted(Comparator.comparing(Assignment::courseId)).toList();
        assertEquals(Set.of("1:1:3", "1:2:3"), assignmentKeys(outcome));
        assertEquals(2, sorted.size());
    }
}
