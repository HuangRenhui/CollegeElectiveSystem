package com.college.elective.service.impl;

import com.college.elective.common.BusinessException;
import com.college.elective.common.Constants;
import com.college.elective.common.RedisKeys;
import com.college.elective.common.RedisValueUtils;
import com.college.elective.common.ResultCode;
import com.college.elective.service.LoginLockService;
import com.college.elective.vo.LoginLockVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 登录失败锁定服务实现。
 *
 * <p>失败计数由 {@code SysUserServiceImpl} 与 {@code record_login_fail.lua} 维护：
 * <ul>
 *   <li>{@code elective:auth:fail:account:{username}:{ip}}：账号 + 来源 IP 维度（阈值 5）</li>
 *   <li>{@code elective:auth:fail:ip:{ip}}：来源 IP 跨账号累计（阈值 30）</li>
 * </ul>
 * 两类 Key 都在首次失败时设置 15 分钟 TTL，因此「解锁」就是提前删除 Key。</p>
 *
 * <p><b>为什么不再用 SCAN 去找这些 Key</b>：{@code SCAN + MATCH} 的扫描量只取决于
 * keyspace 总大小，与命中多少无关——库里有几百万个令牌键时，即使只存在 30 条失败计数，
 * 也要把所有键扫一遍；而「扫到 N 条就停」的上限会让批量解封只删掉一部分却返回成功。
 * 现在改为读取由脚本在计数时同步登记的索引
 * {@link RedisKeys#LOGIN_FAIL_INDEX}（ZSET，score 为到期时刻），
 * 定位成本与 keyspace 大小无关，且不会出现重复或漏读。</p>
 *
 * <p><b>升级说明</b>：索引随本次改动开始写入。上线前已存在、且尚未过期的失败计数
 * 不会出现在索引中，最多 15 分钟（一个锁定窗口）后自然过期消失；
 * 这个窗口内的旧记录无法通过管理端列出，但不影响新的计数与解锁逻辑。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginLockServiceImpl implements LoginLockService {

    private static final String TYPE_ACCOUNT = "ACCOUNT";
    private static final String TYPE_IP = "IP";

    /**
     * 列表单次读取上限。
     *
     * <p>这里限制的只是「返回给前端的条数」，不参与索引查找——
     * 索引本身只包含有效条目，正常只有几十个，此上限仅防止索引被异常写入后撑爆响应体。</p>
     */
    private static final int MAX_LIST_ENTRIES = 5000;

    /**
     * 批量删除的批大小。
     *
     * <p>一次 {@code DEL} 塞入数千个 Key 会在 Redis 上形成一条较大的命令，
     * 期间阻塞其它请求；分批后每条命令的处理时间可控。</p>
     */
    private static final int DELETE_BATCH = 200;

    /**
     * 批量清空的最大轮次（每轮 {@link #DELETE_BATCH} 条）。
     *
     * <p>清空是「读一批—删一批—索引随之收缩」的循环，正常情况下几轮就结束。
     * 加这个上限是为了防止异常场景（例如清空过程中仍有新登录失败不断写入索引）
     * 让循环无法收敛、把管理端请求挂死。</p>
     */
    private static final int MAX_DRAIN_ROUNDS = 1000;

    /** 账号（学号/工号）：不允许通配符进入 Key，否则一次请求可能批量清空计数 */
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9_.@-]{1,50}$");
    /** 来源 IP：兼容 IPv4 与 IPv6，同样禁止通配符 */
    private static final Pattern IP_PATTERN = Pattern.compile("^[0-9a-fA-F:.]{3,45}$");

    private final StringRedisTemplate stringRedisTemplate;

    @Override
    public List<LoginLockVO> listLocks() {
        long now = System.currentTimeMillis();
        purgeExpired(now);

        // 一次取出全部有效条目（member=计数键，score=到期时刻毫秒）
        Set<ZSetOperations.TypedTuple<String>> tuples = stringRedisTemplate.opsForZSet()
            .rangeByScoreWithScores(RedisKeys.LOGIN_FAIL_INDEX, now, Double.POSITIVE_INFINITY,
                0, MAX_LIST_ENTRIES);
        if (tuples == null || tuples.isEmpty()) {
            return new ArrayList<>();
        }
        if (tuples.size() >= MAX_LIST_ENTRIES) {
            log.warn("[登录锁定] 索引条目达到读取上限 {}，结果已截断", MAX_LIST_ENTRIES);
        }

        List<String> keys = new ArrayList<>(tuples.size());
        List<Long> expireAts = new ArrayList<>(tuples.size());
        for (ZSetOperations.TypedTuple<String> tuple : tuples) {
            String key = tuple.getValue();
            if (key == null) {
                continue;
            }
            keys.add(key);
            // score 缺失理论上不会发生（由脚本保证），兜底按「立即过期」处理
            expireAts.add(tuple.getScore() == null ? now : tuple.getScore().longValue());
        }

        // 一次 MGET 取回全部计数。
        // 原实现是「每个 Key 一次 GET + 一次 TTL」，N 条记录就是 2N 次往返；
        // 现在剩余时间直接来自索引 score，往返次数与记录数无关。
        List<String> rawCounts = stringRedisTemplate.opsForValue().multiGet(keys);

        List<LoginLockVO> list = new ArrayList<>(keys.size());
        List<String> staleKeys = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) {
            String key = keys.get(i);
            String raw = rawCounts == null || i >= rawCounts.size() ? null : rawCounts.get(i);
            if (raw == null) {
                // 索引里有、但计数键已经不在了：属于残留索引（例如 Key 被手工删除）
                staleKeys.add(key);
                continue;
            }
            long remainMillis = Math.max(expireAts.get(i) - now, 0L);
            list.add(buildVO(key, RedisValueUtils.parseInt(raw), remainMillis / 1000));
        }
        if (!staleKeys.isEmpty()) {
            // 顺手摘掉残留索引，避免列表中出现「计数为空」的幽灵记录
            stringRedisTemplate.opsForZSet().remove(RedisKeys.LOGIN_FAIL_INDEX, staleKeys.toArray());
            log.debug("[登录锁定] 清理残留索引 {} 条", staleKeys.size());
        }

        // 已锁定的排前面，剩余时间长（更紧急）的再排前面，便于管理员优先处理
        list.sort(Comparator
            .comparing(LoginLockVO::getLocked, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(LoginLockVO::getRemainSeconds, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(LoginLockVO::getType));
        return list;
    }

    @Override
    public int unlockAccount(String username) {
        String name = username == null ? "" : username.trim();
        BusinessException.throwIf(!USERNAME_PATTERN.matcher(name).matches(),
            ResultCode.PARAM_ERROR, "账号格式不正确");

        // 前缀带结尾冒号：否则 "zhang" 会误伤 "zhangsan" 的计数
        String prefix = RedisKeys.LOGIN_FAIL_ACCOUNT + name + ":";
        List<String> targets = new ArrayList<>();
        for (String key : allIndexMembers()) {
            if (key.startsWith(prefix)) {
                targets.add(key);
            }
        }

        int removed = deleteAndUnindex(targets);
        log.info("[登录锁定] 按账号解锁 username={}, 清除={}", name, removed);
        return removed;
    }

    @Override
    public int unlockIp(String ip) {
        String value = ip == null ? "" : ip.trim();
        BusinessException.throwIf(!IP_PATTERN.matcher(value).matches(),
            ResultCode.PARAM_ERROR, "IP 格式不正确");

        String ipKey = RedisKeys.LOGIN_FAIL_IP + value;
        // 账号维度键以 ":来源IP" 结尾，用冒号分隔可避免 "1.2.3.4" 误匹配 "11.2.3.4"
        String suffix = ":" + value;

        Set<String> targets = new LinkedHashSet<>();
        targets.add(ipKey);
        // 同时清掉该 IP 下的账号维度计数：否则 IP 解锁后，
        // 这个 IP 再用某个已累计 5 次失败的账号登录，仍会被账号维度拦住
        for (String key : allIndexMembers()) {
            if (key.equals(ipKey) || key.endsWith(suffix)) {
                targets.add(key);
            }
        }

        int removed = deleteAndUnindex(targets);
        log.info("[登录锁定] 按 IP 解锁 ip={}, 清除={}", value, removed);
        return removed;
    }

    @Override
    public int unlockAll() {
        int removed = 0;
        int rounds = 0;
        // 「读一批 → 删一批」循环，直到索引为空。
        // 不能像原实现那样「扫到上限就 break」：那会让批量解封实际只清了一部分，
        // 接口却返回「已清除全部」，管理员据此认为已解封，用户仍被锁。
        while (rounds < MAX_DRAIN_ROUNDS) {
            Set<String> batch = stringRedisTemplate.opsForZSet()
                .range(RedisKeys.LOGIN_FAIL_INDEX, 0, DELETE_BATCH - 1);
            if (batch == null || batch.isEmpty()) {
                break;
            }
            removed += deleteAndUnindex(batch);
            // 只有真正处理过一批才计轮次，否则「索引已空」也会被算作耗尽轮次
            rounds++;
            if (batch.size() < DELETE_BATCH) {
                break;
            }
        }
        if (rounds >= MAX_DRAIN_ROUNDS) {
            log.warn("[登录锁定] 清空达到最大轮次 {}，可能仍有残留（有并发登录在持续写入）", MAX_DRAIN_ROUNDS);
        }

        // 索引本身也一并清掉：可能残留指向已过期 Key 的成员
        stringRedisTemplate.delete(RedisKeys.LOGIN_FAIL_INDEX);
        log.warn("[登录锁定] 清除全部失败计数，共 {} 条", removed);
        return removed;
    }

    /**
     * 读取索引中的全部成员（不受 {@link #MAX_LIST_ENTRIES} 限制，供解锁使用）。
     */
    private Set<String> allIndexMembers() {
        Set<String> members = stringRedisTemplate.opsForZSet().range(RedisKeys.LOGIN_FAIL_INDEX, 0, -1);
        return members == null ? new LinkedHashSet<>() : members;
    }

    /**
     * 清理索引中已过期的成员（score 小于等于当前时刻）。
     *
     * <p>脚本在开启新窗口时也会清理，但若一段时间没有新的登录失败，
     * 过期成员就会一直滞留；管理端读取前再清一次，保证列表精确。</p>
     */
    private void purgeExpired(long now) {
        Long removed = stringRedisTemplate.opsForZSet()
            .removeRangeByScore(RedisKeys.LOGIN_FAIL_INDEX, Double.NEGATIVE_INFINITY, now);
        if (removed != null && removed > 0) {
            log.debug("[登录锁定] 清理过期索引 {} 条", removed);
        }
    }

    /**
     * 按计数键的命名反推维度与主体，组装一条展示记录。
     *
     * @param key           计数键全名
     * @param failCount     已累计失败次数，可能为 {@code null}（脏值按 0 处理）
     * @param remainSeconds 剩余锁定秒数
     */
    private LoginLockVO buildVO(String key, Integer failCount, long remainSeconds) {
        LoginLockVO vo = new LoginLockVO();
        vo.setFailCount(failCount == null ? 0 : failCount);
        vo.setRemainSeconds(Math.max(remainSeconds, 0L));

        if (key.startsWith(RedisKeys.LOGIN_FAIL_ACCOUNT)) {
            // Key 形如 ...:account:{username}:{ip}。username 不含冒号，IPv6 含冒号，
            // 因此必须按「第一个冒号」拆分，否则 IPv6 场景会把 IP 截断
            String rest = key.substring(RedisKeys.LOGIN_FAIL_ACCOUNT.length());
            int sep = rest.indexOf(':');
            vo.setType(TYPE_ACCOUNT);
            vo.setUsername(sep > 0 ? rest.substring(0, sep) : rest);
            vo.setIp(sep > 0 ? rest.substring(sep + 1) : "-");
            vo.setThreshold(Constants.MAX_LOGIN_FAIL);
        } else {
            vo.setType(TYPE_IP);
            vo.setIp(key.substring(RedisKeys.LOGIN_FAIL_IP.length()));
            vo.setThreshold(Constants.MAX_LOGIN_FAIL_PER_IP);
        }

        vo.setLocked(vo.getFailCount() >= vo.getThreshold());
        return vo;
    }

    /**
     * 删除计数键并从索引中摘除。
     *
     * <p>两个动作必须成对：只删键不摘索引会留下幽灵记录，
     * 只摘索引不删键则用户仍处于锁定状态。分批执行以控制单条命令的体积。</p>
     *
     * @param keys 待处理的计数键
     * @return 实际删除的键数量（已过期或不存在的键不计入）
     */
    private int deleteAndUnindex(Collection<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return 0;
        }
        List<String> all = new ArrayList<>(keys);
        int removed = 0;
        for (int from = 0; from < all.size(); from += DELETE_BATCH) {
            List<String> batch = all.subList(from, Math.min(from + DELETE_BATCH, all.size()));
            Long count = stringRedisTemplate.delete(batch);
            removed += count == null ? 0 : count.intValue();
            stringRedisTemplate.opsForZSet().remove(RedisKeys.LOGIN_FAIL_INDEX, batch.toArray());
        }
        return removed;
    }
}
