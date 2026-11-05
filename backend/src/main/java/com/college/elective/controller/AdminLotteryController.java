package com.college.elective.controller;

import com.college.elective.aspect.OperationLog;
import com.college.elective.common.Result;
import com.college.elective.entity.LotteryBatch;
import com.college.elective.entity.Semester;
import com.college.elective.service.LotteryService;
import com.college.elective.vo.LotteryReportVO;
import com.college.elective.vo.LotteryStatusVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 管理端抽签控制台接口。
 *
 * <p>阶段流转严格串行：开启填报 → 截止 → 抽签 → 公布 → （R1 退选窗口）→ 开启 R2。</p>
 *
 * <p>执行方式由学期 {@code draw_mode} 决定，默认为 <b>自动</b>：填报截止后，
 * 下一次阶段查询即自动完成「截止 → 抽签 → 公布」，无需人工值守；
 * 管理员可随时切换为 <b>手动</b>，此时每一步都需显式点击。
 * 自动与手动共用同一套阶段校验，切换不影响已产生的批次。</p>
 */
@Tag(name = "09-抽签管理（管理员）", description = "开启填报、截止、执行抽签、公布结果与报告")
@PreAuthorize("hasRole('ADMIN')")
@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
public class AdminLotteryController {

    private final LotteryService lotteryService;

    @Operation(summary = "开启 R1 志愿填报")
    @OperationLog(module = "抽签管理", operation = "开启R1填报")
    @PutMapping("/semesters/{id}/lottery/open-r1")
    public Result<Semester> openR1(
        @PathVariable Long id,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime wishStart,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime wishEnd,
        @RequestParam(required = false) String reason) {
        return Result.success("已开启志愿填报", lotteryService.openR1(id, wishStart, wishEnd, reason));
    }

    @Operation(summary = "切换抽签执行方式", description = "AUTO：填报截止后自动出结果；MANUAL：由管理员手动执行。默认 AUTO")
    @OperationLog(module = "抽签管理", operation = "切换执行方式")
    @PutMapping("/semesters/{id}/lottery/mode")
    public Result<Semester> updateMode(@PathVariable Long id,
                                       @RequestParam(required = false) String mode) {
        return Result.success("执行方式已更新", lotteryService.updateDrawMode(id, mode));
    }

    @Operation(summary = "抽签状态（管理端）", description = "查询时会顺带检查自动出结果条件，AUTO 模式下可能触发阶段推进")
    @GetMapping("/lottery/{semesterId}/status")
    public Result<LotteryStatusVO> status(@PathVariable Long semesterId) {
        return Result.success(lotteryService.statusOfSemester(semesterId));
    }

    @Operation(summary = "截止填报（锁定志愿）")
    @OperationLog(module = "抽签管理", operation = "截止填报")
    @PutMapping("/semesters/{id}/lottery/lock")
    public Result<Semester> lock(@PathVariable Long id) {
        return Result.success("已截止填报", lotteryService.lock(id));
    }

    @Operation(summary = "重新开放本轮填报",
        description = "把 R1_LOCKED / R2_LOCKED 回退到对应 COLLECTING，用于零志愿或截止后补填")
    @OperationLog(module = "抽签管理", operation = "重新开放填报")
    @PutMapping("/semesters/{id}/lottery/reopen")
    public Result<Semester> reopen(
        @PathVariable Long id,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime wishEnd) {
        return Result.success("已重新开放填报", lotteryService.reopen(id, wishEnd));
    }

    @Operation(summary = "调整填报截止时间",
        description = "仅「填报中」的轮次可用：不改变阶段，只更新截止时间，自动模式会按新时间重新排期")
    @OperationLog(module = "抽签管理", operation = "调整填报截止时间")
    @PutMapping("/semesters/{id}/lottery/wish-end")
    public Result<Semester> updateWishEnd(
        @PathVariable Long id,
        @RequestParam
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime wishEnd) {
        return Result.success("填报截止时间已更新", lotteryService.updateWishEnd(id, wishEnd));
    }

    @Operation(summary = "执行抽签", description = "同步执行（单写者锁保护），可直接返回批次统计")
    @OperationLog(module = "抽签管理", operation = "执行抽签")
    @PostMapping("/lottery/{semesterId}/draw")
    public Result<LotteryBatch> draw(@PathVariable Long semesterId) {
        return Result.success("抽签完成", lotteryService.draw(semesterId));
    }

    @Operation(summary = "公布本轮结果")
    @OperationLog(module = "抽签管理", operation = "公布结果")
    @PostMapping("/lottery/{semesterId}/publish")
    public Result<Semester> publish(@PathVariable Long semesterId) {
        return Result.success("结果已公布", lotteryService.publish(semesterId));
    }

    @Operation(summary = "开启 R2 填报", description = "同时关闭 R1 退选窗口")
    @OperationLog(module = "抽签管理", operation = "开启R2填报")
    @PutMapping("/semesters/{id}/lottery/r2-open")
    public Result<Semester> openR2(
        @PathVariable Long id,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime wishEnd) {
        return Result.success("已开启第二轮填报", lotteryService.openR2(id, wishEnd));
    }

    @Operation(summary = "回滚本轮未公布的结果", description = "必须填写回滚原因，写入批次留档")
    @OperationLog(module = "抽签管理", operation = "回滚抽签")
    @PostMapping("/lottery/{semesterId}/revert")
    public Result<Void> revert(@PathVariable Long semesterId,
                               @RequestParam String reason) {
        lotteryService.revert(semesterId, reason);
        return Result.success("已回滚本轮结果", null);
    }

    @Operation(summary = "结束本轮选课", description = "R1/R2 结果公布后关闭本轮，学期状态置为已结束")
    @OperationLog(module = "抽签管理", operation = "结束本轮选课")
    @PostMapping("/lottery/{semesterId}/close")
    public Result<Semester> close(@PathVariable Long semesterId) {
        return Result.success("本轮选课已结束", lotteryService.close(semesterId));
    }

    @Operation(summary = "恢复 R2 流程",
        description = "R1 公布后误点结束选课时，可恢复 R2 填报；仅当最后一次执行的批次为 R1 时可用")
    @OperationLog(module = "抽签管理", operation = "恢复R2流程")
    @PostMapping("/lottery/{semesterId}/resume-r2")
    public Result<Semester> resumeR2(
        @PathVariable Long semesterId,
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime wishEnd) {
        return Result.success("已恢复 R2 填报流程", lotteryService.resumeR2(semesterId, wishEnd));
    }

    @Operation(summary = "批次列表",
        description = "默认只返回当前有效批次；includeHistory=true 时连同被覆盖/已回滚的历史一起返回")
    @GetMapping("/lottery/{semesterId}/batches")
    public Result<List<LotteryBatch>> batches(
        @PathVariable Long semesterId,
        @RequestParam(required = false, defaultValue = "false") boolean includeHistory) {
        return Result.success(lotteryService.listBatches(semesterId, includeHistory));
    }

    @Operation(summary = "下载批次输入快照",
        description = "返回抽签时冻结的课程、学生与志愿 JSON，用于独立复算与审计")
    @GetMapping("/lottery/batch/{batchId}/snapshot")
    public ResponseEntity<byte[]> snapshot(@PathVariable Long batchId) {
        byte[] json = lotteryService.snapshot(batchId);
        ContentDisposition disposition = ContentDisposition.attachment()
            .filename("lottery-batch-" + batchId + "-snapshot.json", StandardCharsets.UTF_8)
            .build();
        // 用 octet-stream 而不是 application/json：前端下载工具会把 json 响应
        // 当成业务错误解析，导致快照文件无法落盘
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .body(json);
    }

    @Operation(summary = "批次报告", description = "含零中签学生数、课程志愿数/中签数/剩余名额")
    @GetMapping("/lottery/batch/{batchId}/report")
    public Result<LotteryReportVO> report(@PathVariable Long batchId) {
        return Result.success(lotteryService.report(batchId));
    }
}
