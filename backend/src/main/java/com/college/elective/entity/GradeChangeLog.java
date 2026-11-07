package com.college.elective.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.college.elective.common.BaseEntity;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;

/**
 * 成绩更正记录实体。
 *
 * <p><b>为什么单独建表</b>：成绩更正会直接覆盖 {@code course_grade} 的分数，
 * 若不留痕，事后无法回答「改前是多少、谁改的、为什么改」。本表保存每次
 * 撤回更正与重新发布的改前/改后快照。</p>
 *
 * <p>与 {@code course_grade} 是一对多：一条成绩可以经历多次更正，
 * 因此不能用 {@code grade_id} 做唯一约束。</p>
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("grade_change_log")
@Schema(description = "成绩更正记录")
public class GradeChangeLog extends BaseEntity {

    @Schema(description = "主键ID")
    @TableId(type = IdType.AUTO)
    private Long id;

    @Schema(description = "成绩记录ID")
    private Long gradeId;

    @Schema(description = "选课记录ID")
    private Long selectionId;

    @Schema(description = "学生ID")
    private Long studentId;

    @Schema(description = "课程ID")
    private Long courseId;

    @Schema(description = "学期ID")
    private Long semesterId;

    @Schema(description = "变更类型：REVOKE-撤回更正 PUBLISH-更正后重新发布")
    private String changeType;

    @Schema(description = "变更前成绩状态：0-草稿 1-已发布 2-已归档")
    private Integer beforeStatus;

    @Schema(description = "变更后成绩状态")
    private Integer afterStatus;

    @Schema(description = "变更前平时成绩")
    private BigDecimal beforeUsualScore;

    @Schema(description = "变更后平时成绩")
    private BigDecimal afterUsualScore;

    @Schema(description = "变更前期末成绩")
    private BigDecimal beforeExamScore;

    @Schema(description = "变更后期末成绩")
    private BigDecimal afterExamScore;

    @Schema(description = "变更前总评成绩")
    private BigDecimal beforeTotalScore;

    @Schema(description = "变更后总评成绩")
    private BigDecimal afterTotalScore;

    @Schema(description = "更正原因")
    private String reason;

    @Schema(description = "操作人（sys_user.id）")
    private Long operatorId;

    @Schema(description = "操作人登录账号")
    private String operatorName;
}
