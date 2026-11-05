package com.college.elective.controller;

import com.college.elective.aspect.OperationLog;
import com.college.elective.common.PageResult;
import com.college.elective.common.Result;
import com.college.elective.dto.CourseQueryDTO;
import com.college.elective.dto.LotteryPrecheckDTO;
import com.college.elective.dto.LotteryWishSubmitDTO;
import com.college.elective.entity.CourseWish;
import com.college.elective.security.SecurityUtils;
import com.college.elective.service.LotteryService;
import com.college.elective.vo.LotteryCourseVO;
import com.college.elective.vo.LotteryHotVO;
import com.college.elective.vo.LotteryPrecheckVO;
import com.college.elective.vo.LotteryResultVO;
import com.college.elective.vo.LotteryStatusVO;
import com.college.elective.vo.SelectionResultVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 学生端「志愿填报 + 抽签」接口。
 *
 * <p>学生端的选课入口：提交志愿 → 等待抽签 → 查看结果，名额由抽签统一产生。</p>
 */
@Tag(name = "02-学生志愿抽签", description = "志愿填报、资格预校验、填报热度与抽签结果")
@RestController
@RequestMapping("/student/lottery")
@RequiredArgsConstructor
public class StudentLotteryController {

    private final LotteryService lotteryService;

    @Operation(summary = "志愿填报课程列表",
        description = "含静态名额、填报人数、热度分档、结构化排课与硬/软约束原因")
    @GetMapping("/courses")
    public Result<PageResult<LotteryCourseVO>> courses(CourseQueryDTO query) {
        return Result.success(lotteryService.pageCourses(query, SecurityUtils.requireStudentId()));
    }

    @Operation(summary = "我的志愿列表")
    @GetMapping("/wishes")
    public Result<List<CourseWish>> wishes(@RequestParam(required = false) Integer roundNo) {
        return Result.success(lotteryService.listWishes(SecurityUtils.requireStudentId(), roundNo));
    }

    @Operation(summary = "批量提交志愿", description = "整批覆盖 + 幂等 upsert；强制调剂模式下 acceptAdjust 恒为 1")
    @OperationLog(module = "志愿抽签", operation = "提交志愿")
    @PostMapping("/wishes")
    public Result<List<CourseWish>> submit(@RequestBody LotteryWishSubmitDTO dto) {
        return Result.success("志愿已保存",
            lotteryService.submitWishes(dto, SecurityUtils.requireStudentId()));
    }

    @Operation(summary = "删除单个志愿")
    @OperationLog(module = "志愿抽签", operation = "删除志愿")
    @DeleteMapping("/wishes/{courseId}")
    public Result<Void> delete(@PathVariable Long courseId) {
        lotteryService.deleteWish(courseId, SecurityUtils.requireStudentId());
        return Result.success("已删除", null);
    }

    @Operation(summary = "当前抽签阶段与点数额度")
    @GetMapping("/status")
    public Result<LotteryStatusVO> status() {
        return Result.success(lotteryService.status(SecurityUtils.requireStudentId()));
    }

    @Operation(summary = "我的抽签结果", description = "含每个志愿的未中原因与退选权限；可按学期与轮次回看往期结果")
    @GetMapping("/result")
    public Result<LotteryResultVO> result(@RequestParam(required = false) Long semesterId,
                                          @RequestParam(required = false) Integer roundNo) {
        return Result.success(lotteryService.myResult(SecurityUtils.requireStudentId(), semesterId, roundNo));
    }

    @Operation(summary = "提交前批量资格复核",
        description = "提交前以服务端快照复核一次，避免「页面显示可选、抽签时被跳过」的黑箱感")
    @PostMapping("/precheck")
    public Result<LotteryPrecheckVO> precheck(@RequestBody LotteryPrecheckDTO dto) {
        return Result.success(lotteryService.precheck(dto, SecurityUtils.requireStudentId()));
    }

    @Operation(summary = "填报热度", description = "行内热度 + 中性聚合统计；数据刻意滞后，且不返回课程排名")
    @GetMapping("/hot")
    public Result<LotteryHotVO> hot(@RequestParam(required = false) Integer roundNo,
                                    @RequestParam(required = false) List<Long> courseIds) {
        return Result.success(lotteryService.hot(roundNo, courseIds));
    }

    @Operation(summary = "退选", description = "R1 公布后窗口内可退；R2 结果为最终结果，禁退（3013）")
    @OperationLog(module = "志愿抽签", operation = "退选")
    @PostMapping("/drop/{courseId}")
    public Result<SelectionResultVO> drop(@PathVariable Long courseId) {
        return Result.success("退课成功", lotteryService.drop(courseId));
    }
}
