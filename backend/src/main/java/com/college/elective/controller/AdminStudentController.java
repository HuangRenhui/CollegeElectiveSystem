package com.college.elective.controller;

import com.college.elective.aspect.OperationLog;
import com.college.elective.common.BatchRunner;
import com.college.elective.config.ElectiveProperties;
import com.college.elective.common.Constants;
import com.college.elective.common.PageResult;
import com.college.elective.common.Result;
import com.college.elective.dto.CourseQueryDTO;
import com.college.elective.dto.StudentDTO;
import com.college.elective.entity.Course;
import com.college.elective.entity.CourseSelection;
import com.college.elective.entity.Student;
import com.college.elective.service.SysUserService;
import com.college.elective.service.CourseSelectionService;
import com.college.elective.service.StudentService;
import com.college.elective.vo.BatchResultVO;
import com.college.elective.vo.SelectionResultVO;
import com.college.elective.vo.StudentPageVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;

/**
 * 管理员学生管理接口。
 */
@Tag(name = "06-学生管理（管理员）", description = "学生信息维护、账号状态管理与教务代选")
@RestController
@RequestMapping("/admin/students")
@RequiredArgsConstructor
public class AdminStudentController {

    private final StudentService studentService;
    private final CourseSelectionService selectionService;
    private final SysUserService userService;
    /** 系统配置：列表需要返回「默认学分上限」的生效值 */
    private final ElectiveProperties properties;

    @Operation(summary = "分页查询学生",
            description = "响应额外带 defaultCreditLimit：学生未单独设置学分上限时实际生效的值")
    @GetMapping
    public Result<StudentPageVO> page(
            @RequestParam(defaultValue = "1") Long pageNum,
            @RequestParam(defaultValue = "10") Long pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long deptId,
            @RequestParam(required = false) Long majorId,
            @RequestParam(required = false) Integer gradeYear) {
        PageResult<Student> page = studentService.pageStudents(
                pageNum, pageSize, keyword, deptId, majorId, gradeYear);
        return Result.success(StudentPageVO.of(page,
                BigDecimal.valueOf(properties.getSelection().getMaxCredit())));
    }

    @Operation(summary = "重算全部学生已修学分",
            description = "先用已发布成绩回填选课总评（仅补空值），再按「已修完且及格」重算 student.total_credit")
    @OperationLog(module = "学生管理", operation = "重算已修学分")
    @PostMapping("/credits/refresh")
    public Result<Integer> refreshCredits() {
        // 顺序不能反：学分以 selection.score 判定，先补分再算分，
        // 否则「成绩已发布但总评为空」的历史记录仍然不计学分
        int scoreRows = selectionService.backfillSelectionScoreFromGrades();
        int rows = studentService.refreshAllTotalCredit();
        return Result.success(
                "已重算 " + rows + " 名学生的已修学分（回填总评 " + scoreRows + " 条）", rows);
    }

    @Operation(summary = "学生详情")
    @GetMapping("/{id}")
    public Result<Student> detail(@PathVariable Long id) {
        return Result.success(studentService.getStudentDetail(id));
    }

    @Operation(summary = "新增学生", description = "自动创建登录账号，初始密码 123456")
    @OperationLog(module = "学生管理", operation = "新增学生")
    @PostMapping
    public Result<Void> create(@Valid @RequestBody StudentDTO dto) {
        studentService.createStudent(dto);
        return Result.success("学生创建成功，初始密码为 123456", null);
    }

    @Operation(summary = "修改学生")
    @OperationLog(module = "学生管理", operation = "修改学生")
    @PutMapping
    public Result<Void> update(@Valid @RequestBody StudentDTO dto) {
        studentService.updateStudent(dto);
        return Result.success("学生信息修改成功", null);
    }

    @Operation(summary = "删除学生")
    @OperationLog(module = "学生管理", operation = "删除学生")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        studentService.deleteStudent(id);
        return Result.success("学生删除成功", null);
    }

    @Operation(summary = "启用/禁用学生账号")
    @OperationLog(module = "学生管理", operation = "变更学生状态")
    @PutMapping("/{id}/status/{status}")
    public Result<Void> updateStatus(@PathVariable Long id, @PathVariable Integer status) {
        studentService.updateStatus(id, status);
        return Result.success("状态更新成功", null);
    }

    // ==================== 批量操作 ====================

    @Operation(summary = "批量启用/禁用学生", description = "0-禁用 1-启用；禁用会同时踢下线")
    @OperationLog(module = "学生管理", operation = "批量变更学生状态")
    @PostMapping("/batch/status")
    public Result<BatchResultVO> batchStatus(@RequestBody List<Long> ids,
                                             @RequestParam Integer status) {
        BatchResultVO result = BatchRunner.run(ids, id -> studentService.updateStatus(id, status),
            id -> studentService.getStudentDetail(id).getStuNo());
        return Result.success(result.summary("批量变更学生状态"), result);
    }

    @Operation(summary = "批量重置密码", description = "统一重置为初始密码 123456")
    @OperationLog(module = "学生管理", operation = "批量重置密码")
    @PostMapping("/batch/reset-password")
    public Result<BatchResultVO> batchResetPassword(@RequestBody List<Long> ids) {
        BatchResultVO result = BatchRunner.run(ids, id -> {
            Student student = studentService.getStudentDetail(id);
            userService.resetPassword(student.getUserId(), Constants.DEFAULT_PASSWORD);
        }, id -> studentService.getStudentDetail(id).getStuNo());
        return Result.success(result.summary("批量重置学生密码"), result);
    }

    @Operation(summary = "批量删除学生", description = "存在有效选课记录的学生会失败，逐条返回原因")
    @OperationLog(module = "学生管理", operation = "批量删除学生")
    @PostMapping("/batch/delete")
    public Result<BatchResultVO> batchDelete(@RequestBody List<Long> ids) {
        BatchResultVO result = BatchRunner.run(ids, studentService::deleteStudent,
            id -> studentService.getStudentDetail(id).getStuNo());
        return Result.success(result.summary("批量删除学生"), result);
    }

    // ==================== 教务代选 ====================

    @Operation(summary = "查询指定学生的选课记录")
    @GetMapping("/{studentId}/selections")
    public Result<PageResult<CourseSelection>> studentSelections(
            @PathVariable Long studentId,
            @RequestParam(defaultValue = "1") Long pageNum,
            @RequestParam(defaultValue = "10") Long pageSize,
            @RequestParam(required = false) Long semesterId,
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) Integer selectType,
            @RequestParam(required = false) String keyword) {
        return Result.success(selectionService.pageStudentSelections(
                studentId, pageNum, pageSize, semesterId, status, selectType, keyword));
    }

    @Operation(summary = "查询指定学生的可选课程",
        description = "排除该生本学期已选课程，余量与已选标记由服务层回填")
    @GetMapping("/{studentId}/available-courses")
    public Result<PageResult<Course>> studentAvailableCourses(@PathVariable Long studentId,
                                                              CourseQueryDTO query) {
        return Result.success(selectionService.pageStudentAvailableCourses(query, studentId));
    }

    @Operation(summary = "教务代选", description = "绕过选课时间窗口，保留学分/冲突/容量校验")
    @OperationLog(module = "教务代选", operation = "代选课程")
    @PostMapping("/{studentId}/selections")
    public Result<SelectionResultVO> addSelection(@PathVariable Long studentId,
                                                  @RequestParam Long courseId,
                                                  @RequestParam String reason) {
        return Result.success("代选成功",
                selectionService.adminAddSelection(studentId, courseId, reason));
    }

    @Operation(summary = "教务代退选", description = "已录入成绩的课程不可退选")
    @OperationLog(module = "教务代选", operation = "代退选课程")
    @DeleteMapping("/{studentId}/selections/{courseId}")
    public Result<Void> removeSelection(@PathVariable Long studentId,
                                       @PathVariable Long courseId,
                                       @RequestParam String reason) {
        selectionService.adminRemoveSelection(studentId, courseId, reason);
        return Result.success("代退选成功", null);
    }
}
