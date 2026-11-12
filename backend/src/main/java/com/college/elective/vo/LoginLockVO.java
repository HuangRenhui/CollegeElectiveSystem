package com.college.elective.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 登录失败锁定记录。
 *
 * <p>数据来源是 Redis 里的失败计数 Key（见 {@code RedisKeys.LOGIN_FAIL_ACCOUNT} /
 * {@code LOGIN_FAIL_IP}），不是数据库表：Key 过期即自动解锁，管理员也可以手工清除。
 * 记录清单由索引 {@code RedisKeys.LOGIN_FAIL_INDEX} 提供，剩余时间取自该索引的 score。</p>
 */
@Data
@Schema(description = "登录失败锁定记录")
public class LoginLockVO {

    @Schema(description = "维度：ACCOUNT-账号+来源IP，IP-来源IP（跨账号累计）")
    private String type;

    @Schema(description = "账号（IP 维度时为空）")
    private String username;

    @Schema(description = "来源IP")
    private String ip;

    @Schema(description = "累计失败次数")
    private Integer failCount;

    @Schema(description = "该维度的锁定阈值")
    private Integer threshold;

    @Schema(description = "剩余锁定秒数，0 表示即将过期")
    private Long remainSeconds;

    @Schema(description = "是否已达到锁定阈值")
    private Boolean locked;
}
