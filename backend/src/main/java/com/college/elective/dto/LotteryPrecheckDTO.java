package com.college.elective.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 提交前批量资格复核请求。
 *
 * <p>为什么必须有这一层：前端为了「点一下立即反馈」会本地复算冲突，
 * 但本地数据可能过期（别人刚占掉名额、教务刚改排课）。
 * 提交前用服务端快照复核一次，才能避免「页面显示可选、抽签时被跳过」的黑箱感。</p>
 */
@Data
@Schema(description = "志愿提交前复核请求")
public class LotteryPrecheckDTO {

    @Schema(description = "轮次：1-R1 2-R2")
    private Integer roundNo;

    @Schema(description = "草稿志愿（只用于复核，不落库）")
    private List<LotteryWishSubmitDTO.WishItem> draftWishes;
}
