package com.college.elective.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 志愿填报页的课程行。
 *
 * <p>相比普通课程列表，这里多了三样东西，缺一不可：</p>
 * <ol>
 *   <li><b>结构化 {@code schedules}</b>：只有文本时前端无法本地判冲突，
 *       「选了 A 再点 B 立即提示撞课」就做不出来；</li>
 *   <li><b>硬约束原因（码 + 文本）</b>：码给前端置灰，文本给 tooltip；</li>
 *   <li><b>软约束提示</b>：与「还没中签的志愿」冲突只提示、不阻断——
 *       否则会主动扼杀「A 不中落 B」，而这正是志愿制的核心价值。</li>
 * </ol>
 */
@Data
@Schema(description = "志愿填报课程")
public class LotteryCourseVO {

    @Schema(description = "课程ID")
    private Long id;

    @Schema(description = "课程编号")
    private String courseCode;

    @Schema(description = "课程名称")
    private String courseName;

    @Schema(description = "课程类型")
    private String courseType;

    @Schema(description = "学分")
    private BigDecimal credit;

    @Schema(description = "学时")
    private Integer hours;

    @Schema(description = "考核方式")
    private String examType;

    @Schema(description = "授课教师")
    private String teacherName;

    @Schema(description = "开课院系ID")
    private Long deptId;

    @Schema(description = "开课院系")
    private String deptName;

    @Schema(description = "课程容量（静态名额，不随填报递减）")
    private Integer capacity;

    @Schema(description = "当前填报人数")
    private Integer candidateCount;

    @Schema(description = "剩余名额（已选人数口径）")
    private Integer remainingSeat;

    @Schema(description = "热度分档：LOW/MEDIUM/HIGH/EXTREME/UNKNOWN")
    private String hotLevel;

    @Schema(description = "竞争比（仅展示分档与整数人数，不承诺精确概率）")
    private Double hotRatio;

    @Schema(description = "上课时间地点文本")
    private String scheduleText;

    @Schema(description = "结构化排课（供前端本地判冲突）")
    private List<SlotVO> schedules = new ArrayList<>();

    @Schema(description = "是否可填（硬约束全部通过）")
    private Boolean eligible = Boolean.TRUE;

    @Schema(description = "硬约束阻断原因")
    private List<Reason> blockReasons = new ArrayList<>();

    @Schema(description = "软约束提示（不阻断提交）")
    private List<Reason> softWarnings = new ArrayList<>();

    @Schema(description = "我是否已填报该课程")
    private Boolean wished = Boolean.FALSE;

    @Schema(description = "我已填报时：志愿序")
    private Integer wishPriority;

    @Schema(description = "我已填报时：投入点数")
    private Integer wishPoints;

    @Data
    @Schema(description = "约束原因（码给逻辑，文本给提示）")
    public static class Reason {
        private String code;
        private String text;
        private Long refCourseId;
        private String refCourseName;

        public Reason() {
        }

        public Reason(String code, String text) {
            this.code = code;
            this.text = text;
        }

        public Reason(String code, String text, Long refCourseId, String refCourseName) {
            this.code = code;
            this.text = text;
            this.refCourseId = refCourseId;
            this.refCourseName = refCourseName;
        }
    }

    @Data
    @Schema(description = "排课时段")
    public static class SlotVO {
        private Integer dayOfWeek;
        private Integer startSection;
        private Integer endSection;
        private Integer startWeek;
        private Integer endWeek;
        private String weekType;
    }
}
