package com.college.elective.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 课程维度的填报统计（行内热度、最低开课人数判断共用）。
 */
@Data
@Schema(description = "课程填报统计")
public class CourseWishCountVO {

    @Schema(description = "课程ID")
    private Long courseId;

    @Schema(description = "填报人数")
    private Integer wishCount;

    @Schema(description = "课程容量")
    private Integer capacity;

    @Schema(description = "课程类型")
    private String courseType;
}
