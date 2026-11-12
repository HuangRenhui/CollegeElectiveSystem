package com.college.elective.service;

import com.college.elective.vo.LoginLockVO;

import java.util.List;

/**
 * 登录失败锁定服务（管理端）。
 *
 * <p>锁定状态只存在于 Redis 的失败计数 Key 中，不改数据库：
 * Key 过期即自动解锁，管理员的「解锁」等价于提前删除对应 Key。</p>
 */
public interface LoginLockService {

    /**
     * 列出当前仍未被清除的失败计数（含是否已达锁定阈值）。
     *
     * <p>数据来自失败计数索引（{@code RedisKeys.LOGIN_FAIL_INDEX}，由计数脚本同步登记），
     * 因此定位成本与 Redis 中的 Key 总量无关，正常情况下条目也只有几十个。</p>
     */
    List<LoginLockVO> listLocks();

    /**
     * 解除指定账号在所有来源 IP 上的登录锁定。
     *
     * @return 实际清除的 Key 数量，0 表示该账号当前未被锁定
     */
    int unlockAccount(String username);

    /**
     * 解除指定来源 IP 的登录锁定（含该 IP 下的账号维度计数，
     * 否则 IP 解锁后单个账号仍可能处于锁定状态）。
     *
     * @return 实际清除的 Key 数量
     */
    int unlockIp(String ip);

    /**
     * 清除全部登录失败计数。
     *
     * @return 实际清除的 Key 数量
     */
    int unlockAll();
}
