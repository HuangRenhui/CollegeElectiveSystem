package com.college.elective.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * Excel 导出的筛选条件。
 *
 * <p>与列表页的查询参数保持同名，前端把当前筛选对象直接传给导出接口即可，
 * 不必为「导出」再定义一套参数名，避免两边口径漂移。</p>
 *
 * <p><b>生效范围</b>：仅在未勾选记录（即导出范围不是「选中」）时用于过滤；
 * 传了 {@code ids} 时以选中记录为准，筛选条件不参与。</p>
 *
 * <p>不同模块只使用自己关心的字段，其余字段忽略：</p>
 * <ul>
 *   <li>课程：courseName / courseCode / semesterId / deptId / courseType / status</li>
 *   <li>学生：keyword / deptId / majorId / gradeYear</li>
 *   <li>教师：keyword / deptId / title</li>
 *   <li>院系：keyword</li>
 *   <li>专业：keyword / deptId</li>
 *   <li>教室：keyword</li>
 * </ul>
 */
@Data
@Schema(description = "导出筛选条件（未勾选记录时生效）")
public class ExcelExportQuery {

    @Schema(description = "通用关键字：学生匹配学号/姓名/班级，教师匹配工号/姓名，院系与专业匹配编码/名称，教室匹配编号/楼栋")
    private String keyword;

    @Schema(description = "课程名称（模糊）")
    private String courseName;

    @Schema(description = "课程编号（模糊）")
    private String courseCode;

    @Schema(description = "学期ID")
    private Long semesterId;

    @Schema(description = "院系ID")
    private Long deptId;

    @Schema(description = "专业ID")
    private Long majorId;

    @Schema(description = "年级")
    private Integer gradeYear;

    @Schema(description = "课程类型：REQUIRED/ELECTIVE/PUBLIC")
    private String courseType;

    @Schema(description = "状态：课程 0-下架 1-正常 2-已结课")
    private Integer status;

    @Schema(description = "教师职称")
    private String title;

    /**
     * 是否至少设置了一个筛选条件。
     *
     * <p>用于区分「导出当前筛选结果」与「导出全部」：全为空即全量导出，
     * 也用于导出文件名与日志，便于事后确认这份文件的范围。</p>
     */
    public boolean hasAnyFilter() {
        return hasText(keyword) || hasText(courseName) || hasText(courseCode)
                || semesterId != null || deptId != null || majorId != null
                || gradeYear != null || hasText(courseType) || status != null
                || hasText(title);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
