package com.college.elective.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 批量提交志愿的请求体。
 *
 * <p>采用「整批覆盖 + 幂等 upsert」而不是逐条增删：
 * 填报期学生会在多个志愿之间反复调整顺序，逐条接口会产生大量中间态，
 * 整批提交一次落库，语义与前端交互天然一致。</p>
 */
@Data
@Schema(description = "志愿提交请求")
public class LotteryWishSubmitDTO {

    @Schema(description = "轮次：1-R1 2-R2；不传则由当前阶段推断")
    private Integer roundNo;

    @Schema(description = "志愿列表")
    private List<WishItem> wishes;

    @Data
    @Schema(description = "单个志愿")
    public static class WishItem {

        @Schema(description = "课程ID")
        private Long courseId;

        @Schema(description = "志愿序，1 为最优先")
        private Integer priority;

        @Schema(description = "投入点数，0 ~ 额度上限")
        private Integer points;

        @Schema(description = "是否接受调剂；强制调剂模式下由服务端强制置 1")
        private Boolean acceptAdjust;
    }
}
