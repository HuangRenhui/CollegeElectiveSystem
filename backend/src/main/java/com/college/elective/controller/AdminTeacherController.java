package com.college.elective.controller;

import com.college.elective.aspect.OperationLog;
import com.college.elective.common.BatchRunner;
import com.college.elective.common.Constants;
import com.college.elective.common.PageResult;
import com.college.elective.common.Result;
import com.college.elective.dto.TeacherDTO;
import com.college.elective.entity.Teacher;
import com.college.elective.service.SysUserService;
import com.college.elective.service.TeacherService;
import com.college.elective.vo.BatchResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 管理员教师管理接口。
 */
@Tag(name = "07-教师管理（管理员）", description = "教师信息维护、账号状态管理与批量操作")
@PreAuthorize("hasRole('ADMIN')")
@RestController
@RequestMapping("/admin/teachers")
@RequiredArgsConstructor
public class AdminTeacherController {

    private final TeacherService teacherService;
    private final SysUserService userService;

    @Operation(summary = "分页查询教师")
    @GetMapping
    public Result<PageResult<Teacher>> page(
            @RequestParam(defaultValue = "1") Long pageNum,
            @RequestParam(defaultValue = "10") Long pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Long deptId,
            @RequestParam(required = false) String title) {
        return Result.success(teacherService.pageTeachers(pageNum, pageSize, keyword, deptId, title));
    }

    @Operation(summary = "教师下拉选项")
    @GetMapping("/options")
    public Result<List<Teacher>> options(@RequestParam(required = false) Long deptId) {
        return Result.success(teacherService.listOptions(deptId));
    }

    @Operation(summary = "教师详情")
    @GetMapping("/{id}")
    public Result<Teacher> detail(@PathVariable Long id) {
        return Result.success(teacherService.getTeacherDetail(id));
    }

    @Operation(summary = "新增教师", description = "自动创建登录账号，初始密码 123456")
    @OperationLog(module = "教师管理", operation = "新增教师")
    @PostMapping
    public Result<Void> create(@Valid @RequestBody TeacherDTO dto) {
        teacherService.createTeacher(dto);
        return Result.success("教师创建成功，初始密码为 123456", null);
    }

    @Operation(summary = "修改教师")
    @OperationLog(module = "教师管理", operation = "修改教师")
    @PutMapping
    public Result<Void> update(@Valid @RequestBody TeacherDTO dto) {
        teacherService.updateTeacher(dto);
        return Result.success("教师信息修改成功", null);
    }

    @Operation(summary = "删除教师")
    @OperationLog(module = "教师管理", operation = "删除教师")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        teacherService.deleteTeacher(id);
        return Result.success("教师删除成功", null);
    }

    @Operation(summary = "启用/禁用教师账号")
    @OperationLog(module = "教师管理", operation = "变更教师状态")
    @PutMapping("/{id}/status/{status}")
    public Result<Void> updateStatus(@PathVariable Long id, @PathVariable Integer status) {
        teacherService.updateStatus(id, status);
        return Result.success("状态更新成功", null);
    }

    // ==================== 批量操作 ====================

    @Operation(summary = "批量启用/禁用教师", description = "0-禁用 1-启用；禁用会同时踢下线")
    @OperationLog(module = "教师管理", operation = "批量变更教师状态")
    @PostMapping("/batch/status")
    public Result<BatchResultVO> batchStatus(@RequestBody List<Long> ids,
                                             @RequestParam Integer status) {
        BatchResultVO result = BatchRunner.run(ids, id -> teacherService.updateStatus(id, status),
            id -> teacherService.getTeacherDetail(id).getTeacherNo());
        return Result.success(result.summary("批量变更教师状态"), result);
    }

    @Operation(summary = "批量重置密码", description = "统一重置为初始密码 123456")
    @OperationLog(module = "教师管理", operation = "批量重置密码")
    @PostMapping("/batch/reset-password")
    public Result<BatchResultVO> batchResetPassword(@RequestBody List<Long> ids) {
        BatchResultVO result = BatchRunner.run(ids, id -> {
            Teacher teacher = teacherService.getTeacherDetail(id);
            userService.resetPassword(teacher.getUserId(), Constants.DEFAULT_PASSWORD);
        }, id -> teacherService.getTeacherDetail(id).getTeacherNo());
        return Result.success(result.summary("批量重置教师密码"), result);
    }

    @Operation(summary = "批量删除教师", description = "仍有授课任务的教师会失败，逐条返回原因")
    @OperationLog(module = "教师管理", operation = "批量删除教师")
    @PostMapping("/batch/delete")
    public Result<BatchResultVO> batchDelete(@RequestBody List<Long> ids) {
        BatchResultVO result = BatchRunner.run(ids, teacherService::deleteTeacher,
            id -> teacherService.getTeacherDetail(id).getTeacherNo());
        return Result.success(result.summary("批量删除教师"), result);
    }
}
