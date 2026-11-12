package com.college.elective.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 选课通道状态。
 *
 * <p><b>为什么不是单纯的 on/off</b>：学生最终能否提交选课，取决于四个条件的交集——
 * Redis 动态开关、配置开关 {@code elective.selection.enabled}、当前学期状态
 * {@code status = 1}、以及学期配置的选课时间窗口。
 * 管理端只展示 Redis 开关时，会出现「管理端显示已开启、学生端显示通道关闭」的矛盾。
 * 本 VO 把四个条件全部暴露出来，并给出统一的 {@link #open} 与不可用原因。</p>
 */
@Data
@Schema(description = "选课通道状态")
public class SelectionSwitchVO {

    @Schema(description = "Redis 动态开关：管理员可提前开启，开启不代表学生一定能选")
    private Boolean switchOn;

    @Schema(description = "服务端配置开关 elective.selection.enabled")
    private Boolean configEnabled;

    @Schema(description = "当前学期名称")
    private String semesterName;

    @Schema(description = "当前学期状态：0-未开始 1-选课中 2-进行中 3-已结束")
    private Integer semesterStatus;

    @Schema(description = "当前时间是否处于学期配置的选课时间窗口内")
    private Boolean inPeriod;

    @Schema(description = "学生当前是否真的能提交选课（四个条件同时满足）")
    private Boolean open;

    @Schema(description = "不可选课的原因，open=true 时为空")
    private String closeReason;
}
