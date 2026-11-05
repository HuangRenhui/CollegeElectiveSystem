package com.college.elective.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 提交前批量复核结果。
 */
@Data
@Schema(description = "志愿提交前复核结果")
public class LotteryPrecheckVO {

    @Schema(description = "逐门课程的硬/软约束")
    private List<LotteryCourseVO> courses = new ArrayList<>();

    @Schema(description = "草稿志愿合计学分")
    private BigDecimal creditSum = BigDecimal.ZERO;

    @Schema(description = "本学期学分上限")
    private BigDecimal creditLimit = BigDecimal.ZERO;
}
