package com.college.elective.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.college.elective.common.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 选课记录实体。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("course_selection")
@Schema(description = "选课记录")
public class CourseSelection extends BaseEntity {

    @Schema(description = "主键ID")
    @TableId(type = IdType.AUTO)
    private Long id;

    @Schema(description = "学生ID")
    private Long studentId;

    @Schema(description = "课程ID")
    private Long courseId;

    @Schema(description = "学期ID")
    private Long semesterId;

    @Schema(description = "选课时间")
    private LocalDateTime selectTime;

    @Schema(description = "退课时间")
    private LocalDateTime dropTime;

    @Schema(description = "状态：0-已退选 1-已选课 2-已修完")
    private Integer status;

    @Schema(description = "总评成绩")
    private BigDecimal score;

    @Schema(description = "选课方式：1-正常选课 2-管理员代选 3-抽签中签 4-调剂中签")
    private Integer selectType;

    @Schema(description = "抽签轮次：0-非抽签 1-R1 2-R2")
    private Integer lotteryRound;

    @Schema(description = "本轮结果是否禁止退选：0-可退 1-禁退")
    private Integer dropLocked;

    // ---------------- 非数据库字段 ----------------

    /**
     * 当前记录是否可退选。
     *
     * <p>由后端按 {@code dropCourse} 的闸门逐条计算后回填，前端只负责渲染，
     * 避免各页面各自复写一遍退选条件导致按钮与接口判定不一致。</p>
     */
    @Schema(description = "当前是否可退选（后端计算）")
    @TableField(exist = false)
    private Boolean dropAllowed;

    /** 不可退选的具体原因；可退选时为 {@code null}，用于前端 tooltip 提示 */
    @Schema(description = "不可退选原因（可退选时为空）")
    @TableField(exist = false)
    private String dropBlockReason;

    /** 课程是否允许退选：0-否 1-是（取自 {@code course.selectable}，参与可退选判定） */
    @Schema(description = "课程是否允许退选：0-否 1-是")
    @TableField(exist = false)
    private Integer selectable;

    @Schema(description = "课程编号")
    @TableField(exist = false)
    private String courseCode;

    @Schema(description = "课程名称")
    @TableField(exist = false)
    private String courseName;

    @Schema(description = "学分")
    @TableField(exist = false)
    private BigDecimal credit;

    @Schema(description = "课程类型")
    @TableField(exist = false)
    private String courseType;

    @Schema(description = "教师姓名")
    @TableField(exist = false)
    private String teacherName;

    @Schema(description = "上课时间地点")
    @TableField(exist = false)
    private String scheduleText;

    /** 是否已提交该课程的评价（仅「已修完」课程有意义，用于操作列展示「去评价 / 已评价」） */
    @Schema(description = "是否已提交评价")
    @TableField(exist = false)
    private Boolean reviewed;

    @Schema(description = "学生姓名")
    @TableField(exist = false)
    private String studentName;

    @Schema(description = "学号")
    @TableField(exist = false)
    private String stuNo;

    @Schema(description = "行政班级")
    @TableField(exist = false)
    private String className;
}
