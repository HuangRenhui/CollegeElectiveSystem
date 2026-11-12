package com.college.elective.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * Excel 批量导入结果。
 *
 * <p>逐行入库、逐行回报：一行失败不影响其它行，管理员按「行号 + 原因」改完再传。</p>
 */
@Data
@Schema(description = "Excel 导入结果")
public class ImportResultVO {

    @Schema(description = "有效数据行数")
    private int total;

    @Schema(description = "成功导入行数")
    private int success;

    @Schema(description = "失败行数")
    private int failed;

    @Schema(description = "失败明细")
    private List<Failure> errors = new ArrayList<>();

    public void markSuccess() {
        this.success++;
    }

    public void markFailure(int rowNum, String reason) {
        this.failed++;
        this.errors.add(new Failure(rowNum, reason));
    }

    @Data
    @Schema(description = "单行失败明细")
    public static class Failure {

        @Schema(description = "Excel 中的行号（含表头，从 1 开始）")
        private Integer rowNum;

        @Schema(description = "失败原因")
        private String reason;

        public Failure(Integer rowNum, String reason) {
            this.rowNum = rowNum;
            this.reason = reason;
        }
    }
}
