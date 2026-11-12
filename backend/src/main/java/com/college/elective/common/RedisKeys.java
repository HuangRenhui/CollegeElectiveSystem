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
     * 若用 {@code SCAN + MATCH} 去找，扫描量只取决于 keyspace 总大小，与命中多少无关；
     * 「扫到 N 条就停」的上限还会让批量解封只删掉一部分却返回成功。</p>
     *
     * <p>索引由 {@code record_login_fail.lua} 在计数的同一次原子操作中登记，
     * 因此不会出现「计数写成功、索引漏写」的中间态。</p>
     */
    public static final String LOGIN_FAIL_INDEX = PREFIX + "auth:fail:index";

    // ---------------------------- 课程缓存 ----------------------------
    /** 课程详情：elective:course:info:{courseId} */
    public static final String COURSE_INFO = PREFIX + "course:info:";
    /** 课程剩余容量：elective:course:capacity:{courseId} */
    public static final String COURSE_CAPACITY = PREFIX + "course:capacity:";
    /** 课程已选学生集合：elective:course:selected:{courseId} */
    public static final String COURSE_SELECTED = PREFIX + "course:selected:";
    /** 选课结果校验标记 */
    public static final String COURSE_SELECT_LOCK = PREFIX + "course:lock:";
    /** 选课总开关 */
    public static final String SELECTION_SWITCH = PREFIX + "selection:switch";
    /** 当前学期缓存 */
    public static final String CURRENT_SEMESTER = PREFIX + "semester:current";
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

    // ---------------------------- 选课排队（削峰） ----------------------------
    /**
     * 排队队列：elective:selection:queue:{courseId}
     *
     * <p>ZSET，member = studentId，score = 排队号。
     * 排队号由 {@link #SELECTION_SEQ} 严格递增生成，天然满足先到先得。</p>
     */
    public static final String SELECTION_QUEUE = PREFIX + "selection:queue:";
    /**
     * 排队号发号器：elective:selection:seq:{courseId}
     *
     * <p>String，INCR 递增。首次入队时以它为起点确定叫号进度。</p>
     */
    public static final String SELECTION_SEQ = PREFIX + "selection:seq:";
    /**
     * 排队起始时刻：elective:selection:qstart:{courseId}
     *
     * <p>String，epoch 毫秒。叫号进度由它与当前时刻的时间差乘以放行速率算出，
     * 从而无需任何定时器即可完成放行——这是本方案能在多实例下并行工作的关键。</p>
     */
    public static final String SELECTION_QSTART = PREFIX + "selection:qstart:";
    /**
     * 学生排队令牌：elective:selection:token:{courseId}:{studentId}
     *
     * <p>String，value = 排队号。TTL 与选课窗口同量级，
     * 超时未使用需重新取号，避免无限堆积占位。</p>
     */
    public static final String SELECTION_TOKEN = PREFIX + "selection:token:";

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
