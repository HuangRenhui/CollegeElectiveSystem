package com.college.elective.controller;

import com.college.elective.aspect.OperationLog;
import com.college.elective.common.PageResult;
import com.college.elective.common.Result;
import com.college.elective.dto.CourseQueryDTO;
import com.college.elective.entity.Course;
import com.college.elective.entity.CourseSelection;
import com.college.elective.security.SecurityUtils;
import com.college.elective.service.CourseSelectionService;
import com.college.elective.service.CourseService;
import com.college.elective.vo.SelectionResultVO;
import com.college.elective.vo.TimetableVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 学生选课结果接口。
 *
 * <p>名额由抽签写入 {@code course_selection}，本控制器负责课程浏览、我的选课
 * 与窗口内退选。</p>
 *
 * <p>志愿填报与抽签结果见 {@link StudentLotteryController}。</p>
 */
@Tag(name = "02-学生选课结果", description = "浏览课程、查看选课结果与退选")
@RestController
@RequestMapping("/student")
@RequiredArgsConstructor
public class StudentCourseController {

    private final CourseSelectionService selectionService;
    private final CourseService courseService;

    @Operation(summary = "分页查询课程", description = "余量按数据库口径计算，仅用于浏览，不提供直接选课")
    @GetMapping("/courses")
    public Result<PageResult<Course>> listCourses(CourseQueryDTO query) {
        Long studentId = SecurityUtils.requireStudentId();
        return Result.success(selectionService.pageAvailableCourses(query, studentId));
    }

    @Operation(summary = "查询课程详情")
    @GetMapping("/courses/{id}")
    public Result<Course> courseDetail(@PathVariable Long id) {
        return Result.success(courseService.getCourseDetail(id));
    }

    @Operation(summary = "退选", description = "抽签结果退选：R1 公布后开放退选，R2 结果禁退")
    @OperationLog(module = "选课", operation = "学生退选")
    @PostMapping("/courses/{courseId}/drop")
    public Result<SelectionResultVO> dropCourse(@PathVariable Long courseId) {
        return Result.success("退选成功", selectionService.dropCourse(courseId));
    }

    @Operation(summary = "我的选课记录", description = "action 可选：DROP-可退课 PENDING_REVIEW-待评价 REVIEWED-已评价")
    @GetMapping("/selections")
    public Result<PageResult<CourseSelection>> mySelections(
            @RequestParam(defaultValue = "1") Long pageNum,
            @RequestParam(defaultValue = "10") Long pageSize,
            @RequestParam(required = false) Long semesterId,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) String courseType,
            @RequestParam(required = false) String teacherName,
            @RequestParam(required = false) String action) {
        return Result.success(selectionService.pageMySelections(
            pageNum, pageSize, semesterId, status, courseType, teacherName, action));
    }

    @Operation(summary = "我的课表")
    @GetMapping("/timetable")
    public Result<List<TimetableVO>> myTimetable(@RequestParam(required = false) Long semesterId) {
        Long studentId = SecurityUtils.requireStudentId();
        return Result.success(courseService.getStudentTimetable(studentId, semesterId));
    }
}
