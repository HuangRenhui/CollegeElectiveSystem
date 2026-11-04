package com.college.elective.lottery;

import com.college.elective.common.Constants;
import com.college.elective.common.ScheduleConflictUtils;
import com.college.elective.lottery.LotteryModels.Assignment;
import com.college.elective.lottery.LotteryModels.CourseInfo;
import com.college.elective.lottery.LotteryModels.Outcome;
import com.college.elective.lottery.LotteryModels.Slot;
import com.college.elective.lottery.LotteryModels.StudentInfo;
import com.college.elective.lottery.LotteryModels.Wish;
import com.college.elective.lottery.LotteryModels.WishOutcome;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 志愿抽签算法（分配模型 v2：学生维度投档）。
 *
 * <h3>为什么是「学生维度」而不是「课程维度」</h3>
 * <p>课程维度（逐课取前 N 名）会让「先处理的课」先吃掉学生的稀缺时段，
 * 后处理的课即使更该中也被判冲突，而且结果与课程遍历顺序相关。
 * 学生维度下，每个学生的第 1 志愿永远优先于<b>自己的</b>第 2 志愿，
 * 结果与课程遍历顺序无关，可解释性显著更强。</p>
 *
 * <h3>与高考平行志愿的唯一实质差异</h3>
 * <p>高考「投出即止」，本方案<b>不 break</b>：一个学生一学期要中多门课，
 * {@code priority} 表达的是「占时段与学分的先后」，不是「只中一个」。</p>
 *
 * <h3>可复现性</h3>
 * <p>同分者的先后由 {@code HMAC-SHA256(seed, studentId)} 决定，
 * 不使用 {@code Math.random()}。任何人拿到 seed 与志愿快照都能独立复算出同一结果，
 * 这是回应「系统内定」质疑的关键。</p>
 *
 * <h3>复杂度</h3>
 * <p>排序 O(S log S) + 投档 O(S × W × K)（K 为单个学生的排课时段数），
 * 10 万学生 × 6 志愿为毫秒级，远低于验收要求的 60 秒。</p>
 *
 * <h3>全流程（5 步）</h3>
 * <p>把整轮抽签想象成「全校学生在礼堂门口排队进场，依次挑座位」：</p>
 * <ol>
 *   <li><b>排队</b>（Step 0，{@link #orderedStudents}）：先给全校学生排一个先后顺序。
 *       排位依据是点数、已修学分、以及一个「公开种子算出来的随机号」，
 *       <b>谁先提交志愿完全不影响顺序</b>——否则就变成比手速了。</li>
 *   <li><b>进场挑课</b>（Step 1）：按这个顺序一个一个进来，从自己的第 1 志愿往下看，
 *       遇到第一个还能坐的就坐下去。</li>
 *   <li><b>继续挑下一门</b>（Step 1 的「不 break」）：坐下一门不代表挑完了，
 *       一个人一学期要上好几门课，所以继续看第 2、3 志愿。
 *       这是与高考平行志愿最本质的差别（高考投出即止）。</li>
 *   <li><b>坐不下的原因要记账</b>：每个志愿被否决时都记录具体原因
 *       （课停了 / 满了 / 与已选课时间冲突 / 学分超了），结果页才能解释「为什么没中」。</li>
 *   <li><b>调剂补录</b>（Step 2，{@link #applyAdjustment}）：
 *       全部挑完后，对「一门都没中且愿意调剂」的学生，在还有余量的同类课程里塞一张，
 *       但时间冲突、学分上限这两条红线一条都不能破。</li>
 * </ol>
 *
 * <h3>三个必须守住的性质（改代码时不要破坏）</h3>
 * <ul>
 *   <li><b>同输入同输出</b>：不引入 {@code Math.random()}、不依赖当前时间、
 *       不依赖集合的哈希遍历顺序，否则无法复算、无法回应质疑；</li>
 *   <li><b>结果与课程遍历顺序无关</b>：所以按学生循环，而不是按课程循环；</li>
 *   <li><b>任何时候都不超额</b>：{@code remaining} 只在真正中签时才 {@code -1}，
 *       一旦归零，后续所有该课的志愿都会被判 {@code CAPACITY_FULL}。</li>
 * </ul>
 */
public final class LotteryAlgorithm {

    /** 权重策略：纯随机 */
    public static final String STRATEGY_RANDOM = "RANDOM";
    /** 权重策略：点数优先 */
    public static final String STRATEGY_POINTS = "POINTS";
    /** 权重策略：点数 → 已获学分 → 随机（推荐） */
    public static final String STRATEGY_MIXED = "MIXED";

    private final String weightStrategy;
    private final BigDecimal creditLimit;

    public LotteryAlgorithm(String weightStrategy, BigDecimal creditLimit) {
        this.weightStrategy = normalizeStrategy(weightStrategy);
        this.creditLimit = creditLimit == null ? BigDecimal.valueOf(30) : creditLimit;
    }

    private static String normalizeStrategy(String strategy) {
        if (strategy == null) {
            return STRATEGY_MIXED;
        }
        String upper = strategy.trim().toUpperCase();
        return switch (upper) {
            case STRATEGY_RANDOM, STRATEGY_POINTS, STRATEGY_MIXED -> upper;
            // PRIORITY 在学生维度下没有跨学生可比的含义（志愿序只在本生内部生效），
            // 因此统一折算为 MIXED，而不是抛异常让整轮抽签失败
            default -> STRATEGY_MIXED;
        };
    }

    /**
     * 执行一轮投档。
     *
     * @param students     参与学生（含已占用时段与学分）
     * @param wishes       本轮全部志愿
     * @param courses      可参与投档的课程（已过滤停开课程；{@code remaining} 为初始可用名额）
     * @param seed         公开随机种子
     * @param adjustEnabled 是否执行调剂（false 时整轮跳过调剂）
     * @param forceAdjust  是否强制调剂（R2 恒为 true，忽略学生勾选）
     * @param roundNo      轮次（1/2），写入分配结果
     * @return 分配结果与逐志愿结论
     */
    public Outcome allocate(List<StudentInfo> students,
                            List<Wish> wishes,
                            List<CourseInfo> courses,
                            String seed,
                            boolean adjustEnabled,
                            boolean forceAdjust,
                            int roundNo) {

        // ============ 准备：把「座位表」和「志愿单」整理成好查的结构 ============

        // 剩余名额表：整个算法只维护这一份可变状态。
        // 它扮演的是「座位还剩几个」的记分牌——每中一个人就减 1，减到 0 就再也进不去。
        // 注意初始值是 max(remaining, 0)：上游若给负数（历史脏数据），这里直接夹到 0，
        // 避免出现「名额是 -1，于是永远 <= 0」这种把课程整体判满的死锁。
        Map<Long, CourseInfo> courseById = new LinkedHashMap<>();
        Map<Long, Integer> remaining = new HashMap<>();
        for (CourseInfo course : courses) {
            courseById.put(course.courseId(), course);
            remaining.put(course.courseId(), Math.max(course.remaining(), 0));
        }

        // 把扁平的志愿列表按学生归并成「每人一张志愿单」。
        // 用 LinkedHashMap 是为了保持入参顺序：后续任何需要稳定遍历的地方都不会因哈希顺序
        // 而在不同 JVM 上产生不同结果（可复现性要求）。
        // 每张单子内部按 priority 升序 = 从第 1 志愿看到最后 1 个志愿。
        Map<Long, List<Wish>> wishesByStudent = new LinkedHashMap<>();
        for (Wish wish : wishes) {
            wishesByStudent.computeIfAbsent(wish.studentId(), key -> new ArrayList<>()).add(wish);
        }
        wishesByStudent.values().forEach(list -> list.sort(Comparator.comparingInt(Wish::priority)));

        // Step 0：给全校学生排队（等价于高考的「分数排序」），提交时间绝不参与。
        // 这一步决定了「谁先挑座位」，是本算法唯一涉及公平性的环节，
        // 所以它的排序键必须全部可公开复算（见 orderedStudents / stableRandom）。
        List<StudentState> ordered = orderedStudents(students, wishesByStudent, seed);

        List<Assignment> assignments = new ArrayList<>();
        List<WishOutcome> outcomes = new ArrayList<>();
        Map<Long, Integer> attemptCounter = new HashMap<>();

        // ============ Step 1：逐生投档（核心循环） ============
        // 外层是「按排队顺序进来的学生」，内层是「这个学生的第 1、2、3… 志愿」。
        // 循环方向不能反：若改成课程在外、学生在内，就会变成「先处理的课先吃掉
        // 学生的稀缺时段」，结果依赖课程遍历顺序，无法解释也无法复算。
        for (StudentState state : ordered) {
            List<Wish> myWishes = wishesByStudent.get(state.studentId);
            // 没填志愿的学生直接跳过：这不是异常，只是不参与本轮分配
            if (myWishes == null || myWishes.isEmpty()) {
                continue;
            }
            for (Wish wish : myWishes) {
                // rank = 「该课程的第几个填报者」，仅用于结果页展示。
                // 它不参与任何判定——中不中取决于剩余名额，而不是取决于排第几名。
                int rank = attemptCounter.merge(wish.courseId(), 1, Integer::sum);
                CourseInfo course = courseById.get(wish.courseId());

                // 否决 1：课程本轮压根不参与分配（停开 / 下架 / 学期不匹配）。
                // 必须先于名额判断：课程都不存在，谈名额没有意义。
                if (course == null) {
                    outcomes.add(new WishOutcome(state.studentId, wish.courseId(), wish.priority(),
                        wish.points(), false, Constants.WISH_REASON_COURSE_CANCELLED, rank));
                    continue;
                }
                // 否决 2：这个学生手里已经握着这门课了。
                // 正常情况唯一键会拦住重复填报，这里是防御性判断——
                // 宁可多一次判断，也不要给同一门课发出两条中签记录。
                if (state.courseIds.contains(course.courseId())) {
                    outcomes.add(new WishOutcome(state.studentId, wish.courseId(), wish.priority(),
                        wish.points(), false, Constants.WISH_REASON_NOT_ELIGIBLE, rank));
                    continue;
                }
                // 否决 3：座位已经坐满了。
                // 这是最容易被质疑的一条，也是「排队」的价值所在：
                // 排在你前面的人把它坐满了，你就只能看自己的下一个志愿。
                if (remaining.getOrDefault(course.courseId(), 0) <= 0) {
                    outcomes.add(new WishOutcome(state.studentId, wish.courseId(), wish.priority(),
                        wish.points(), false, Constants.WISH_REASON_CAPACITY_FULL, rank));
                    continue;
                }
                // 否决 4：和「已经中签的课」时间撞了。
                // 注意比较对象是 state.slots（本生已占下的时段），不是学生的原始课表：
                // 「第 1 志愿占了周三上午」会真实影响「第 3 志愿能否中签」。
                // 这正是必须「按学生顺序逐个决策」而不能「各志愿独立判定」的原因。
                if (conflicts(state.slots, course.slots())) {
                    outcomes.add(new WishOutcome(state.studentId, wish.courseId(), wish.priority(),
                        wish.points(), false, Constants.WISH_REASON_TIME_CONFLICT, rank));
                    continue;
                }
                // 否决 5：加上这门课的学分就超上限了。
                // 用 add 后再 compare（而不是 limit - credit），避免 BigDecimal 相减的边界误差。
                BigDecimal credit = nullSafe(course.credit());
                if (state.credit.add(credit).compareTo(creditLimit) > 0) {
                    outcomes.add(new WishOutcome(state.studentId, wish.courseId(), wish.priority(),
                        wish.points(), false, Constants.WISH_REASON_CREDIT_FULL, rank));
                    continue;
                }

                // 五关全过 → 中签。三件事必须按顺序做：
                //   ① 扣名额（剩余名额记分牌 -1）
                //   ② 更新学生的「已占时段 / 已计学分 / 已握课程」（assign）
                //   ③ 写两条记录：Assignment 是「分配结果」，WishOutcome 是「这个志愿的结论」
                //
                // 关键：【不 break】。
                // 高考平行志愿「投出即止」，但一个学生一学期要修多门课，
                // 中签只代表「占用了某些时段和学分」，后面还没试过的志愿依然可以中。
                // 一旦在这里 break，就等于每人只会中一门课。
                remaining.merge(course.courseId(), -1, Integer::sum);
                assign(state, course);
                assignments.add(new Assignment(state.studentId, course.courseId(),
                    Constants.SELECT_TYPE_LOTTERY, roundNo, wish.priority(), rank, Constants.WISH_REASON_HIT));
                outcomes.add(new WishOutcome(state.studentId, wish.courseId(), wish.priority(),
                    wish.points(), true, Constants.WISH_REASON_HIT, rank));
            }
        }
        // 循环结束后，每个「志愿」都有且只有一条 WishOutcome：
        // 要么中签（HIT），要么带着明确原因被否决。
        // 这是结果页能逐条解释「为什么没中」的数据基础，也是申诉复核的依据。

        // ============ Step 2：调剂（只针对「零中签 + 接受调剂」的学生） ============
        // Step 1 里有人所有志愿都没抢到（课满了或时间全撞了），
        // 这一步给他们在「还有空位、类型对得上、不撞课、不超学分」的课里补一张。
        //
        // 注意：常见的「单轮内降级补齐」在本实现中已被 Step 1 的「不 break」覆盖——
        // 每个学生本轮所有志愿都已被顺序尝试过，重扫不会产生新的可行志愿，只会在名额更少时重复失败。
        if (adjustEnabled) {
            applyAdjustment(ordered, wishesByStudent, courseById, remaining,
                forceAdjust, assignments, outcomes, roundNo);
        }

        // 汇总三个口径，供批次记录与结果页展示：
        //   assignments.size() = 一共发出多少条中签记录（一个学生可能多条）
        //   hitStudents        = 有多少个「人」中签（去重后）
        // 两者不同，别用错：课程余量核算要看前者，中签率统计要看后者。
        int hitStudents = (int) assignments.stream().map(Assignment::studentId).distinct().count();
        return new Outcome(assignments, outcomes, wishesByStudent.size(), wishes.size(),
            assignments.size(), hitStudents);
    }

    /**
     * 静态调剂：把「零中签且接受调剂」的学生放进仍有余量的同类课程。
     *
     * <p><b>硬性约束一条都不能省</b>：无时间冲突、不超学分、课程类型匹配。
     * 宁可让该生「未分配」走人工补选，也绝不制造一张无效课表——
     * 调剂是兜底不是凑数。</p>
     *
     * <p>Step 1 结束后会有一批学生一门都没中（志愿全撞车、或填的课全满了）。
     * 这一步相当于「补录」：从还有空位、类型对得上、时间不冲突、学分也扛得住的课里，
     * 一人塞一张。塞不进去就老实返回「未分配」，绝不硬凑一张上不了的课表。</p>
     *
     * <p><b>为什么只处理零中签的学生</b>：已经中签的学生本轮结果已经成立，
     * 再给他补一门就会与「志愿优先」的原则冲突——他没填的课不该插到他已填的志愿前面。
     * 调剂只负责「救人」，不负责「加菜」。</p>
     */
    private void applyAdjustment(List<StudentState> ordered,
                                 Map<Long, List<Wish>> wishesByStudent,
                                 Map<Long, CourseInfo> courseById,
                                 Map<Long, Integer> remaining,
                                 boolean forceAdjust,
                                 List<Assignment> assignments,
                                 List<WishOutcome> outcomes,
                                 int roundNo) {
        // 调剂候选课程只按 courseId 升序，保证结果可复现。
        //
        // 注意这里【没有】「同院系优先」的排序：院系偏好是循环内的硬过滤（见下方条件二），
        // 不是排序偏好。也就是说本院系课程不会被优先选中，只是「外院系且非公选」的课会被排除。
        // 若产品预期是「尽量留在本院系」，需要在这里补一层
        // （本院系在前 → courseId 升序），否则学生可能被补到外院系的公选课上。
        List<CourseInfo> courseOrder = new ArrayList<>(courseById.values());
        courseOrder.sort(Comparator.comparingLong(CourseInfo::courseId));

        for (StudentState state : ordered) {
            // 已经中签的不动：调剂只负责救「一门都没中」的人，不负责给已中签者加菜
            if (state.hitCount > 0) {
                continue;
            }
            List<Wish> myWishes = wishesByStudent.get(state.studentId);
            if (myWishes == null || myWishes.isEmpty()) {
                continue;
            }
            // 谁需要调剂：只有「一门都没中」且「愿意被调剂」的学生。
            // 强制调剂模式下不再看学生勾选（R2 是最后一次统一分配，落选只能调剂）——
            // 否则会有学生因为忘勾选项而彻底失去本学期选课机会。
            boolean acceptAdjust = forceAdjust || myWishes.stream().anyMatch(Wish::acceptAdjust);
            if (!acceptAdjust) {
                continue;
            }

            Set<String> wishedTypes = new LinkedHashSet<>();
            for (Wish wish : myWishes) {
                CourseInfo wished = courseById.get(wish.courseId());
                if (wished != null && wished.courseType() != null) {
                    wishedTypes.add(wished.courseType());
                }
            }

            // 在候选课里找「第一门塞得进去的」。
            // 遍历顺序是 courseId 升序，固定不变——这是为了可复现：
            // 若改用哈希遍历，同一批数据在不同机器上会补进不同的课。
            CourseInfo picked = null;
            for (CourseInfo candidate : courseOrder) {
                if (remaining.getOrDefault(candidate.courseId(), 0) <= 0) {
                    continue;
                }
                if (state.courseIds.contains(candidate.courseId())) {
                    continue;
                }
                // 条件一：类型要对得上。
                // 学生只填了「专业选修」，就不能被塞一门「通识必修」——
                // 那会直接导致他的培养方案不满足（多修了不算分的课，或漏修了必修）。
                // 公共选修例外：它本身就是面向全校开放的，人人都可以补进去。
                if (!wishedTypes.isEmpty() && !wishedTypes.contains(candidate.courseType())
                    && !Constants.COURSE_TYPE_PUBLIC.equals(candidate.courseType())) {
                    continue;
                }
                // 条件二：跨院系只允许公共选修。
                // 否则会出现「机电的学生被调剂到外语学院的专业课」这种既学不了、
                // 又占掉本院系学生名额的结果。
                if (!Objects.equals(state.deptId, candidate.deptId())
                    && !Constants.COURSE_TYPE_PUBLIC.equals(candidate.courseType())) {
                    continue;
                }
                // 条件三：不能和已中签的课时间冲突。
                // 这条如果放过，学生拿到的就是一张「物理上无法执行」的课表。
                if (conflicts(state.slots, candidate.slots())) {
                    continue;
                }
                // 条件四：不能突破学分上限。放过这条会把「超学分」的锅甩给教务人工处理。
                if (state.credit.add(nullSafe(candidate.credit())).compareTo(creditLimit) > 0) {
                    continue;
                }
                // 四条全过才收下，且只收一门（break）：补录是兜底，不是把空位塞满
                picked = candidate;
                break;
            }

            if (picked == null) {
                continue;
            }
            remaining.merge(picked.courseId(), -1, Integer::sum);
            assign(state, picked);
            assignments.add(new Assignment(state.studentId, picked.courseId(),
                Constants.SELECT_TYPE_ADJUST, roundNo, null, null, Constants.WISH_REASON_ADJUST));
            // 调剂课程未填报，priority/points 置空，结果页据此标注「调剂中签（未填报）」
            outcomes.add(new WishOutcome(state.studentId, picked.courseId(), null, null,
                true, Constants.WISH_REASON_ADJUST, null));
        }
    }

    /**
     * 学生排序。
     *
     * <p>排序键：点数降序 → 已获学分降序（MIXED）→ HMAC(seed, studentId) 降序。
     * <b>提交时间不参与排序</b>：一旦参与，就等于把「比手速」重新引入系统。</p>
     *
     * <p>这就是高考的「一分一段表 + 同分处理规则」。</p>
     * <ul>
     *   <li>点数（志愿里填的权重分）高的人先挑；</li>
     *   <li>点数一样时，已修学分多的先挑（MIXED 策略，让快毕业的人优先）；</li>
     *   <li>还一样时，看「按学号算出来的那个随机号」，大的先挑；</li>
     *   <li>连随机号都撞了（概率极低）时，按学号兜底，保证排序结果唯一、稳定。</li>
     * </ul>
     *
     * <p>为什么不让学生自己抽签：随机号由 {@code seed + studentId} 算出，
     * 学生无法影响、学校也无法「当时改主意」，事后任何人拿 seed 都能逐条验算。</p>
     *
     * <p>注意 {@code points} 取的是该生所有志愿里的<b>最大值</b>，不是逐志愿比较：
     * 学生维度的含义是「这个人有多优先」，不是「这个志愿有多优先」。</p>
     */
    private List<StudentState> orderedStudents(List<StudentInfo> students,
                                               Map<Long, List<Wish>> wishesByStudent,
                                               String seed) {
        List<StudentState> ordered = new ArrayList<>(students.size());
        for (StudentInfo student : students) {
            int points = 0;
            List<Wish> mine = wishesByStudent.get(student.studentId());
            if (mine != null) {
                points = mine.stream().mapToInt(Wish::points).max().orElse(0);
            }
            long random = stableRandom(seed, student.studentId());
            ordered.add(new StudentState(student, points, random));
        }

        Comparator<StudentState> comparator;
        switch (weightStrategy) {
            case STRATEGY_RANDOM -> comparator = Comparator.comparingLong((StudentState s) -> s.random).reversed();
            case STRATEGY_POINTS -> comparator = Comparator
                .comparingInt((StudentState s) -> s.points).reversed()
                .thenComparing(Comparator.comparingLong((StudentState s) -> s.random).reversed());
            default -> comparator = Comparator
                .comparingInt((StudentState s) -> s.points).reversed()
                .thenComparing(Comparator.comparing((StudentState s) -> s.earnedCredit).reversed())
                .thenComparing(Comparator.comparingLong((StudentState s) -> s.random).reversed());
        }
        ordered.sort(comparator.thenComparing(StudentState::studentId));
        return ordered;
    }

    /**
     * 由公开种子与学生ID派生稳定伪随机数。
     *
     * <p>实现为 {@code HMAC-SHA256(seed, studentId)} 取前 8 字节并抹掉符号位；
     * 不依赖任何运行时随机源，因此同 seed 同输入必然同结果。</p>
     *
     * <p>可以把它理解为「把摇号机换成了查表」。</p>
     * <ul>
     *   <li>用 {@code Math.random()}：结果只存在于那一次运行的进程里，
     *       跑完就没了，学校说「我们没内定」也拿不出证据；</li>
     *   <li>用 {@code HMAC(seed, studentId)}：每个学生的号是「算出来的」而不是「抽出来的」，
     *       只要公开 seed，任何人都能拿 Excel 复算出完全相同的号码和顺序。</li>
     * </ul>
     *
     * <p>号码看着乱（哈希雪崩效应），但完全确定——「不可预测」和「可复现」两者兼得，
     * 这是抽签系统公信力的技术基础。</p>
     *
     * <p><b>重要</b>：三层降级（HMAC → SHA-256 → {@code Objects.hash}）必须保证
     * 同 seed 同学号得到同一结果，不能引入 {@code System.currentTimeMillis()} 之类的变量，
     * 否则降级路径会让结果不可复算。</p>
     */
    static long stableRandom(String seed, Long studentId) {
        String actualSeed = (seed == null || seed.isBlank()) ? "elective-lottery" : seed;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(actualSeed.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(String.valueOf(studentId).getBytes(StandardCharsets.UTF_8));
            return ByteBuffer.wrap(digest, 0, 8).getLong() & Long.MAX_VALUE;
        } catch (Exception ex) {
            // 极端环境下（算法不可用）退化为 SHA-256，仍然可复现
            try {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                byte[] digest = md.digest((actualSeed + ":" + studentId).getBytes(StandardCharsets.UTF_8));
                return ByteBuffer.wrap(digest, 0, 8).getLong() & Long.MAX_VALUE;
            } catch (Exception ignored) {
                return Math.abs(Objects.hash(actualSeed, studentId));
            }
        }
    }

    /**
     * 两组时段是否存在冲突（复用排课冲突工具，禁止另写一套判定）。
     *
     * <p>判定方式：拿「我手上已占的时段」逐个去撞「这门课的时段」，
     * 只要有一对撞上就算冲突。任意一方为空视为不冲突
     * （课程没排上课表时不该因此把学生判死）。</p>
     *
     * <p>必须复用 {@link ScheduleConflictUtils#isConflict}：单双周、起止周这些口径
     * 一旦这里另写一份，就会出现「选课判不冲突、排课却报冲突」的自相矛盾。</p>
     */
    private boolean conflicts(List<Slot> occupied, List<Slot> candidate) {
        if (occupied.isEmpty() || candidate.isEmpty()) {
            return false;
        }
        for (Slot a : occupied) {
            for (Slot b : candidate) {
                if (ScheduleConflictUtils.isConflict(
                    a.dayOfWeek(), a.startSection(), a.endSection(), a.startWeek(), a.endWeek(), a.weekType(),
                    b.dayOfWeek(), b.startSection(), b.endSection(), b.startWeek(), b.endWeek(), b.weekType())) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 把一门课「落」到这个学生身上：占时段、计学分、记课程、中签数 +1。
     *
     * <p>这四行是后续所有判定的事实来源，少一行就会出错：</p>
     * <ul>
     *   <li>不占时段 → 后面的志愿不会和它判冲突，学生可能拿到两张撞课的课表；</li>
     *   <li>不计学分 → 学分上限形同虚设；</li>
     *   <li>不记 courseId → 同一门课可能被重复分配；</li>
     *   <li>不加 hitCount → 调剂阶段会把这个已经中签的人当成「零中签」再去补一门。</li>
     * </ul>
     */
    private void assign(StudentState state, CourseInfo course) {
        state.slots.addAll(course.slots());
        state.credit = state.credit.add(nullSafe(course.credit()));
        state.courseIds.add(course.courseId());
        state.hitCount++;
    }

    private static BigDecimal nullSafe(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    /**
     * 学生运行时状态（可变）。
     *
     * <p>这是每个学生的「手牌」——进场时手里有什么、挑到一半又多了什么。</p>
     * <ul>
     *   <li>{@code slots}：手上一共占了哪些时段（含开学前已有的课），用来判时间冲突；</li>
     *   <li>{@code credit}：已经背了多少学分，用来判学分上限；</li>
     *   <li>{@code courseIds}：已经握了哪几门课，用来防重复；</li>
     *   <li>{@code hitCount}：本轮中了几门，调剂阶段靠它区分「零中签」；</li>
     *   <li>{@code points / earnedCredit / random}：排位用的三个键，建好之后不再变。</li>
     * </ul>
     *
     * <p>注意它是 {@code static final class} 且只在单个线程内使用：
     * 抽签是单写者任务，整个算法不需要任何并发保护，这也是它能跑到毫秒级的原因之一。</p>
     */
    private static final class StudentState {
        private final Long studentId;
        private final Long deptId;
        private final BigDecimal earnedCredit;
        private final int points;
        private final long random;
        private final List<Slot> slots;
        private final Set<Long> courseIds;
        private BigDecimal credit;
        private int hitCount;

        private StudentState(StudentInfo student, int points, long random) {
            this.studentId = student.studentId();
            this.deptId = student.deptId();
            this.earnedCredit = nullSafe(student.earnedCredit());
            this.points = points;
            this.random = random;
            this.slots = new ArrayList<>(student.occupiedSlots() == null ? List.of() : student.occupiedSlots());
            this.courseIds = new HashSet<>();
            this.credit = nullSafe(student.occupiedCredit());
            this.hitCount = 0;
        }

        private Long studentId() {
            return studentId;
        }
    }
}
