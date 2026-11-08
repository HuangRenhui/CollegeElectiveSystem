package com.college.elective.controller;

import com.college.elective.aspect.OperationLog;
import com.college.elective.common.BatchRunner;
import com.college.elective.common.PageResult;
import com.college.elective.common.Result;
import com.college.elective.entity.Notice;
import com.college.elective.service.NoticeService;
import com.college.elective.vo.BatchResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 管理员公告管理接口。
 */
@Tag(name = "10-公告管理（管理员）", description = "公告发布、下架与删除")
@PreAuthorize("hasRole('ADMIN')")
@RestController
@RequestMapping("/admin/notices")
@RequiredArgsConstructor
public class AdminNoticeController {

    private final NoticeService noticeService;

    @Operation(summary = "分页查询公告")
    @GetMapping
    public Result<PageResult<Notice>> page(
            @RequestParam(defaultValue = "1") Long pageNum,
            @RequestParam(defaultValue = "10") Long pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String noticeType,
            @RequestParam(required = false) Integer status) {
        return Result.success(noticeService.pageNotices(pageNum, pageSize, keyword, noticeType, status));
    }

    @Operation(summary = "公告详情")
    @GetMapping("/{id}")
    public Result<Notice> detail(@PathVariable Long id) {
        return Result.success(noticeService.getNoticeDetail(id));
    }

    @Operation(summary = "发布/保存公告")
    @OperationLog(module = "公告管理", operation = "保存公告")
    @PostMapping
    public Result<Void> save(@RequestBody Notice notice) {
        noticeService.saveNotice(notice);
        return Result.success("公告保存成功", null);
    }

    @Operation(summary = "变更公告状态", description = "0-草稿 1-已发布 2-已下架")
    @OperationLog(module = "公告管理", operation = "变更公告状态")
    @PutMapping("/{id}/status/{status}")
    public Result<Void> updateStatus(@PathVariable Long id, @PathVariable Integer status) {
        noticeService.updateStatus(id, status);
        return Result.success("状态更新成功", null);
    }

    @Operation(summary = "置顶/取消置顶",
        description = "同一角色可见的置顶只保留一条：置顶 ALL 会取消全部置顶；置顶 STUDENT/TEACHER 只取消 ALL 与同角色的置顶，另一角色的专属置顶保留")
    @OperationLog(module = "公告管理", operation = "公告置顶")
    @PutMapping("/{id}/top/{topFlag}")
    public Result<Void> updateTop(@PathVariable Long id, @PathVariable Integer topFlag) {
        noticeService.updateTopFlag(id, topFlag);
        return Result.success(Integer.valueOf(1).equals(topFlag) ? "已置顶" : "已取消置顶", null);
    }

    @Operation(summary = "删除公告")
    @OperationLog(module = "公告管理", operation = "删除公告")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        noticeService.deleteNotice(id);
        return Result.success("删除成功", null);
    }

    // ==================== 批量操作 ====================

    @Operation(summary = "批量变更公告状态", description = "0-草稿 1-已发布 2-已下架")
    @OperationLog(module = "公告管理", operation = "批量变更公告状态")
    @PostMapping("/batch/status")
    public Result<BatchResultVO> batchStatus(@RequestBody List<Long> ids,
                                             @RequestParam Integer status) {
        BatchResultVO result = BatchRunner.run(ids, id -> noticeService.updateStatus(id, status),
            id -> noticeService.getNoticeDetail(id).getTitle());
        return Result.success(result.summary("批量变更公告状态"), result);
    }

    @Operation(summary = "批量删除公告")
    @OperationLog(module = "公告管理", operation = "批量删除公告")
    @PostMapping("/batch/delete")
    public Result<BatchResultVO> batchDelete(@RequestBody List<Long> ids) {
        BatchResultVO result = BatchRunner.run(ids, noticeService::deleteNotice,
            id -> noticeService.getNoticeDetail(id).getTitle());
        return Result.success(result.summary("批量删除公告"), result);
    }
}
