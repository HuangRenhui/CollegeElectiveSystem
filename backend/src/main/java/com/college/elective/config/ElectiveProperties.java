package com.college.elective.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 系统自定义配置项，对应 application.yml 中的 {@code elective.*}。
 */
@Data
@ConfigurationProperties(prefix = "elective")
public class ElectiveProperties {

    private Jwt jwt = new Jwt();

    private Selection selection = new Selection();

    private Lottery lottery = new Lottery();

    private Cors cors = new Cors();

    @Data
    public static class Jwt {
        /** 签名密钥，长度至少 32 字节 */
        private String secret = "CollegeElectiveSystemSecretKeyForJwtTokenMustBeLongEnough2026";
        /** 令牌有效期（秒） */
        private long expireSeconds = 7200L;
        /** 剩余有效期低于该值时自动续期（秒） */
        private long refreshThresholdSeconds = 600L;
        /**
         * 会话绝对有效期（秒），默认 7 天。
         *
         * <p><b>为什么需要它</b>：令牌采用「Redis 白名单 + 滑动续期」，
         * 只要持续有请求就会不断把有效期续满 {@code expireSeconds}，
         * JWT 自身的 {@code exp} 等于形同虚设——一个泄露的令牌可以被无限续命。
         * 因此引入绝对上限：自首次签发起超过本值后，无论白名单是否仍在，
         * 都必须重新登录。这同时也是「登录态最多能存活多久」的业务口径。</p>
         */
        private long maxSessionSeconds = 604800L;
        /** 令牌所在请求头 */
        private String header = "Authorization";
        /** 令牌前缀 */
        private String prefix = "Bearer ";
    }

    @Data
    public static class Selection {
        /** 单个学生可选学分上限（志愿填报与教务代选共用） */
        private double maxCredit = 30.0;
        /**
         * 是否开放志愿填报。
         *
         * <p>配置文件级的总开关，用于紧急停用；“运行期开关”另由
         * {@code elective:selection:switch} 控制，两者都放行才可提交志愿。</p>
         */
        private boolean enabled = true;
    }

    /**
     * 志愿抽签配置（对应 application.yml 的 {@code elective.lottery.*}）。
     *
     * <p>影响抽签供需要素的参数全部集中在这里，
     * 不允许硬编码——不同学校/学期的供需差异很大，必须能按学期调整。</p>
     */
    @Data
    public static class Lottery {
        /** 抽签功能总开关（紧急情况可置 false，学生端会提示「抽签功能已关闭」） */
        private boolean enabled = true;
        /**
         * 学生权重策略：RANDOM / POINTS / MIXED。
         *
         * <p>投档维度始终是「学生」，策略只决定学生之间的排序键：
         * RANDOM 纯随机；POINTS 点数优先；MIXED 点数 → 已获学分 → 随机。</p>
         */
        private String weightStrategy = "MIXED";
        /**
         * 是否强制接受调剂（默认 true，贴合当前需求）。
         *
         * <p>true 时前端「接受调剂」按钮置为选中且 disabled，落库恒为 1；
         * false 时学生可取消，`accept_adjust = 0` 的落选者直接进入 R2 重填。</p>
         */
        private boolean forceAdjust = true;
        /** 单个学生每轮最多填报的志愿数 */
        private int maxWishes = 8;
        /** 每人每轮可投入的点数总额度（中签才扣，未中不扣） */
        private int pointsBudget = 100;
        /**
         * 最低开课人数：志愿数低于该值的课程不参与本轮投档。
         *
         * <p>默认 0（试点/演示环境），生产建议按本学期实际开班规模设置。
         * 若默认 15，任何数据量小于 15 的试点学期都会「全都不开课」，
         * 反而让人误判算法失效，因此这里把是否启用交给配置。</p>
         */
        private int minOpenWishCount = 0;
        /** 热度快照缓存时长（秒），默认 2 小时，用于压制羊群效应 */
        private long hotCacheSeconds = 7200L;
        /** 热度分档阈值：名额适中 */
        private double hotThresholdMedium = 1.0d;
        /** 热度分档阈值：名额紧张 */
        private double hotThresholdHigh = 2.0d;
        /** 热度分档阈值：竞争激烈 */
        private double hotThresholdExtreme = 4.0d;
        /** 抽签分布式锁持有时长（秒），需覆盖一次全量批算的最长耗时 */
        private long drawLockSeconds = 600L;
        /**
         * 结果明细（lottery_result）保留天数。
         *
         * <p>批次汇总与输入快照会长期保留，明细按数据治理要求定期清理；
         * {@code <= 0} 表示永久保留（仅建议在数据量很小时使用）。</p>
         */
        private int resultRetentionDays = 730;
        /**
         * 抽签输入快照保留天数。
         *
         * <p>快照是申诉与复算的核心证据，应明显长于结果明细；
         * {@code <= 0} 表示永久保留。</p>
         */
        private int snapshotRetentionDays = 1825;
        /** 保留期清理任务 cron（默认每天 03:30，避开选课与抽签高峰） */
        private String retentionCron = "0 30 3 * * ?";
    }

    @Data
    public static class Cors {
        private List<String> allowedOrigins = new ArrayList<>(List.of("http://localhost:5174"));
    }
}
