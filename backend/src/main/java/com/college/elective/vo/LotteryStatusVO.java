package com.college.elective.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 学生端抽签状态（阶段、截止时间、点数额度）。
 */
@Data
@Schema(description = "抽签状态")
public class LotteryStatusVO {

    @Schema(description = "学期ID")
    private Long semesterId;

    @Schema(description = "学期名称")
    private String semesterName;

    @Schema(description = "选课模式：本分支固定 LOTTERY（志愿抽签）")
    private String selectionMode;

    @Schema(description = "抽签阶段")
    private String phase;

    @Schema(description = "阶段中文说明")
    private String phaseText;

    @Schema(description = "当前轮次：1/2")
    private Integer roundNo;

    @Schema(description = "当前是否可填报/修改志愿")
    private Boolean collecting;

    @Schema(description = "当前是否已公布结果")
    private Boolean published;

    @Schema(description = "志愿填报开始时间")
    private LocalDateTime wishStartTime;

    @Schema(description = "志愿填报截止时间")
    private LocalDateTime wishEndTime;

    @Schema(description = "结果公布时间")
    private LocalDateTime publishTime;

    @Schema(description = "第一轮退选截止时刻")
    private LocalDateTime r1DropDeadline;

    @Schema(description = "是否强制接受调剂（true 时前端按钮只读且选中）")
    private Boolean forceAdjust;

    @Schema(description = "每轮最多志愿数")
    private Integer maxWishes;

    @Schema(description = "每轮点数总额度")
    private Integer pointsBudget;

    @Schema(description = "填报通道是否开启（Redis 总闸），false 时页面不可提交")
    private Boolean channelOpen;

    @Schema(description = "本学期选课学分上限（来自 election.selection.max-credit）")
    private java.math.BigDecimal creditLimit;

    @Schema(description = "本轮已投入点数")
    private Integer pointsUsed;

    @Schema(description = "本轮剩余点数")
    private Integer pointsRemain;

    @Schema(description = "我已填报的志愿数")
    private Integer myWishCount;

    @Schema(description = "是否处于 R2（只可填剩余名额课程）")
    private Boolean round2;

    @Schema(description = "抽签执行方式：AUTO-截止后自动出结果 MANUAL-管理员手动执行")
    private String drawMode;

    @Schema(description = "自动出结果的时刻（AUTO 模式下填报截止即视为出结果时刻）")
    private LocalDateTime autoDrawAt;

    @Schema(description = "是否只读：历史学期仅可查看抽签记录")
    private Boolean readOnly;

    @Schema(description = "只读原因（只读时有值）")
    private String readOnlyReason;
}
