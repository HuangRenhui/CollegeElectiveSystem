package com.college.elective.controller;

import com.college.elective.aspect.OperationLog;
import com.college.elective.common.ExcelModule;
import com.college.elective.common.Result;
import com.college.elective.service.ExcelImportService;
import com.college.elective.vo.ImportResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Excel 模板下载与批量导入。
 *
 * <p>模块标识：{@code course} / {@code student} / {@code teacher} /
 * {@code department} / {@code major} / {@code classroom}。</p>
 */
@Tag(name = "09-Excel 导入（管理员）", description = "课程、学生、教师、基础信息的模板下载与批量导入")
@RestController
@RequestMapping("/admin/excel")
@RequiredArgsConstructor
public class ExcelImportController {

    private final ExcelImportService excelImportService;

    @Operation(summary = "下载导入模板", description = "返回 xlsx，含「导入数据」表头与「填写说明」sheet")
    @GetMapping("/template/{module}")
    public ResponseEntity<byte[]> template(
        @Parameter(description = "模块标识：course/student/teacher/department/major/classroom")
        @PathVariable String module) {
        ExcelModule target = ExcelModule.of(module);
        byte[] bytes = excelImportService.buildTemplate(target);
        String fileName = target.getTitle() + "导入模板.xlsx";
        String encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        headers.set(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded);
        headers.setContentLength(bytes.length);
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    @Operation(summary = "批量导入", description = "按模板逐行入库，返回成功数与失败明细（行号 + 原因）")
    @OperationLog(module = "Excel 导入", operation = "批量导入")
    @PostMapping("/import/{module}")
    public Result<ImportResultVO> importData(@PathVariable String module,
                                             @RequestPart("file") MultipartFile file) {
        ExcelModule target = ExcelModule.of(module);
        ImportResultVO result = excelImportService.importData(target, file);
        String message = result.getFailed() == 0
            ? String.format("导入完成，成功 %d 条", result.getSuccess())
            : String.format("导入完成：成功 %d 条，失败 %d 条", result.getSuccess(), result.getFailed());
        return Result.success(message, result);
    }
}
