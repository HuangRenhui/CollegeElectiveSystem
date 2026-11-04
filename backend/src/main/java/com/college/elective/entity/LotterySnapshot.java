package com.college.elective.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 抽签输入快照（审计复算用）。
 *
 * <p>批次记录 seed 与统计值只能说明「跑了什么」，不能证明「按什么输入跑的」。
 * 本表在抽签落库的同一事务内冻结课程名额、学生已占用情况与全部志愿，
 * 事后即使课程容量、志愿被修改，也能按快照 + seed 独立复算。</p>
 */
@Data
@TableName("lottery_batch_snapshot")
@Schema(description = "抽签输入快照")
public class LotterySnapshot {

    @Schema(description = "主键ID")
    @TableId(type = IdType.AUTO)
    private Long id;

    @Schema(description = "批次ID")
    private Long batchId;

    @Schema(description = "学期ID")
    private Long semesterId;

    @Schema(description = "轮次：1-R1 2-R2")
    private Integer roundNo;

    @Schema(description = "同一轮的第几次抽签")
    private Integer attemptNo;

    /** gzip 压缩的 JSON 原文，避免大学期快照撑爆 max_allowed_packet */
    @Schema(description = "gzip 压缩的抽签输入快照（JSON）")
    private byte[] content;

    @Schema(description = "快照原文 SHA-256，用于完整性校验")
    private String contentHash;

    @Schema(description = "快照原文字节数")
    private Integer contentSize;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;
}
