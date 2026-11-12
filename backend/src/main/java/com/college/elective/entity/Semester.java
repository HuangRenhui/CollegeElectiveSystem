package com.college.elective.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.college.elective.common.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 学期实体。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("semester")
@Schema(description = "学期")
public class Semester extends BaseEntity {

    @Schema(description = "主键ID")
    @TableId(type = IdType.AUTO)
    private Long id;

    @Schema(description = "学期编码，如 2026-2027-1")
    private String semesterCode;

    @Schema(description = "学期名称")
    private String semesterName;

    @Schema(description = "学期开始日期")
    private LocalDate startDate;

    @Schema(description = "学期结束日期")
    private LocalDate endDate;

    @Schema(description = "选课开放时间")
    private LocalDateTime selectStartTime;

    @Schema(description = "选课截止时间")
    private LocalDateTime selectEndTime;

    @Schema(description = "评价开放开始时间（NULL 表示不限制）")
    private LocalDateTime reviewStartTime;

    @Schema(description = "评价开放结束时间（NULL 表示不限制）")
    private LocalDateTime reviewEndTime;

    @Schema(description = "总教学周数")
    private Integer totalWeeks;

    @Schema(description = "是否当前学期：0-否 1-是")
    private Integer isCurrent;

    @Schema(description = "状态：0-未开始 1-选课中 2-进行中 3-已结束")
    private Integer status;

    /**
     * 当前时间是否处于选课窗口内。
     */
    public boolean inSelectionPeriod() {
        LocalDateTime now = LocalDateTime.now();
        return selectStartTime != null && selectEndTime != null
                && !now.isBefore(selectStartTime) && !now.isAfter(selectEndTime);
    }

    /**
     * 当前时间是否处于评价开放窗口内。
     *
     * <p><b>未配置时视为不限制</b>（返回 {@code true}），以保持与评价窗口
     * 功能上线前一致的行为，避免因教务漏配时间导致学生无法评价。</p>
     *
     * @return true 表示允许提交评价
     */
    public boolean inReviewPeriod() {
        if (reviewStartTime == null || reviewEndTime == null) {
            return true;
        }
        LocalDateTime now = LocalDateTime.now();
        return !now.isBefore(reviewStartTime) && !now.isAfter(reviewEndTime);
    }

    /**
     * 评价窗口是否已结束（用于「评教结束后才开放评价明细」）。
     *
     * <p><b>未配置结束时间视为不限制</b>，与 {@link #inReviewPeriod()} 保持一致，
     * 返回 {@code true}，避免因教务漏配时间导致历史评价永远看不到。</p>
     *
     * @return true 表示已过评价截止时间
     */
    public boolean isReviewPeriodEnded() {
        return reviewEndTime == null || LocalDateTime.now().isAfter(reviewEndTime);
    }
}
