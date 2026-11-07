package com.college.elective.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 单生成绩更正请求参数。
 */
@Data
@Schema(description = "成绩更正参数")
public class GradeRevokeDTO {

    @Schema(description = "更正原因（必填，记入更正记录）")
    @NotBlank(message = "请填写更正原因")
    @Size(max = 200, message = "更正原因不能超过 200 字")
    private String reason;
}
