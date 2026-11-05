package com.college.elective.vo;

import com.college.elective.entity.CourseSelection;
import com.college.elective.entity.LotteryResult;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 学生端抽签结果。
 *
 * <p>结果不可见时（未公布）不返回明细，只返回阶段与时间，
 * 避免前端在抽签完成到公布之间提前泄露结果。</p>
 */
@Data
@Schema(description = "我的抽签结果")
public class LotteryResultVO {

    @Schema(description = "学期ID")
    private Long semesterId;

    @Schema(description = "学期名称")
    private String semesterName;

    @Schema(description = "抽签阶段")
    private String phase;

    @Schema(description = "轮次：1/2")
    private Integer roundNo;

    @Schema(description = "该学期可回看的轮次（学生有结果记录且已公布）")
    private List<Integer> availableRounds = new ArrayList<>();

    @Schema(description = "结果是否已公布")
    private Boolean published;

    @Schema(description = "批次ID")
    private Long batchId;

    @Schema(description = "随机种子（公开，可复算）")
    private String seed;

    @Schema(description = "中签志愿数（含调剂）")
    private Integer hitCount;

    @Schema(description = "是否禁退（R2 结果恒为 true）")
    private Boolean dropLocked;

    @Schema(description = "每个志愿的中签/未中原因")
    private List<LotteryResult> wishResults = new ArrayList<>();

    @Schema(description = "本次中签写入的选课记录（含调剂）")
    private List<CourseSelection> selections = new ArrayList<>();

    @Schema(description = "当前阶段是否允许退选")
    private Boolean dropAllowed;

    @Schema(description = "退选截止时刻（R1）")
    private java.time.LocalDateTime dropDeadline;
}
