package com.college.elective.vo;

import com.college.elective.entity.LotteryBatch;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 抽签批次报告（管理端）。
 */
@Data
@Schema(description = "抽签报告")
public class LotteryReportVO {

    @Schema(description = "批次信息")
    private LotteryBatch batch;

    @Schema(description = "零中签学生数（需人工补选兜底）")
    private Integer zeroHitStudents;

    @Schema(description = "剩余名额口径：DRAW_SNAPSHOT-按抽签时快照 CURRENT-按当前选课（无快照的旧批次）")
    private String seatBasis;

    @Schema(description = "是否留存抽签输入快照")
    private Boolean snapshotAvailable;

    @Schema(description = "输入快照 SHA-256（完整性校验）")
    private String snapshotHash;

    @Schema(description = "输入快照原文字节数")
    private Integer snapshotSize;

    @Schema(description = "课程维度统计")
    private List<CourseStat> courses = new ArrayList<>();

    @Data
    @Schema(description = "课程维度统计")
    public static class CourseStat {
        private Long courseId;
        private String courseName;
        private String courseType;
        private Integer capacity;
        private Integer wishCount;
        private Integer hitCount;
        private Integer adjustCount;
        private Integer remainingSeat;
    }
}
