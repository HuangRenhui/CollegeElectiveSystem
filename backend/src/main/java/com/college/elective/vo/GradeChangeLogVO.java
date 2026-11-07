package com.college.elective.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 成绩更正记录展示对象。
 *
 * <p>在实体字段之外补充学号、姓名与班级，供教师端「更正记录」列表直接渲染。</p>
 */
@Data
@Schema(description = "成绩更正记录")
public class GradeChangeLogVO {

    @Schema(description = "记录ID")
    private Long id;

    @Schema(description = "成绩记录ID")
    private Long gradeId;

    @Schema(description = "变更类型：REVOKE-撤回更正 PUBLISH-更正后重新发布")
    private String changeType;

    @Schema(description = "变更前状态")
    private Integer beforeStatus;

    @Schema(description = "变更后状态")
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

    @Schema(description = "操作人登录账号")
    private String operatorName;

    @Schema(description = "操作时间")
    private LocalDateTime createTime;

    @Schema(description = "学号")
    private String stuNo;

    @Schema(description = "学生姓名")
    private String studentName;

    @Schema(description = "行政班级")
    private String className;
}
