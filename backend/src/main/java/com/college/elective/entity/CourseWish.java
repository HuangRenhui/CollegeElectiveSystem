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

/**
 * 选课志愿（意愿快照）。
 *
 * <p><b>为什么单独成表而不复用 {@code course_selection}</b>：
 * 志愿是「学生想要什么」，选课记录是「系统给了什么」，两者生命周期不同——
 * 落选志愿必须保留下来用于复盘与解释（"你为什么没中"），
 * 而 {@code course_selection} 只承载最终结果。混在一张表里会互相污染。</p>
 *
 * <p>唯一键带 {@code round_no}：学生在 R2 重新填报同一门课时，
 * 两轮志愿必须并存，否则 R1 的意愿快照会被覆盖，抽签结果无法追溯。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("course_wish")
@Schema(description = "选课志愿")
public class CourseWish extends BaseEntity {

    @Schema(description = "主键ID")
    @TableId(type = IdType.AUTO)
    private Long id;

    @Schema(description = "学期ID")
    private Long semesterId;

    @Schema(description = "学生ID")
    private Long studentId;

    @Schema(description = "课程ID")
    private Long courseId;

    @Schema(description = "轮次：1-R1 2-R2")
    private Integer roundNo;

    @Schema(description = "志愿序，1 为最优先")
    private Integer priority;

    @Schema(description = "投入选课点数")
    private Integer points;

    @Schema(description = "是否接受调剂：0-否 1-是")
    private Integer acceptAdjust;

    // ---------------- 非数据库字段（列表展示） ----------------

    @Schema(description = "课程编号")
    @TableField(exist = false)
    private String courseCode;

    @Schema(description = "课程名称")
    @TableField(exist = false)
    private String courseName;

    @Schema(description = "课程类型")
    @TableField(exist = false)
    private String courseType;

    @Schema(description = "学分")
    @TableField(exist = false)
    private BigDecimal credit;

    @Schema(description = "授课教师")
    @TableField(exist = false)
    private String teacherName;

    @Schema(description = "上课时间地点")
    @TableField(exist = false)
    private String scheduleText;

    @Schema(description = "课程容量")
    @TableField(exist = false)
    private Integer maxCapacity;

    @Schema(description = "当前填报人数")
    @TableField(exist = false)
    private Integer wishCount;

    @Schema(description = "结构化排课（供前端本地判冲突）")
    @TableField(exist = false)
    private java.util.List<CourseSchedule> schedules;
}
