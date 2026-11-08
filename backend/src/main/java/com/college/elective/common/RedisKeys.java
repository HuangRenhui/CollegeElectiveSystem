package com.college.elective.common;

/**
 * Redis Key 统一定义，避免散落在业务代码中造成冲突。
 *
 * <p>命名规范：{@code elective:{模块}:{业务}:{标识}}</p>
 */
public final class RedisKeys {

    private RedisKeys() {
    }

    public static final String PREFIX = "elective:";

    // ---------------------------- 认证 ----------------------------
    /** 登录令牌：elective:auth:token:{userId} -> token */
    public static final String AUTH_TOKEN = PREFIX + "auth:token:";
    /** 登录用户信息缓存：elective:auth:user:{userId} */
    public static final String AUTH_USER = PREFIX + "auth:user:";
    /**
     * 账号维度登录失败次数：elective:auth:fail:account:{username}:{ip}
     *
     * <p><b>为什么带 IP</b>：若只按 username 计数，任何人只要连错 5 次密码
     * 就能把任意已知账号（包括管理员）锁死 15 分钟，等同于一个免费的拒绝服务入口。
     * 带上来源 IP 后，攻击者只能锁住「自己这条来源」，无法影响其它人正常登录。</p>
     */
    public static final String LOGIN_FAIL_ACCOUNT = PREFIX + "auth:fail:account:";
    /**
     * 来源 IP 维度登录失败总次数：elective:auth:fail:ip:{ip}
     *
     * <p>用于识别「同一来源撞库多个账号」：单个账号的失败次数可能一直低于阈值，
     * 但累计失败数会快速堆积。</p>
     */
    public static final String LOGIN_FAIL_IP = PREFIX + "auth:fail:ip:";
    /**
     * 失败计数索引：ZSET，member 为各失败计数键的完整名字，score 为到期时刻（epoch 毫秒）。
     *
     * <p><b>为什么需要它</b>：管理端要「列出 / 解除」锁定，就必须知道当前有哪些失败计数键。
     * 若用 {@code SCAN + MATCH} 去找，有两个绕不开的问题：</p>
     * <ul>
     *   <li>扫描量只取决于 keyspace 总大小，与命中多少无关——库里有几百万个令牌键时，
     *       即使只有 30 条失败计数，也要把所有键扫一遍；</li>
     *   <li>SCAN 不保证去重、也不保证一致快照，配合「扫到 N 条就停」的上限，
     *       会导致「批量解封」实际只解封了一部分，接口却返回成功。</li>
     * </ul>
     *
     * <p>索引由 {@code record_login_fail.lua} 在计数的同一次原子操作中登记，
     * 因此不会出现「计数写成功、索引漏写」的中间态。
     * 过期成员在开启新窗口时顺带清理，管理端读取前也会再清一次。</p>
     */
    public static final String LOGIN_FAIL_INDEX = PREFIX + "auth:fail:index";

    // ---------------------------- 课程缓存 ----------------------------
    /** 课程详情：elective:course:info:{courseId} */
    public static final String COURSE_INFO = PREFIX + "course:info:";
    /**
     * 选课总开关：elective:selection:switch
     *
     * <p>管理员可在运行时切换；约定值 {@code off} 表示关闭，其余（含 key 不存在）视为开启。
     * 用它统一控制「志愿填报」通道是否开放。</p>
     */
    public static final String SELECTION_SWITCH = PREFIX + "selection:switch";
    /** 课程列表缓存（按学期） */
    public static final String COURSE_LIST = PREFIX + "course:list:";
    /** 公告列表缓存 */
    public static final String NOTICE_LIST = PREFIX + "notice:list:";

    /**
     * 公告置顶互斥锁：elective:notice:top:lock
     *
     * <p>业务约束：同一角色可见的置顶公告最多 1 条（ALL 与 STUDENT/TEACHER 互斥）。
     * 「取消冲突置顶 + 设置新置顶」必须整体串行，否则两个管理员并发置顶不同范围时，
     * 会各自清掉对方之前的状态，最终留下两条可见置顶。</p>
     */
    public static final String NOTICE_TOP_LOCK = PREFIX + "notice:top:lock";

    // ---------------------------- 志愿抽签 ----------------------------
    /**
     * 抽签单写者锁：elective:lottery:draw:lock:{semesterId}:{roundNo}
     *
     * <p>抽签是离线批处理，但可能被多个实例同时触发（定时任务 + 管理员手点），
     * 因此必须以分布式锁保证同一轮只有一个执行者。锁带 TTL，实例崩溃后可自愈。</p>
     */
    public static final String LOTTERY_DRAW_LOCK = PREFIX + "lottery:draw:lock:";

    /**
     * 填报热度缓存：elective:lottery:hot:{semesterId}:{roundNo}
     *
     * <p>存 JSON 字符串，TTL 由 {@code elective.lottery.hot-cache-seconds} 控制（默认 2 小时）。
     * 刻意做成「滞后快照」：热度榜单的实时性越强，学生越容易集体避开同一批课程，
     * 反而让数据在下一次刷新时失真。</p>
     */
    public static final String LOTTERY_HOT = PREFIX + "lottery:hot:";

    /**
     * 自动出结果的互斥锁：elective:lottery:auto:{semesterId}
     *
     * <p>自动模式没有常驻调度器，由「有人查询阶段」这一事件触发推进。
     * 多个请求同时到达时只允许一个执行，其余请求直接返回当前状态，
     * 避免重复抽签（抽签本身还有 {@link #LOTTERY_DRAW_LOCK} 兜底）。</p>
     */
    public static final String LOTTERY_AUTO_LOCK = PREFIX + "lottery:auto:";

    // ---------------------------- 标签 ----------------------------
    public static final String TAG_COURSE = PREFIX + "cache:course";
    public static final String TAG_NOTICE = PREFIX + "cache:notice";
    public static final String TAG_SEMESTER = PREFIX + "cache:semester";

    /** 默认缓存过期时间（分钟） */
    public static final long DEFAULT_CACHE_MINUTES = 30L;

    /**
     * 默认缓存过期时间（秒），供 Lua 脚本设置 TTL 使用。
     *
     * <p>与 {@link #DEFAULT_CACHE_MINUTES} 保持一致，
     * 用于让容量 key 与已选学生集合 key 共享同一生命周期。</p>
     */
    public static final long DEFAULT_CACHE_SECONDS = DEFAULT_CACHE_MINUTES * 60;
}
