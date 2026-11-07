package com.college.elective.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 批量操作结果。
 *
 * <p>批量接口不做整体回滚：单条失败（如课程已有人选、教师还有授课）不应该
 * 让整批操作白做。因此统一返回「成功数 + 失败明细」，由前端提示管理员。</p>
 */
@Data
@Schema(description = "批量操作结果")
public class BatchResultVO {

    @Schema(description = "提交总数")
    private int total;

    @Schema(description = "成功数")
    private int success;

    @Schema(description = "失败数")
    private int failed;

    @Schema(description = "失败明细")
    private List<Failure> failures = new ArrayList<>();

    public void markSuccess() {
        this.success++;
    }

    public void markFailure(Long id, String label, String reason) {
        this.failed++;
        this.failures.add(new Failure(id, label, reason));
    }

    /**
     * 生成与执行结果一致的提示语。
     *
     * <p><b>为什么不能由控制器写死「批量删除完成」</b>：批量接口逐条执行，
     * 全部失败时同样会返回 200 + 结果对象，若提示语固定为「完成」，
     * 管理员会看到「完成」却一条也没成功，与失败明细自相矛盾。</p>
     *
     * @param action 动作名，如「批量删除」「批量公开」
     * @return 全成功 / 部分成功 / 全失败三种文案
     */
    public String summary(String action) {
        if (failed == 0) {
            return action + "完成：成功 " + success + " 条";
        }
        if (success == 0) {
            return action + "失败：0 条成功，" + failed + " 条失败，请查看失败明细";
        }
        return action + "部分完成：成功 " + success + " 条，失败 " + failed + " 条";
    }

    @Data
    @Schema(description = "单条失败明细")
    public static class Failure {

        @Schema(description = "主键 ID")
        private Long id;

        @Schema(description = "名称，便于管理员定位（取不到时为空）")
        private String label;

        @Schema(description = "失败原因")
        private String reason;

        public Failure(Long id, String label, String reason) {
            this.id = id;
            this.label = label;
            this.reason = reason;
        }
    }
}
