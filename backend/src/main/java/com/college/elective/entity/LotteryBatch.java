package com.college.elective.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.college.elective.common.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 抽签批次（审计与可复现）。
 *
 * <p>保存 seed 与统计口径，任何人拿到「seed + 志愿快照」都能独立复算出同一结果，
 * 这是回应「是不是内定」质疑的关键证据链。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("lottery_batch")
@Schema(description = "抽签批次")
public class LotteryBatch extends BaseEntity {

    /** 批次状态：本次有效（学生对账以它为准） */
    public static final String STATUS_EFFECTIVE = "EFFECTIVE";
    /** 批次状态：同轮重跑后被覆盖，仅作历史留档 */
    public static final String STATUS_SUPERSEDED = "SUPERSEDED";
    /** 批次状态：结果未公布即被回滚，仅作历史留档 */
    public static final String STATUS_REVERTED = "REVERTED";

    @Schema(description = "主键ID")
    @TableId(type = IdType.AUTO)
    private Long id;

    @Schema(description = "学期ID")
    private Long semesterId;

    @Schema(description = "轮次：1-R1 2-R2")
    private Integer roundNo;

    @Schema(description = "同一轮的第几次抽签，从 1 开始")
    private Integer attemptNo;

    @Schema(description = "批次状态：EFFECTIVE-本次有效 SUPERSEDED-被重跑覆盖 REVERTED-已回滚")
    private String status;

    @Schema(description = "失效/回滚时间（有效批次为空）")
    private LocalDateTime voidTime;

    @Schema(description = "失效/回滚操作人")
    private String voidBy;

    @Schema(description = "作废原因（重跑/回滚/重开一轮），审计必填")
    private String voidReason;

    @Schema(description = "结果公布时刻（未公布为空）")
    private LocalDateTime publishTime;

    @Schema(description = "结果公布操作人")
    private String publishBy;

    @Schema(description = "随机种子（公开）")
    private String seed;

    @Schema(description = "权重策略")
    private String weightStrategy;

    @Schema(description = "参与学生数")
    private Integer participantCount;

    @Schema(description = "志愿总数")
    private Integer wishCount;

    @Schema(description = "中签志愿数（含调剂）")
    private Integer hitCount;

    @Schema(description = "学生满足率（%）")
    private BigDecimal satisfyRate;

    @Schema(description = "抽签开始时刻")
    private LocalDateTime startTime;

    @Schema(description = "抽签结束时刻")
    private LocalDateTime endTime;

    @Schema(description = "触发人")
    private String operator;
}
