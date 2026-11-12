package com.college.elective.controller;

import com.college.elective.aspect.OperationLog;
import com.college.elective.common.ExcelModule;
import com.college.elective.common.Result;
import com.college.elective.dto.ExcelExportQuery;
import com.college.elective.service.ExcelExportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Excel 报表导出接口。
 *
 * <p>返回原始字节流（{@code application/vnd.ms-excel}），
 * 不是 JSON 包装，前端需用 {@code responseType: 'blob'} 接收。</p>
 */
@Tag(name = "06-报表导出", description = "成绩单、课程成绩单、选课名单 Excel 导出")
@RestController
@RequestMapping
@RequiredArgsConstructor
public class ExcelExportController {

    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final ExcelExportService excelExportService;

    @Operation(summary = "导出我的成绩单", description = "学生端：导出当前登录学生的成绩单，semesterId 为空表示全部学期")
    @OperationLog(module = "报表导出", operation = "导出成绩单")
    @GetMapping("/student/grades/export")
    public ResponseEntity<byte[]> exportMyGrades(
            @RequestParam(required = false) Long semesterId) {
        byte[] data = excelExportService.exportStudentGradeReport(semesterId);
        return toResponse(data, "成绩单-" + LocalDateTime.now().format(FILE_TS) + ".xlsx");
    }

    @Operation(summary = "导出课程成绩单", description = "教师端：导出指定课程的成绩录入单（含草稿）；传 studentIds 可只导出指定学生")
    @OperationLog(module = "报表导出", operation = "导出课程成绩单")
    @GetMapping("/teacher/courses/{courseId}/grade-sheet/export")
    public ResponseEntity<byte[]> exportCourseGrades(@PathVariable Long courseId,
                                                     @RequestParam(required = false) List<Long> studentIds) {
        byte[] data = excelExportService.exportCourseGradeSheet(courseId, studentIds);
        return toResponse(data, "课程成绩单-" + courseId + "-" + LocalDateTime.now().format(FILE_TS) + ".xlsx");
    }

    @Operation(summary = "导出选课名单", description = "教师/管理员：导出指定课程的选课学生名单")
    @OperationLog(module = "报表导出", operation = "导出选课名单")
    @GetMapping("/teacher/courses/{courseId}/selections/export")
    public ResponseEntity<byte[]> exportCourseSelections(@PathVariable Long courseId) {
        byte[] data = excelExportService.exportCourseSelections(courseId);
        return toResponse(data, "选课名单-" + courseId + "-" + LocalDateTime.now().format(FILE_TS) + ".xlsx");
    }

    /**
     * 按模块导出业务数据（课程 / 学生 / 教师 / 院系 / 专业 / 教室）。
     *
     * <p>与导入共用 {@link ExcelModule} 的列定义，导出的文件可直接再导入。</p>
     *
     * <p><b>导出范围按优先级确定</b>：</p>
     * <ol>
     *   <li>传了 {@code ids}：只导出勾选的记录；</li>
     *   <li>没传 {@code ids} 但带了筛选参数：导出<b>当前筛选结果</b>；</li>
     *   <li>两者都没有：全量导出。</li>
     * </ol>
     *
     * <p>筛选参数与列表页同名（courseName / semesterId / deptId / keyword 等），
     * 由 {@link ExcelExportQuery} 统一绑定，避免前后端为导出单独维护一套参数名。</p>
     *
     * <p>路径前缀放在 {@code /admin/excel} 下，复用导入接口既有的目录归属，
     * 同时继承 {@code SecurityConfig} 中 {@code /admin/**} 的管理员鉴权，
     * 不必在本方法上再写 {@code @PreAuthorize}。</p>
     *
     * @param module 模块标识：course/student/teacher/department/major/classroom
     * @param ids    指定要导出的记录ID，为空表示按筛选条件或全量导出
     * @param query  筛选条件，全部为空表示不限定范围
     */
    @Operation(summary = "按模块导出数据",
        description = "优先导出勾选记录；未勾选时按筛选条件导出；筛选为空则全量导出")
    @OperationLog(module = "报表导出", operation = "导出模块数据")
    @GetMapping("/admin/excel/export/{module}")
    public ResponseEntity<byte[]> exportModule(
            @Parameter(description = "模块标识：course/student/teacher/department/major/classroom")
            @PathVariable String module,
            @Parameter(description = "要导出的记录ID列表，为空表示按筛选条件或全量导出")
            @RequestParam(required = false) List<Long> ids,
            @Parameter(description = "筛选条件，字段含义与列表页查询一致")
            @ModelAttribute ExcelExportQuery query) {
        ExcelModule target = ExcelModule.of(module);
        byte[] data = excelExportService.exportModule(target, ids, query);
        String suffix;
        if (ids != null && !ids.isEmpty()) {
            suffix = "选中" + ids.size() + "条";
        } else if (query.hasAnyFilter()) {
            suffix = "筛选结果";
        } else {
            suffix = "全部";
        }
        return toResponse(data,
            target.getTitle() + suffix + "-" + LocalDateTime.now().format(FILE_TS) + ".xlsx");
    }

    /**
     * 组装下载响应。
     *
     * <p>文件名必须 URL 编码：中文名在部分浏览器下会乱码，
     * 且 Spring 默认不允许响应头含非 ASCII 字符。</p>
     */
    private ResponseEntity<byte[]> toResponse(byte[] data, String fileName) {
        String encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .header(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename*=UTF-8''" + encoded)
            .body(data);
    }
}
