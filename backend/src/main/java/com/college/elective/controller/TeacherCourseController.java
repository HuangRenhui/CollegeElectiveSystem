package com.college.elective.controller;

import com.college.elective.aspect.OperationLog;
import com.college.elective.common.BusinessException;
import com.college.elective.common.PageResult;
import com.college.elective.common.Result;
import com.college.elective.common.ResultCode;
import com.college.elective.dto.CourseQueryDTO;
import com.college.elective.dto.GradeInputDTO;
import com.college.elective.dto.GradeRevokeDTO;
import com.college.elective.entity.Course;
import com.college.elective.entity.CourseGrade;
import com.college.elective.entity.CourseSelection;
import com.college.elective.security.LoginUser;
import com.college.elective.security.SecurityUtils;
import com.college.elective.service.CourseGradeImportService;
import com.college.elective.service.CourseGradeService;
import com.college.elective.service.CourseSelectionService;
import com.college.elective.service.CourseService;
import com.college.elective.vo.GradeChangeLogVO;
import com.college.elective.vo.GradeImportPreviewVO;
import com.college.elective.vo.TimetableVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Objects;

/**
 * 教师课程与成绩管理接口。
 *
 * <p>覆盖教师侧的全部课程与成绩操作：我的授课课程、教学课表、学生名单，
 * 以及成绩录入单的查询、成绩录入、发布与撤回。</p>
 */
@Tag(name = "04-教师工作台", description = "我的授课、学生名单、成绩录入与发布、教师课表")
@RestController
@RequestMapping("/teacher")
@RequiredArgsConstructor
public class TeacherCourseController {

    private final CourseService courseService;
    private final CourseGradeService gradeService;
    private final CourseSelectionService selectionService;
    private final CourseGradeImportService gradeImportService;

    @Operation(summary = "我的授课课程")
    @GetMapping("/courses")
    public Result<PageResult<Course>> myCourses(
            @RequestParam(defaultValue = "1") Long pageNum,
            @RequestParam(defaultValue = "20") Long pageSize,
            @RequestParam(required = false) Long semesterId,
            @RequestParam(required = false) String courseType) {
        Long teacherId = SecurityUtils.requireTeacherId();
        CourseQueryDTO query = new CourseQueryDTO();
        query.setPageNum(pageNum);
        query.setPageSize(pageSize);
        query.setTeacherId(teacherId);
        query.setSemesterId(semesterId);
        query.setCourseType(courseType);
        return Result.success(courseService.pageCourses(query));
    }

    /**
     * 教师端课程详情。
     *
     * <p>成绩录入页的标题、课程编号与学分都来自这里。此前页面误用了学生端
     * {@code GET /student/courses/{id}}，教师角色会被 Spring Security 拦成 403
     * （{@code /student/**} 只允许 STUDENT/ADMIN），表现为进页面就弹「没有操作权限」。</p>
     *
     * <p>归属校验与成绩录入保持一致：管理员不受限，教师只能看自己的课。</p>
     */
    @Operation(summary = "课程详情（教师端）", description = "仅限本人授课课程；管理员不受限")
    @GetMapping("/courses/{courseId}")
    public Result<Course> courseDetail(@PathVariable Long courseId) {
        Course course = courseService.getCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);

        LoginUser loginUser = SecurityUtils.getLoginUser();
        if (!loginUser.isAdmin()) {
            BusinessException.throwIf(!loginUser.isTeacher()
                    || loginUser.getTeacherId() == null
                    || !Objects.equals(course.getTeacherId(), loginUser.getTeacherId()),
                ResultCode.NOT_COURSE_TEACHER);
        }
        return Result.success(course);
    }

    @Operation(summary = "导入成绩（Excel 预览）",
        description = "解析导出的成绩单，返回可写回页面的行；不落库，保存仍走 /grades/input")
    @OperationLog(module = "成绩管理", operation = "导入成绩")
    @PostMapping("/courses/{courseId}/grades/import")
    public Result<GradeImportPreviewVO> importGrades(@PathVariable Long courseId,
                                                     @RequestPart("file") MultipartFile file) {
        GradeImportPreviewVO preview = gradeImportService.preview(courseId, file);
        String message = preview.getErrors().isEmpty()
            ? String.format("解析成功，匹配 %d 条", preview.getMatched())
            : String.format("解析完成：匹配 %d 条，有问题 %d 行", preview.getMatched(),
                preview.getErrors().size());
        return Result.success(message, preview);
    }

    @Operation(summary = "课程学生名单（分页）")
    @GetMapping("/courses/{courseId}/students")
    public Result<PageResult<CourseSelection>> courseStudents(
            @PathVariable Long courseId,
            @RequestParam(defaultValue = "1") Long pageNum,
            @RequestParam(defaultValue = "50") Long pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) Boolean scoreEntered) {
        return Result.success(selectionService.pageCourseStudents(
            courseId, pageNum, pageSize, keyword, status, scoreEntered));
    }

    @Operation(summary = "查询课程名单（选课记录）")
    @GetMapping("/courses/{courseId}/selections")
    public Result<List<CourseSelection>> listSelections(@PathVariable Long courseId) {
        return Result.success(courseService.listCourseStudents(courseId));
    }

    @Operation(summary = "成绩录入单", description = "返回该课程全部学生的当前成绩状态")
    @GetMapping("/courses/{courseId}/grade-sheet")
    public Result<List<CourseGrade>> gradeSheet(@PathVariable Long courseId) {
        return Result.success(gradeService.listCourseGradeSheet(courseId));
    }

    @Operation(summary = "批量录入/暂存成绩")
    @OperationLog(module = "成绩管理", operation = "录入成绩")
    @PostMapping("/grades/input")
    public Result<Void> inputGrades(@Valid @RequestBody GradeInputDTO dto) {
        gradeService.inputGrades(dto);
        return Result.success("成绩已保存为草稿", null);
    }

    @Operation(summary = "发布课程成绩", description = "支持指定学生：传 studentIds 只发布这些学生，不传则发布整门课的全部草稿")
    @OperationLog(module = "成绩管理", operation = "发布成绩")
    @PostMapping("/courses/{courseId}/grades/publish")
    public Result<Void> publishGrades(@PathVariable Long courseId,
                                      @RequestParam(required = false) List<Long> studentIds) {
        gradeService.publishGrades(courseId, studentIds);
        return Result.success("成绩发布成功", null);
    }

    @Operation(summary = "撤回成绩发布", description = "支持指定学生：传 studentIds 只撤回这些学生，不传则撤回整门课")
    @OperationLog(module = "成绩管理", operation = "撤回成绩")
    @PostMapping("/courses/{courseId}/grades/revoke")
    public Result<Void> revokeGrades(@PathVariable Long courseId,
                                     @RequestParam(required = false) List<Long> studentIds) {
        gradeService.revokeGrades(courseId, studentIds);
        return Result.success("成绩发布已撤回", null);
    }

    @Operation(summary = "单生成绩更正",
        description = "只把指定学生的成绩撤回为草稿，其余学生状态不变；必须填写更正原因")
    @OperationLog(module = "成绩管理", operation = "更正成绩")
    @PostMapping("/courses/{courseId}/grades/{gradeId}/revoke")
    public Result<Void> revokeStudentGrade(@PathVariable Long courseId,
                                           @PathVariable Long gradeId,
                                           @Valid @RequestBody GradeRevokeDTO dto) {
        gradeService.revokeStudentGrade(courseId, gradeId, dto.getReason());
        return Result.success("已撤回该生成绩，更正后请重新发布", null);
    }

    @Operation(summary = "成绩更正记录", description = "按时间倒序分页返回本课程的更正留痕，支持类型与时间范围筛选")
    @GetMapping("/courses/{courseId}/grade-change-logs")
    public Result<PageResult<GradeChangeLogVO>> gradeChangeLogs(
            @PathVariable Long courseId,
            @RequestParam(defaultValue = "1") int pageNum,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) String changeType,
            @RequestParam(required = false) String startTime,
            @RequestParam(required = false) String endTime) {
        return Result.success(gradeService.listGradeChangeLogs(
            courseId, pageNum, pageSize, changeType, startTime, endTime));
    }

    @Operation(summary = "教师课表")
    @GetMapping("/timetable")
    public Result<List<TimetableVO>> myTimetable(@RequestParam(required = false) Long semesterId) {
        Long teacherId = SecurityUtils.requireTeacherId();
        return Result.success(courseService.getTeacherTimetable(teacherId, semesterId));
    }
}