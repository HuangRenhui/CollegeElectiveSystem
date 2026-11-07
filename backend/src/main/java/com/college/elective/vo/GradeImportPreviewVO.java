package com.college.elective.vo;

import com.college.elective.entity.CourseGrade;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 成绩 Excel 导入的解析结果（仅预览，不落库）。
 *
 * <p>教师把导出的成绩单线下改完后上传，后端只负责「解析 + 校验 + 与当前名单比对」，
 * 返回可直接写回页面的行数据；是否入库仍由页面上的「保存草稿」决定，
 * 避免一次误传的文件直接覆盖线上成绩。</p>
 */
@Data
@Schema(description = "成绩导入预览结果")
public class GradeImportPreviewVO {

    @Schema(description = "成功匹配并解析出的行数")
    private int matched;

    @Schema(description = "学号匹配但两项成绩均为空、被跳过的行数")
    private int skipped;

    @Schema(description = "上传文件名")
    private String fileName;

    @Schema(description = "解析出的成绩行，前端按学号合并到录入单")
    private List<CourseGrade> rows = new ArrayList<>();

    @Schema(description = "失败原因，最多返回前若干条")
    private List<String> errors = new ArrayList<>();
}
