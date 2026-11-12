package com.college.elective.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 学生本学期的选课学分额度。
 *
 * <p>学分上限可以是「学生个人设置」或「系统默认」，前端需要知道最终生效值
 * 才能在选课页展示「已选 X / 上限 Y」，否则学生只能等到提交选课被拒才知道超限。</p>
 */
@Data
@Schema(description = "学生选课学分额度")
public class SelectionQuotaVO {

    @Schema(description = "本次生效的学分上限（个人设置优先，未设置取系统默认）")
    private BigDecimal creditLimit;

    @Schema(description = "上限是否来自学生个人设置")
    private Boolean personalLimit;

    @Schema(description = "本学期已选学分")
    private BigDecimal selectedCredit;

    @Schema(description = "当前学期ID")
    private Long semesterId;

    @Schema(description = "当前学期名称")
    private String semesterName;
}
