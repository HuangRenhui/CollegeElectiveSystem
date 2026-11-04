package com.college.elective.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 抽签结果明细（每个志愿一行）。
 *
 * <p>不继承 {@link com.college.elective.common.BaseEntity}：
 * 明细表是「只增不改」的审计数据，没有 update_time / 逻辑删除语义，
 * 少两个字段能让百万级插入少写两次。</p>
 */
@Data
@TableName("lottery_result")
@Schema(description = "抽签结果明细")
public class LotteryResult {

    @Schema(description = "主键ID")
    @TableId(type = IdType.AUTO)
    private Long id;

    @Schema(description = "批次ID")
    private Long batchId;

    @Schema(description = "学生ID")
    private Long studentId;

    @Schema(description = "课程ID")
    private Long courseId;

    @Schema(description = "志愿序")
    private Integer wishPriority;

    @Schema(description = "投入点数")
    private Integer points;

    @Schema(description = "是否中签：0-未中 1-中签")
    private Integer hit;

    @Schema(description = "未中原因 / 中签方式")
    private String reason;

    @Schema(description = "在该课程的投档顺位")
    private Integer rankInCourse;

    // ---------------- 非数据库字段（结果页展示） ----------------

    @Schema(description = "课程名称")
    @TableField(exist = false)
    private String courseName;

    @Schema(description = "课程编号")
    @TableField(exist = false)
    private String courseCode;

    @Schema(description = "学分")
    @TableField(exist = false)
    private BigDecimal credit;

    @Schema(description = "课程类型")
    @TableField(exist = false)
    private String courseType;

    @Schema(description = "排课文本（如「周一 第1-2节 第1-16周(每周)」），服务层批量回填")
    @TableField(exist = false)
    private String scheduleText;
}
