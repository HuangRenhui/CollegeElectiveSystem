package com.college.elective.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 填报热度（行内热度 + 中性聚合公告共用）。
 *
 * <p><b>刻意不给的东西</b>：课程排名、中签率、百分比概率、以及任何「建议避开」类文案。
 * 热度榜单的实时性越强，越会引导学生集体避开同一批课程，
 * 下一秒数据就失真，还把冷门课推到「不达开课人数」。</p>
 */
@Data
@Schema(description = "填报热度")
public class LotteryHotVO {

    @Schema(description = "快照时间（滞后于实时值）")
    private LocalDateTime updatedAt;

    @Schema(description = "志愿填报截止时间")
    private LocalDateTime deadline;

    @Schema(description = "聚合统计（不点名课程）")
    private Summary summary = new Summary();

    @Schema(description = "课程行内热度")
    private List<CourseHot> courses = new ArrayList<>();

    @Data
    @Schema(description = "聚合统计")
    public static class Summary {
        private Integer low = 0;
        private Integer medium = 0;
        private Integer high = 0;
        private Integer extreme = 0;
        private Integer totalWishCount = 0;
        private Integer newWishLastHour = 0;
    }

    @Data
    @Schema(description = "课程热度")
    public static class CourseHot {
        private Long courseId;
        private Integer capacity;
        private Integer wishCount;
        private String level;
        private Double ratio;
    }
}
