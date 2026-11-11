package com.college.elective.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.college.elective.common.BusinessException;
import com.college.elective.common.Constants;
import com.college.elective.common.LotteryPhase;
import com.college.elective.common.PageResult;
import com.college.elective.common.Pages;
import com.college.elective.common.RedisKeys;
import com.college.elective.common.ResultCode;
import com.college.elective.common.ScheduleConflictUtils;
import com.college.elective.common.SelectionMode;
import com.college.elective.config.ElectiveProperties;
import com.college.elective.dto.CourseQueryDTO;
import com.college.elective.dto.LotteryPrecheckDTO;
import com.college.elective.dto.LotteryWishSubmitDTO;
import com.college.elective.entity.Course;
import com.college.elective.entity.CourseSchedule;
import com.college.elective.entity.CourseSelection;
import com.college.elective.entity.CourseWish;
import com.college.elective.entity.LotteryBatch;
import com.college.elective.entity.LotteryResult;
import com.college.elective.entity.LotterySnapshot;
import com.college.elective.entity.Semester;
import com.college.elective.entity.Student;
import com.college.elective.entity.SysLog;
import com.college.elective.event.SemesterLotteryEvent;
import com.college.elective.lottery.LotteryAlgorithm;
import com.college.elective.lottery.LotteryModels.Assignment;
import com.college.elective.lottery.LotteryModels.CourseInfo;
import com.college.elective.lottery.LotteryModels.Outcome;
import com.college.elective.lottery.LotteryModels.Slot;
import com.college.elective.lottery.LotteryModels.StudentInfo;
import com.college.elective.lottery.LotteryModels.Wish;
import com.college.elective.lottery.LotteryModels.WishOutcome;
import com.college.elective.mapper.CourseMapper;
import com.college.elective.mapper.CourseScheduleMapper;
import com.college.elective.mapper.CourseSelectionMapper;
import com.college.elective.mapper.CourseWishMapper;
import com.college.elective.mapper.LotteryBatchMapper;
import com.college.elective.mapper.LotteryResultMapper;
import com.college.elective.mapper.LotterySnapshotMapper;
import com.college.elective.mapper.StudentMapper;
import com.college.elective.security.SecurityUtils;
import com.college.elective.service.CourseSelectionService;
import com.college.elective.service.LotteryService;
import com.college.elective.service.SemesterService;
import com.college.elective.service.SysLogService;
import com.college.elective.vo.CourseWishCountVO;
import com.college.elective.vo.LotteryCourseVO;
import com.college.elective.vo.LotteryHotVO;
import com.college.elective.vo.LotteryPrecheckVO;
import com.college.elective.vo.LotteryReportVO;
import com.college.elective.vo.LotteryResultVO;
import com.college.elective.vo.LotteryStatusVO;
import com.college.elective.vo.SelectionResultVO;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 志愿填报 + 抽签服务实现。
 *
 * <h3>为什么抽签不依赖 Redis 余量</h3>
 * <p>分配期的名额口径是 {@code max_capacity - COUNT(course_selection.status=1)}（数据库快照），
 * 而不是 {@code elective:course:capacity:*}。原因是两套机制若同时写同一个余量，
 * 必然出现「抽签扣了 Redis、Lua 又扣一次」的双扣。所以边界划在这里：
 * <b>分配期用数据库，补选期用 Redis，两者不在同一阶段生效</b>。</p>
 *
 * <h3>为什么重跑是安全的</h3>
 * <p>重跑前先把本轮 {@code select_type in (3,4)} 的记录置回「已退选」，
 * 再按算法结果「有则复用、无则新增」。不复用行会撞
 * {@code uk_student_course_semester} 唯一键——因为逻辑删除的旧行仍然占用唯一索引。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LotteryServiceImpl implements LotteryService {

    /** 结果明细批量写入的分片大小 */
    private static final int RESULT_BATCH_SIZE = 500;

    /** 回滚/重开原因的最小长度，与前端校验保持一致 */
    private static final int REASON_MIN_LENGTH = 2;

    /**
     * 当前线程是否处于「AUTO 自动推进」链路。
     *
     * <p>自动推进由定时任务发起（管理端查询仅兜底），没有自然人操作者；
     * 若直接用 {@code SecurityUtils.getUsername()} 记录 operator / publish_by，
     * 兜底时会把结果归到恰好刷新页面的账号上。用 ThreadLocal 标记后统一记 system。</p>
     */
    private static final ThreadLocal<Boolean> AUTO_ADVANCE_TRIGGER =
        ThreadLocal.withInitial(() -> Boolean.FALSE);

    /** 硬约束：课程已下架 / 已结课 */
    public static final String BLOCK_COURSE_OFF = "COURSE_OFF";
    /** 硬约束：课程不属于当前学期 */
    public static final String BLOCK_SEMESTER_MISMATCH = "SEMESTER_MISMATCH";
    /** 硬约束：已选中该课程 */
    public static final String BLOCK_ALREADY_SELECTED = "ALREADY_SELECTED";
    /** 硬约束：单门学分已超上限 */
    public static final String BLOCK_CREDIT_SINGLE_EXCEED = "CREDIT_SINGLE_EXCEED";
    /** 硬约束：本学期学分额度已用完 */
    public static final String BLOCK_CREDIT_NO_QUOTA = "CREDIT_NO_QUOTA";
    /** 硬约束：与已落库/已中签课程冲突 */
    public static final String BLOCK_TIME_CONFLICT_LOCKED = "TIME_CONFLICT_LOCKED";
    /** 硬约束（仅 R2）：已无剩余名额 */
    public static final String BLOCK_NO_REMAINING_SEAT = "NO_REMAINING_SEAT";
    /** 软约束：与其它志愿时段重叠（不阻断） */
    public static final String WARN_WISH_TIME_CONFLICT = "WISH_TIME_CONFLICT";
    /** 软约束：志愿合计学分超出上限 */
    public static final String WARN_CREDIT_SUM_EXCEED = "CREDIT_SUM_EXCEED";

    /** 抽签执行方式：自动（默认，截止后由阶段查询触发） */
    public static final String DRAW_MODE_AUTO = "AUTO";
    /** 抽签执行方式：手动（管理员逐个点击） */
    public static final String DRAW_MODE_MANUAL = "MANUAL";

    private final SemesterService semesterService;
    private final CourseMapper courseMapper;
    private final CourseScheduleMapper scheduleMapper;
    private final CourseSelectionMapper selectionMapper;
    private final CourseWishMapper wishMapper;
    private final LotteryBatchMapper batchMapper;
    private final LotteryResultMapper resultMapper;
    private final LotterySnapshotMapper snapshotMapper;
    private final StudentMapper studentMapper;
    private final CourseSelectionService selectionService;
    private final ElectiveProperties properties;
    private final SysLogService sysLogService;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final PlatformTransactionManager transactionManager;
    private final DefaultRedisScript<Long> releaseLockScript;
    private final ApplicationEventPublisher applicationEventPublisher;

    // ==================================================================
    // 学生端
    // ==================================================================

    @Override
    public PageResult<LotteryCourseVO> pageCourses(CourseQueryDTO query, Long studentId) {
        Semester semester = requireLotterySemester();
        LotteryPhase phase = phaseOf(semester);
        int round = phase.roundNo();

        query.setSemesterId(semester.getId());
        query.setStatus(Constants.COURSE_STATUS_NORMAL);
        query.setPageNum(Pages.pageNum(query.getPageNum()));
        query.setPageSize(Pages.pageSize(query.getPageSize()));
        IPage<Course> page = courseMapper.selectCoursePage(
            new Page<>(query.getPageNum(), query.getPageSize()), query);
        List<Course> courses = page.getRecords();
        if (courses.isEmpty()) {
            return PageResult.of(page, course -> new LotteryCourseVO());
        }

        List<Long> courseIds = courses.stream().map(Course::getId).toList();
        Map<Long, Integer> wishCountByCourse = loadWishCounts(semester.getId(), round, courseIds);
        Map<Long, List<CourseSchedule>> schedulesByCourse = loadSchedules(courseIds, semester.getId());
        StudentContext context = loadStudentContext(studentId, semester.getId());

        boolean collecting = phase.isCollecting();
        Map<Long, CourseWish> myWishes = collecting
            ? loadWishMap(semester.getId(), round, studentId)
            : Map.of();
        Map<Long, List<CourseSchedule>> wishSchedules = loadWishSchedules(
            semester.getId(), myWishes.keySet());

        return PageResult.of(page, course -> toCourseVO(course, semester, phase, round,
            wishCountByCourse.getOrDefault(course.getId(), 0),
            schedulesByCourse.getOrDefault(course.getId(), List.of()),
            context, myWishes, wishSchedules));
    }

    @Override
    public List<CourseWish> listWishes(Long studentId, Integer roundNo) {
        Semester semester = requireLotterySemester();
        int round = roundNo != null ? roundNo : phaseOf(semester).roundNo();
        List<CourseWish> wishes = wishMapper.selectWishDetails(semester.getId(), round, studentId);
        if (wishes.isEmpty()) {
            return wishes;
        }
        Map<Long, List<CourseSchedule>> schedules = loadSchedules(
            wishes.stream().map(CourseWish::getCourseId).toList(), semester.getId());
        for (CourseWish wish : wishes) {
            List<CourseSchedule> courseSchedules = schedules.getOrDefault(wish.getCourseId(), List.of());
            wish.setScheduleText(scheduleText(courseSchedules));
            wish.setSchedules(courseSchedules);
        }
        return wishes;
    }

    /**
     * 提交本轮志愿（整批覆盖语义：本次没提交的旧志愿会被删除）。
     *
     * <p>执行顺序不是随意的，每一步都在为下一步兜底：</p>
     * <ol>
     *   <li><b>先做纯参数校验</b>（数量上限、志愿序唯一、单门与合计点数）：
     *       这些不依赖数据库，早失败可以省掉后续全部查询；</li>
     *   <li><b>整批覆盖用物理删除</b>：{@code (student_id, semester_id, round_no, course_id)}
     *       上有唯一索引，逻辑删除的旧行仍占位，会导致重填时唯一键冲突；</li>
     *   <li><b>课程资格只信数据库</b>（状态、可选、学期、是否已选、单科学分、R2 余量）：
     *       前端传来的 eligible 一律不采信，避免绕过页面直接调接口塞入不合格课程；</li>
     *   <li><b>强制调剂配置下 acceptAdjust 被强制置 1</b>：此时学生端的「可拒绝调剂」
     *       不再生效，保证与学期的 forceAdjust 口径一致。</li>
     * </ol>
     *
     * @param dto       志愿清单（可按轮次指定，缺省取当前阶段轮次）
     * @param studentId 当前登录学生，由服务端注入而非请求体传入
     * @return 落库后的最新志愿列表（供前端直接刷新）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<CourseWish> submitWishes(LotteryWishSubmitDTO dto, Long studentId) {
        Semester semester = requireLotterySemester();
        LotteryPhase phase = requireCollecting(semester);
        int round = resolveRound(dto.getRoundNo(), phase);
        validateRoundEditable(round, phase);

        List<LotteryWishSubmitDTO.WishItem> items = dto.getWishes() == null ? List.of() : dto.getWishes();
        ElectiveProperties.Lottery config = properties.getLottery();
        BusinessException.throwIf(items.size() > config.getMaxWishes(),
            ResultCode.WISH_LIMIT_EXCEEDED,
            String.format("每轮最多填报 %d 个志愿", config.getMaxWishes()));

        Set<Long> courseIds = new LinkedHashSet<>();
        Set<Integer> priorities = new HashSet<>();
        int totalPoints = 0;
        for (LotteryWishSubmitDTO.WishItem item : items) {
            BusinessException.throwIf(item == null || item.getCourseId() == null,
                ResultCode.PARAM_ERROR, "志愿课程不能为空");
            BusinessException.throwIf(!courseIds.add(item.getCourseId()),
                ResultCode.PARAM_ERROR, "同一课程不能重复填报");
            int priority = item.getPriority() == null ? 0 : item.getPriority();
            BusinessException.throwIf(priority < 1 || priority > config.getMaxWishes() || !priorities.add(priority),
                ResultCode.PARAM_ERROR, "志愿序必须在 1 ~ " + config.getMaxWishes() + " 之间且不能重复");
            int points = item.getPoints() == null ? 0 : item.getPoints();
            BusinessException.throwIf(points < 0 || points > config.getPointsBudget(),
                ResultCode.PARAM_ERROR, "单门投入点数必须在 0 ~ " + config.getPointsBudget() + " 之间");
            totalPoints += points;
        }
        BusinessException.throwIf(totalPoints > config.getPointsBudget(),
            ResultCode.WISH_LIMIT_EXCEEDED,
            String.format("投入点数合计 %d 已超过本轮额度 %d", totalPoints, config.getPointsBudget()));

        // 整批覆盖：先删除本次未提交的旧志愿（物理删除，避免逻辑删除行继续占用唯一索引）
        Map<Long, CourseWish> existing = loadWishMap(semester.getId(), round, studentId);
        for (CourseWish old : existing.values()) {
            if (!courseIds.contains(old.getCourseId())) {
                wishMapper.deletePhysically(studentId, semester.getId(), round, old.getCourseId());
            }
        }

        if (items.isEmpty()) {
            return List.of();
        }

        // 课程资格校验（只信任数据库，绝不采信前端传入的 eligible）
        Map<Long, Course> courseById = loadCourses(courseIds);
        StudentContext context = loadStudentContext(studentId, semester.getId());
        BigDecimal creditLimit = BigDecimal.valueOf(properties.getSelection().getMaxCredit());
        for (Long courseId : courseIds) {
            Course course = courseById.get(courseId);
            BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
            BusinessException.throwIf(!Constants.COURSE_STATUS_NORMAL.equals(course.getStatus())
                    || !Integer.valueOf(1).equals(course.getSelectable()),
                ResultCode.COURSE_NOT_FOUND, "《" + course.getCourseName() + "》当前不可选");
            BusinessException.throwIf(!Objects.equals(course.getSemesterId(), semester.getId()),
                ResultCode.PARAM_ERROR, "《" + course.getCourseName() + "》不属于当前学期");
            BusinessException.throwIf(context.selectedCourseIds.contains(courseId),
                ResultCode.PARAM_ERROR, "你已选中《" + course.getCourseName() + "》，无需重复填报");
            BusinessException.throwIf(course.getCredit() != null
                    && course.getCredit().compareTo(creditLimit) > 0,
                ResultCode.PARAM_ERROR, "《" + course.getCourseName() + "》学分已超过本学期上限");
            if (round == 2) {
                int remaining = remainingSeat(course);
                BusinessException.throwIf(remaining <= 0,
                    ResultCode.COURSE_FULL, "《" + course.getCourseName() + "》已无剩余名额");
            }
        }

        LocalDateTime now = LocalDateTime.now();
        for (LotteryWishSubmitDTO.WishItem item : items) {
            int acceptAdjust = config.isForceAdjust()
                ? 1
                : (Boolean.FALSE.equals(item.getAcceptAdjust()) ? 0 : 1);
            int points = item.getPoints() == null ? 0 : item.getPoints();
            CourseWish old = existing.get(item.getCourseId());
            if (old == null) {
                CourseWish wish = new CourseWish();
                wish.setSemesterId(semester.getId());
                wish.setStudentId(studentId);
                wish.setCourseId(item.getCourseId());
                wish.setRoundNo(round);
                wish.setPriority(item.getPriority());
                wish.setPoints(points);
                wish.setAcceptAdjust(acceptAdjust);
                wishMapper.insert(wish);
            } else {
                wishMapper.update(null, Wrappers.<CourseWish>lambdaUpdate()
                    .eq(CourseWish::getId, old.getId())
                    .set(CourseWish::getPriority, item.getPriority())
                    .set(CourseWish::getPoints, points)
                    .set(CourseWish::getAcceptAdjust, acceptAdjust)
                    .set(CourseWish::getUpdateTime, now));
            }
        }
        log.info("[志愿填报] studentId={}, semesterId={}, round={}, 志愿数={}, 投入点数={}",
            studentId, semester.getId(), round, items.size(), totalPoints);
        return listWishes(studentId, round);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteWish(Long courseId, Long studentId) {
        Semester semester = requireLotterySemester();
        LotteryPhase phase = requireCollecting(semester);
        BusinessException.throwIf(courseId == null, ResultCode.PARAM_ERROR);
        int deleted = wishMapper.deletePhysically(studentId, semester.getId(), phase.roundNo(), courseId);
        BusinessException.throwIf(deleted == 0, ResultCode.WISH_NOT_FOUND);
    }

    @Override
    public LotteryStatusVO status(Long studentId) {
        // 学生端只读：不触发自动推进，推进统一交给定时任务
        return buildStatus(requireLotterySemester(), studentId);
    }

    @Override
    public LotteryStatusVO statusOfSemester(Long semesterId) {
        return buildStatus(autoAdvance(loadSemester(semesterId)), null);
    }

    private LotteryStatusVO buildStatus(Semester semester, Long studentId) {
        LotteryPhase phase = phaseOf(semester);
        int round = phase.roundNo();
        List<CourseWish> wishes = studentId == null
            ? List.of()
            : wishMapper.selectWishDetails(semester.getId(), round, studentId);
        int used = wishes.stream().mapToInt(w -> w.getPoints() == null ? 0 : w.getPoints()).sum();
        ElectiveProperties.Lottery config = properties.getLottery();

        LotteryStatusVO vo = new LotteryStatusVO();
        vo.setSemesterId(semester.getId());
        vo.setSemesterName(semester.getSemesterName());
        vo.setSelectionMode(semester.getSelectionMode());
        vo.setPhase(phase.name());
        vo.setPhaseText(phaseText(phase));
        vo.setRoundNo(round);
        vo.setCollecting(phase.isCollecting());
        // 填报通道总闸：学生端据此判断「填报中」是否真的可提交
        vo.setChannelOpen(!"off".equalsIgnoreCase(
            stringRedisTemplate.opsForValue().get(RedisKeys.SELECTION_SWITCH)));
        vo.setPublished(phase.isPublished());
        vo.setWishStartTime(semester.getWishStartTime());
        vo.setWishEndTime(semester.getWishEndTime());
        vo.setPublishTime(semester.getPublishTime());
        vo.setR1DropDeadline(semester.getR1DropDeadline());
        vo.setForceAdjust(config.isForceAdjust() || !Integer.valueOf(0).equals(semester.getForceAdjust()));
        vo.setMaxWishes(config.getMaxWishes());
        vo.setPointsBudget(config.getPointsBudget());
        // 学分上限与抽签落库口径保持一致，供填报页展示「超出上限」提示
        vo.setCreditLimit(BigDecimal.valueOf(properties.getSelection().getMaxCredit()));
        vo.setPointsUsed(used);
        vo.setPointsRemain(Math.max(config.getPointsBudget() - used, 0));
        vo.setMyWishCount(wishes.size());
        vo.setRound2(round == 2);
        vo.setDrawMode(semester.isAutoDraw() ? DRAW_MODE_AUTO : DRAW_MODE_MANUAL);
        // 自动模式下「填报截止时刻」就是出结果时刻，学生据此判断何时回来看结果
        vo.setAutoDrawAt(semester.isAutoDraw() ? semester.getWishEndTime() : null);
        // 历史学期只读：前端据此隐藏全部阶段操作，只保留批次记录
        String archivedReason = archivedReason(semester);
        vo.setReadOnly(archivedReason != null);
        vo.setReadOnlyReason(archivedReason);
        return vo;
    }

    /**
     * 学生端结果视图（含可退选判定）。
     *
     * <p>两个容易踩坑的口径：</p>
     * <ul>
     *   <li><b>CLOSED 仍要能回看</b>：本轮结束后 {@code phase.roundNo()} 已无意义，
     *       改为按「实际存在的批次」取轮次（有 R2 看 R2，否则回落 R1）；</li>
     *   <li><b>未公布不返回明细</b>：抽签完成到公布之间存在时间窗，
     *       提前回明细等于泄题，因此 published=false 时直接返回空壳。</li>
     * </ul>
     *
     * <p>退选资格是三个条件的与：处于 R1_PUBLISHED、未过退选截止时间、且没有任何一门
     * 课程被标记为禁退（{@code dropLocked}）。任一不满足即不可退。</p>
     */
    @Override
    public LotteryResultVO myResult(Long studentId, Long semesterId, Integer roundNo) {
        // 学生端只读：结果由定时任务推进产出，这里不再触发抽签。
        // 不传学期时沿用当前学期（保留抽签总开关校验）；传学期时允许回看往期，仅读
        Semester semester = semesterId == null ? requireLotterySemester() : loadSemester(semesterId);
        LotteryPhase phase = phaseOf(semester);

        LotteryResultVO vo = new LotteryResultVO();
        vo.setSemesterId(semester.getId());
        vo.setSemesterName(semester.getSemesterName());
        vo.setPhase(phase.name());
        vo.setDropDeadline(semester.getR1DropDeadline());

        // 轮次筛选只列「学生有结果且已公布」的轮次，避免点进去是一张空表
        List<Integer> availableRounds = resultMapper.selectPublishedRounds(semester.getId(), studentId);
        vo.setAvailableRounds(availableRounds);

        // 轮次优先级：显式指定 > 学生有记录的最新一轮 > 当前阶段轮次；
        // 本轮已结束（CLOSED）时再回落到实际存在的最后一批次
        LotteryBatch batch;
        int round;
        if (roundNo != null) {
            round = resolveRound(roundNo, phase);
            batch = findBatch(semester.getId(), round);
        } else if (!availableRounds.isEmpty()) {
            round = availableRounds.get(availableRounds.size() - 1);
            batch = findBatch(semester.getId(), round);
        } else {
            batch = phase == LotteryPhase.CLOSED ? latestBatch(semester.getId()) : null;
            round = batch != null ? batch.getRoundNo() : phase.roundNo();
            if (batch == null) {
                batch = findBatch(semester.getId(), round);
            }
        }
        vo.setRoundNo(round);
        vo.setDropLocked(round == 2);

        // publish_time 是「结果已公布」的权威标记；历史批次缺少该字段时，
        // 对当前学期已公布/已结束的阶段保留兜底，避免旧数据突然不可见
        boolean published = batch != null && (batch.getPublishTime() != null
            || (roundNo == null && (phase.isPublished() || phase == LotteryPhase.CLOSED)));
        vo.setPublished(published);

        // 未公布时不返回明细，避免「抽签完成 → 公布」之间提前泄露结果
        if (!published) {
            vo.setDropAllowed(false);
            return vo;
        }

        vo.setBatchId(batch.getId());
        vo.setSeed(batch.getSeed());

        List<LotteryResult> results = resultMapper.selectDetails(batch.getId(), studentId);
        // 回填排课文本：结果页直接展示上课时间，学生不必再去课表页核对
        Map<Long, String> resultTexts = scheduleTextsByCourse(
            results.stream().map(LotteryResult::getCourseId).distinct().toList(), semester.getId());
        results.forEach(r -> r.setScheduleText(resultTexts.getOrDefault(r.getCourseId(), "暂未排课")));
        vo.setWishResults(results);
        vo.setHitCount((int) results.stream()
            .filter(r -> Integer.valueOf(1).equals(r.getHit())).count());

        // 用联表查询而不是 MP 单表查询：结果页要展示课程名称/编号/学分，
        // 单表查出来的实体这些字段全是 null，前端只能显示空白
        List<CourseSelection> selections = selectionMapper.selectStudentSelections(
                new Page<>(1, 1000), studentId, semester.getId(), Constants.SELECTION_SELECTED, null, null, null, null, null)
            .getRecords();
        // 同样回填排课文本，与志愿结果行保持一致
        Map<Long, String> selectionTexts = scheduleTextsByCourse(
            selections.stream().map(CourseSelection::getCourseId).distinct().toList(), semester.getId());
        selections.forEach(s -> s.setScheduleText(selectionTexts.getOrDefault(s.getCourseId(), "暂未排课")));
        vo.setSelections(selections);

        boolean anyLocked = selections.stream()
            .anyMatch(s -> Constants.DROP_LOCKED == (s.getDropLocked() == null ? 0 : s.getDropLocked()));
        // 往期学期一律只读：阶段字段可能停留在旧值，不能据此放开退选
        boolean history = !Integer.valueOf(1).equals(semester.getIsCurrent());
        boolean dropAllowed = !history && phase == LotteryPhase.R1_PUBLISHED
            && (semester.getR1DropDeadline() == null || !LocalDateTime.now().isAfter(semester.getR1DropDeadline()));
        vo.setDropAllowed(dropAllowed && !anyLocked);
        return vo;
    }

    /**
     * 志愿草稿体检：只读不落库，用于提交前告诉学生「哪些填了也中不了、为什么」。
     *
     * <p>结果刻意分成两类，语义不同：</p>
     * <ul>
     *   <li><b>硬阻断</b>（{@link #fillHardBlocks}）——该志愿<b>必然</b>不中签：
     *       课程下架/停开、非本学期、已选、单科学分超限、已占学分已满、
     *       与已选课程冲突、R2 已无余量；</li>
     *   <li><b>软警告</b>——<b>可能</b>不中签：与其它志愿时段重叠、志愿合计学分超上限。
     *       软警告按「志愿序」顺序累加判断：算法按志愿序投档，靠前的先中签，
     *       后面的才会因名额/冲突/学分不足而降级。</li>
     * </ul>
     *
     * <p>草稿为空时返回带学分上限的空壳，前端可直接渲染「还没填志愿」。</p>
     */
    @Override
    public LotteryPrecheckVO precheck(LotteryPrecheckDTO dto, Long studentId) {
        Semester semester = requireLotterySemester();
        LotteryPhase phase = phaseOf(semester);
        int round = resolveRound(dto.getRoundNo(), phase);

        List<LotteryWishSubmitDTO.WishItem> drafts = dto.getDraftWishes() == null
            ? List.of() : dto.getDraftWishes();
        LotteryPrecheckVO vo = new LotteryPrecheckVO();
        vo.setCreditLimit(BigDecimal.valueOf(properties.getSelection().getMaxCredit()));
        if (drafts.isEmpty()) {
            return vo;
        }

        Set<Long> courseIds = drafts.stream()
            .map(LotteryWishSubmitDTO.WishItem::getCourseId)
            .filter(Objects::nonNull)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, Course> courseById = loadCourses(courseIds);
        Map<Long, List<CourseSchedule>> schedulesByCourse = loadSchedules(
            new ArrayList<>(courseIds), semester.getId());
        StudentContext context = loadStudentContext(studentId, semester.getId());

        // 按志愿序累加学分：一旦超上限，后续志愿标注「不会全部中签」
        List<LotteryWishSubmitDTO.WishItem> ordered = new ArrayList<>(drafts);
        ordered.sort(Comparator.comparingInt(item ->
            item.getPriority() == null ? Integer.MAX_VALUE : item.getPriority()));

        BigDecimal creditLimit = BigDecimal.valueOf(properties.getSelection().getMaxCredit());
        BigDecimal accumulated = BigDecimal.ZERO;
        Map<Long, LotteryCourseVO> voByCourse = new LinkedHashMap<>();

        for (LotteryWishSubmitDTO.WishItem item : ordered) {
            Course course = courseById.get(item.getCourseId());
            if (course == null) {
                continue;
            }
            BigDecimal credit = course.getCredit() == null ? BigDecimal.ZERO : course.getCredit();
            accumulated = accumulated.add(credit);

            LotteryCourseVO courseVO = new LotteryCourseVO();
            courseVO.setId(course.getId());
            courseVO.setCourseCode(course.getCourseCode());
            courseVO.setCourseName(course.getCourseName());
            courseVO.setCourseType(course.getCourseType());
            courseVO.setCredit(credit);
            courseVO.setCapacity(course.getMaxCapacity());
            courseVO.setRemainingSeat(remainingSeat(course));
            courseVO.setSchedules(toSlotVOs(schedulesByCourse.get(course.getId())));

            fillHardBlocks(courseVO, course, semester, phase, round, context,
                schedulesByCourse.getOrDefault(course.getId(), List.of()));

            // 软约束一：与其它草稿志愿时段重叠（只提示，不阻断）
            for (LotteryWishSubmitDTO.WishItem other : ordered) {
                if (Objects.equals(other.getCourseId(), item.getCourseId())) {
                    continue;
                }
                Course otherCourse = courseById.get(other.getCourseId());
                if (otherCourse == null) {
                    continue;
                }
                if (conflicts(schedulesByCourse.get(course.getId()),
                    schedulesByCourse.get(otherCourse.getId()))) {
                    courseVO.getSoftWarnings().add(new LotteryCourseVO.Reason(
                        WARN_WISH_TIME_CONFLICT,
                        String.format("与你第 %d 志愿《%s》时段重叠，若其先中签本志愿将自动降级",
                            other.getPriority() == null ? 0 : other.getPriority(),
                            otherCourse.getCourseName()),
                        otherCourse.getId(), otherCourse.getCourseName()));
                }
            }
            // 软约束二：合计学分超上限
            if (accumulated.compareTo(creditLimit) > 0) {
                courseVO.getSoftWarnings().add(new LotteryCourseVO.Reason(
                    WARN_CREDIT_SUM_EXCEED,
                    String.format("所填志愿合计 %s 学分，超出上限 %s，超出部分不会全部中签",
                        accumulated.stripTrailingZeros().toPlainString(),
                        creditLimit.stripTrailingZeros().toPlainString())));
            }
            voByCourse.put(course.getId(), courseVO);
        }

        vo.setCourses(new ArrayList<>(voByCourse.values()));
        vo.setCreditSum(accumulated);
        return vo;
    }

    /**
     * 填报热度（分档 + 总量 + 近一小时新增）。
     *
     * <p>缓存策略是本方法唯一的复杂点：</p>
     * <ul>
     *   <li><b>只缓存聚合结果</b>：{@code courseIds} 为空代表「全量分档统计」，可缓存；
     *       带过滤条件时是明细查询，塞进同一 key 会互相污染，因此不缓存；</li>
     *   <li><b>刻意做快照滞后</b>：热度若实时可见，学生容易集体避开热门课形成羊群效应，
     *       缓存 TTL 由 {@code elective.lottery.hot-cache-seconds} 控制；</li>
     *   <li><b>读写缓存都吞异常</b>：热度只是辅助信息，Redis 抖动不能阻塞填报主流程。</li>
     * </ul>
     *
     * <p>非填报阶段直接返回空对象——此时「热度」没有业务含义，返回真实值反而误导前端。</p>
     */
    @Override
    public LotteryHotVO hot(Integer roundNo, List<Long> courseIds) {
        Semester semester = requireLotterySemester();
        LotteryPhase phase = phaseOf(semester);
        int round = roundNo != null ? roundNo : phase.roundNo();
        LotteryHotVO empty = new LotteryHotVO();
        empty.setDeadline(semester.getWishEndTime());
        if (!phase.isCollecting()) {
            // 非填报阶段没有「填报热度」语义，直接返回空，避免前端误展示
            return empty;
        }

        Set<Long> requested = courseIds == null || courseIds.isEmpty()
            ? Set.of() : new HashSet<>(courseIds);
        // 只缓存「聚合统计」：明细是按 courseIds 过滤的，混在同一 key 里会互相污染
        boolean cacheable = requested.isEmpty();
        String cacheKey = RedisKeys.LOTTERY_HOT + semester.getId() + ":" + round;
        if (cacheable) {
            try {
                String cached = stringRedisTemplate.opsForValue().get(cacheKey);
                if (cached != null && !cached.isBlank()) {
                    return objectMapper.readValue(cached, LotteryHotVO.class);
                }
            } catch (Exception ex) {
                log.warn("[填报热度] 读取缓存失败，回源数据库 semesterId={}, round={}", semester.getId(), round, ex);
            }
        }

        List<Course> courses = courseMapper.selectList(Wrappers.<Course>lambdaQuery()
            .eq(Course::getSemesterId, semester.getId())
            .eq(Course::getStatus, Constants.COURSE_STATUS_NORMAL));
        Map<Long, Integer> wishCounts = loadWishCounts(semester.getId(), round, null);

        LotteryHotVO vo = new LotteryHotVO();
        vo.setUpdatedAt(LocalDateTime.now());
        vo.setDeadline(semester.getWishEndTime());

        int total = 0;
        for (Course course : courses) {
            int wishCount = wishCounts.getOrDefault(course.getId(), 0);
            total += wishCount;
            String level = hotLevel(wishCount, course.getMaxCapacity());
            switch (level) {
                case "LOW" -> vo.getSummary().setLow(vo.getSummary().getLow() + 1);
                case "MEDIUM" -> vo.getSummary().setMedium(vo.getSummary().getMedium() + 1);
                case "HIGH" -> vo.getSummary().setHigh(vo.getSummary().getHigh() + 1);
                case "EXTREME" -> vo.getSummary().setExtreme(vo.getSummary().getExtreme() + 1);
                default -> {
                    // UNKNOWN 不计入任何分档
                }
            }
            if (requested.contains(course.getId())) {
                LotteryHotVO.CourseHot hot = new LotteryHotVO.CourseHot();
                hot.setCourseId(course.getId());
                hot.setCapacity(course.getMaxCapacity());
                hot.setWishCount(wishCount);
                hot.setLevel(level);
                hot.setRatio(ratio(wishCount, course.getMaxCapacity()));
                vo.getCourses().add(hot);
            }
        }
        vo.getSummary().setTotalWishCount(total);
        Long recent = wishMapper.selectCount(Wrappers.<CourseWish>lambdaQuery()
            .eq(CourseWish::getSemesterId, semester.getId())
            .eq(CourseWish::getRoundNo, round)
            .ge(CourseWish::getCreateTime, LocalDateTime.now().minusHours(1)));
        vo.getSummary().setNewWishLastHour(recent == null ? 0 : recent.intValue());

        // 快照缓存：热度是小时级变化，同时刻意滞后，压制「全员避开同一批课」的羊群效应
        if (cacheable) {
            try {
                stringRedisTemplate.opsForValue().set(cacheKey,
                    objectMapper.writeValueAsString(vo),
                    Duration.ofSeconds(properties.getLottery().getHotCacheSeconds()));
            } catch (Exception ex) {
                log.warn("[填报热度] 写入缓存失败，本次直接返回实时值", ex);
            }
        }
        return vo;
    }

    @Override
    public SelectionResultVO drop(Long courseId) {
        // 退选逻辑完全复用选课服务：软删除 + 计数同步都在 dropCourse 内，
        // 抽签只是在此之上增加了「阶段 + 禁退 + R1 退选窗口」三道闸门
        // （见 CourseSelectionServiceImpl#dropCourse）
        return selectionService.dropCourse(courseId);
    }

    // ==================================================================
    // 管理端：阶段控制
    // ==================================================================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Semester openR1(Long semesterId, LocalDateTime wishStart, LocalDateTime wishEnd, String reason) {
        requireAdmin();
        Semester semester = loadSemester(semesterId);
        requireWritableSemester(semester);
        // 通道未开启时不允许开启填报，避免「页面显示填报中但保存被拒」的错乱
        requireChannelOpen();
        BusinessException.throwIf(!properties.getLottery().isEnabled(),
            ResultCode.LOTTERY_PHASE_INVALID, "抽签功能已关闭（elective.lottery.enabled=false）");

        LotteryPhase phase = phaseOf(semester);
        BusinessException.throwIf(phase != LotteryPhase.IDLE && phase != LotteryPhase.CLOSED,
            ResultCode.LOTTERY_PHASE_INVALID, "当前阶段不能开启 R1 填报（需为 IDLE 或 CLOSED）");

        // 已有生效批次说明这是「重开一轮」：旧官方结果会被作废，必须留下书面原因，
        // 不能再像以前那样静默覆盖，否则审计上无法解释哪一次才是最终结果
        Long activeCount = batchMapper.selectCount(Wrappers.<LotteryBatch>lambdaQuery()
            .eq(LotteryBatch::getSemesterId, semesterId)
            .eq(LotteryBatch::getStatus, LotteryBatch.STATUS_EFFECTIVE));
        boolean hasActiveBatches = activeCount != null && activeCount > 0;
        if (hasActiveBatches) {
            requireReason(reason, "重新开启一轮必须填写原因（不少于 2 个字符）");
        }
        // 截止时间必填：它是「何时自动截止/出结果」的唯一依据。
        // 允许为空会写出 wish_end_time = null 的填报轮次——自动模式下 autoDrawAt 为空，
        // 永远不会触发截止，学生端也只显示「填报开始」而看不到何时结束。
        LocalDateTime now = LocalDateTime.now();
        BusinessException.throwIf(wishEnd == null, ResultCode.PARAM_ERROR, "请选择填报截止时间");
        BusinessException.throwIf(!wishEnd.isAfter(now), ResultCode.PARAM_ERROR,
            "填报截止时间必须晚于当前时间");
        LocalDateTime start = wishStart == null ? now : wishStart;
        // 开始时间早于当前会写出「昨天开始」的填报窗口：阶段已经切到填报中，
        // 学生端也只能看到一个已经过去的开始时间，事后无法解释，也无法在前端修正
        BusinessException.throwIf(start.isBefore(now), ResultCode.PARAM_ERROR,
            "填报开始时间不能早于当前时间");
        // 相等会得到零长度填报窗口：学生端倒计时立刻结束，但阶段仍停在填报中
        BusinessException.throwIf(!wishEnd.isAfter(start),
            ResultCode.PARAM_ERROR, "填报截止时间必须晚于开始时间");

        semesterService.update(Wrappers.<Semester>lambdaUpdate()
            .eq(Semester::getId, semesterId)
            .set(Semester::getSelectionMode, SelectionMode.LOTTERY.name())
            .set(Semester::getLotteryPhase, LotteryPhase.R1_COLLECTING.name())
            .set(Semester::getWishStartTime, start)
            .set(Semester::getWishEndTime, wishEnd)
            .set(Semester::getPublishTime, null)
            .set(Semester::getR1DropDeadline, null)
            // 重新开启一轮（含 CLOSED → R1_COLLECTING）时把学期状态拉回「选课中」
            .set(Semester::getStatus, Constants.SEMESTER_STATUS_SELECTING)
            .set(Semester::getForceAdjust, properties.getLottery().isForceAdjust() ? 1 : 0));

        // 重开一轮时立即作废旧一轮的全部生效批次（R1/R2），
        // 而不是等到下一次抽签才覆盖——否则「旧结果仍然有效」的窗口无法解释
        if (hasActiveBatches) {
            supersedeEffectiveBatches(semesterId, null, reason.trim(), currentUsername());
        }
        log.info("[抽签] 开启 R1 填报 semesterId={}, start={}, end={}, 重开={}, 原因={}",
            semesterId, start, wishEnd, hasActiveBatches, hasActiveBatches ? reason.trim() : "-");
        publishTimelineChanged(semesterId, "OPEN_R1");
        return semesterService.getById(semesterId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Semester lock(Long semesterId) {
        requireAdmin();
        Semester semester = loadSemester(semesterId);
        requireWritableSemester(semester);
        BusinessException.throwIf(!phaseOf(semester).isCollecting(),
            ResultCode.LOTTERY_PHASE_INVALID, "当前不在填报阶段，无需截止");
        Semester locked = lockInternal(semesterId);
        // 提前截止后 AUTO 模式应立即出结果，通知调度器重新排期
        publishTimelineChanged(semesterId, "LOCK");
        return locked;
    }

    /**
     * 重新开放本轮填报。
     *
     * <p><b>为什么需要它</b>：{@code *_LOCKED} 是阶段机里唯一「只能往前走」的状态——
     * {@code draw} 要求有志愿、{@code revert} 只接受 {@code *_DRAWING}、
     * {@code openR2} 只接受 {@code R1_PUBLISHED}。一旦本轮没有志愿（R1 已满足需求时
     * R2 零志愿很常见），管理员会被彻底卡死。补一个受限回退口，比让运维直接改库安全。</p>
     *
     * <p>不引入批次的清理：{@code *_LOCKED} 下本轮不可能存在批次，
     * 已抽签的情况只能先 {@code revert} 回到 LOCKED 再重新开放。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Semester reopen(Long semesterId, LocalDateTime wishEnd) {
        requireAdmin();
        Semester semester = loadSemester(semesterId);
        requireWritableSemester(semester);
        requireChannelOpen();
        LotteryPhase phase = phaseOf(semester);
        BusinessException.throwIf(phase != LotteryPhase.R1_LOCKED && phase != LotteryPhase.R2_LOCKED,
            ResultCode.LOTTERY_PHASE_INVALID, "仅「已截止待抽签」的轮次可重新开放填报");

        // 重新开放同样要求明确截止时间：否则「开放后什么时候再次截止」没有依据
        LocalDateTime now = LocalDateTime.now();
        BusinessException.throwIf(wishEnd == null, ResultCode.PARAM_ERROR, "请选择填报截止时间");
        BusinessException.throwIf(!wishEnd.isAfter(now), ResultCode.PARAM_ERROR,
            "填报截止时间必须晚于当前时间");
        LocalDateTime end = wishEnd;

        LotteryPhase collecting = phase.roundNo() == 1
            ? LotteryPhase.R1_COLLECTING : LotteryPhase.R2_COLLECTING;
        // 带原阶段作为条件，避免与自动推进并发时把阶段改花
        semesterService.update(Wrappers.<Semester>lambdaUpdate()
            .eq(Semester::getId, semesterId)
            .eq(Semester::getLotteryPhase, phase.name())
            .set(Semester::getLotteryPhase, collecting.name())
            .set(Semester::getWishStartTime, now)
            .set(Semester::getWishEndTime, end));
        log.warn("[抽签] 重新开放填报 semesterId={}, {} -> {}, 截止={}",
            semesterId, phase, collecting, end);
        publishTimelineChanged(semesterId, "REOPEN");
        return semesterService.getById(semesterId);
    }

    /**
     * 调整本轮填报截止时间（不改变阶段）。
     *
     * <p>只允许 {@code R*_COLLECTING}：此时轮次已经开始，改开始时间没有意义，
     * 只允许把截止时间顺延或提前。自动模式下会重新排期，到新截止时间再推进。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Semester updateWishEnd(Long semesterId, LocalDateTime wishEnd) {
        requireAdmin();
        Semester semester = loadSemester(semesterId);
        requireWritableSemester(semester);
        LotteryPhase phase = phaseOf(semester);
        BusinessException.throwIf(!phase.isCollecting(), ResultCode.LOTTERY_PHASE_INVALID,
            "仅「填报中」的轮次可修改截止时间");

        LocalDateTime now = LocalDateTime.now();
        BusinessException.throwIf(wishEnd == null, ResultCode.PARAM_ERROR, "请选择填报截止时间");
        BusinessException.throwIf(!wishEnd.isAfter(now), ResultCode.PARAM_ERROR,
            "填报截止时间必须晚于当前时间");
        LocalDateTime start = semester.getWishStartTime();
        BusinessException.throwIf(start != null && !wishEnd.isAfter(start), ResultCode.PARAM_ERROR,
            "填报截止时间必须晚于开始时间");

        semesterService.update(Wrappers.<Semester>lambdaUpdate()
            .eq(Semester::getId, semesterId)
            .eq(Semester::getLotteryPhase, phase.name())
            .set(Semester::getWishEndTime, wishEnd));
        log.info("[抽签] 调整填报截止时间 semesterId={}, phase={}, 新截止={}",
            semesterId, phase, wishEnd);
        // 截止时间变了，自动推进的定时任务需要按新时间重排
        publishTimelineChanged(semesterId, "WISH_END_UPDATED");
        return semesterService.getById(semesterId);
    }

    /**
     * 截止填报（不含权限校验，供自动执行复用）。
     *
     * <p>幂等：阶段已不是 {@code *_COLLECTING} 时直接返回，不做任何写入。
     * 更新语句带上原阶段作为条件，避免并发重复截止。</p>
     */
    private Semester lockInternal(Long semesterId) {
        Semester semester = loadSemester(semesterId);
        LotteryPhase phase = phaseOf(semester);
        if (!phase.isCollecting()) {
            return semester;
        }
        LotteryPhase locked = phase == LotteryPhase.R1_COLLECTING
            ? LotteryPhase.R1_LOCKED : LotteryPhase.R2_LOCKED;
        semesterService.update(Wrappers.<Semester>lambdaUpdate()
            .eq(Semester::getId, semesterId)
            .eq(Semester::getLotteryPhase, phase.name())
            .set(Semester::getLotteryPhase, locked.name())
            .set(Semester::getWishEndTime, LocalDateTime.now()));
        log.info("[抽签] 截止填报 semesterId={}, phase={}", semesterId, locked);
        return semesterService.getById(semesterId);
    }

    @Override
    public LotteryBatch draw(Long semesterId) {
        requireAdmin();
        return drawInternal(semesterId);
    }

    /**
     * 执行抽签（不含权限校验，供自动执行复用）。
     *
     * <p>仍以 {@link RedisKeys#LOTTERY_DRAW_LOCK} 保证同一轮只有一个执行者：
     * 自动推进与管理员手点可能同时到达，锁冲突时抛出「正在执行」。</p>
     */
    private LotteryBatch drawInternal(Long semesterId) {
        Semester semester = loadSemester(semesterId);
        requireWritableSemester(semester);
        LotteryPhase phase = phaseOf(semester);
        boolean round1 = phase == LotteryPhase.R1_LOCKED;
        boolean round2 = phase == LotteryPhase.R2_LOCKED;
        BusinessException.throwIf(!round1 && !round2, ResultCode.LOTTERY_PHASE_INVALID,
            "请先截止填报，再执行抽签");
        int round = round1 ? 1 : 2;

        String lockKey = RedisKeys.LOTTERY_DRAW_LOCK + semesterId + ":" + round;
        String token = UUID.randomUUID().toString();
        Boolean locked = stringRedisTemplate.opsForValue()
            .setIfAbsent(lockKey, token, Duration.ofSeconds(properties.getLottery().getDrawLockSeconds()));
        BusinessException.throwIf(!Boolean.TRUE.equals(locked),
            ResultCode.SYSTEM_BUSY, "本轮抽签正在执行，请稍后刷新");

        LotteryPhase drawing = round1 ? LotteryPhase.R1_DRAWING : LotteryPhase.R2_DRAWING;
        try {
            setPhase(semesterId, drawing);
            LotteryBatch batch = executeDraw(semester, round);
            log.info("[抽签] 完成 semesterId={}, round={}, 参与={}, 志愿={}, 中签={}, 满足率={}%",
                semesterId, round, batch.getParticipantCount(), batch.getWishCount(),
                batch.getHitCount(), batch.getSatisfyRate());
            return batch;
        } catch (RuntimeException ex) {
            // 失败回退到 LOCKED，允许修正数据后重跑
            setPhase(semesterId, round1 ? LotteryPhase.R1_LOCKED : LotteryPhase.R2_LOCKED);
            throw ex;
        } finally {
            releaseDrawLock(lockKey, token);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Semester publish(Long semesterId) {
        requireAdmin();
        return publishInternal(semesterId);
    }

    /**
     * 公布结果（不含权限校验，供自动执行复用）。
     *
     * <p>注意：自动执行路径通过 {@code TransactionTemplate} 调用本方法，
     * 否则同类自调用会绕过 Spring 代理导致 {@code @Transactional} 失效。</p>
     */
    private Semester publishInternal(Long semesterId) {
        Semester semester = loadSemester(semesterId);
        requireWritableSemester(semester);
        LotteryPhase phase = phaseOf(semester);
        BusinessException.throwIf(phase != LotteryPhase.R1_DRAWING && phase != LotteryPhase.R2_DRAWING,
            ResultCode.LOTTERY_PHASE_INVALID, "请先执行抽签，再公布结果");
        int round = phase.roundNo();
        LotteryBatch batch = findBatch(semesterId, round);
        BusinessException.throwIf(batch == null, ResultCode.LOTTERY_BATCH_NOT_FOUND);

        LocalDateTime now = LocalDateTime.now();
        LotteryPhase published = round == 1 ? LotteryPhase.R1_PUBLISHED : LotteryPhase.R2_PUBLISHED;
        var update = Wrappers.<Semester>lambdaUpdate()
            .eq(Semester::getId, semesterId)
            .eq(Semester::getLotteryPhase, phase.name())
            .set(Semester::getLotteryPhase, published.name())
            .set(Semester::getPublishTime, now);
        if (round == 1 && semester.getR1DropDeadline() == null) {
            // 未配置退选截止时给一个明确的默认值，而不是「永久可退」——
            // 永久可退会让 R2 名额始终无法稳定下来
            update.set(Semester::getR1DropDeadline, now.plusDays(2));
        }
        // 带原阶段作为 CAS 条件：自动推进与管理员手点并发时，只有一个请求能公布，
        // 失败的请求不能继续给批次盖章，否则会出现「阶段没变但批次显示已公布」
        boolean updated = semesterService.update(update);
        BusinessException.throwIf(!updated, ResultCode.LOTTERY_PHASE_INVALID,
            "阶段已被其它操作变更，请刷新后重试");

        // 批次级公布信息：历史留档里能区分「抽完但未公布」和「已正式公布」，
        // 也是审计判断哪一次结果对外生效的直接证据
        batchMapper.update(null, Wrappers.<LotteryBatch>lambdaUpdate()
            .eq(LotteryBatch::getId, batch.getId())
            .set(LotteryBatch::getPublishTime, now)
            .set(LotteryBatch::getPublishBy, currentUsername()));

        // 抽签结果已落库，重算一次已选人数，保证「我的选课 / 课程列表」看到一致的余量
        try {
            selectionService.syncSelectionCount();
        } catch (Exception ex) {
            // 重算只是兜底，失败不影响结果落库；管理员可在课程管理页手动重算
            log.warn("[抽签] 公布后重算已选人数失败 semesterId={}", semesterId, ex);
        }
        log.info("[抽签] 公布结果 semesterId={}, round={}, batchId={}", semesterId, round, batch.getId());
        return semesterService.getById(semesterId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Semester updateDrawMode(Long semesterId, String mode) {
        requireAdmin();
        Semester semester = loadSemester(semesterId);
        requireWritableSemester(semester);
        String normalized = DRAW_MODE_MANUAL.equalsIgnoreCase(mode) ? DRAW_MODE_MANUAL : DRAW_MODE_AUTO;
        semesterService.update(Wrappers.<Semester>lambdaUpdate()
            .eq(Semester::getId, semesterId)
            .set(Semester::getDrawMode, normalized));
        log.info("[抽签] 切换执行方式 semesterId={}, mode={}", semesterId, normalized);
        publishTimelineChanged(semesterId, "DRAW_MODE");
        return semesterService.getById(semester.getId());
    }

    /**
     * 定时任务入口：扫描所有 {@code AUTO} 模式的学期并推进。 
     *
     * <p>学生端查询已全部去掉推进入口，这里成为 AUTO 模式的唯一主动力；
     * 每个学期复用 {@link #autoAdvance} 的 Redis 锁与阶段判断，
     * 单个学期失败不影响其它学期，下一轮任务自动重试。</p>
     *
     * @return 本次实际发生阶段变化的学期数
     */
    @Override
    public int autoAdvanceByScheduler() {
        if (!properties.getLottery().isEnabled()) {
            return 0;
        }
        // 只扫描 AUTO 模式：MANUAL 模式必须由管理员显式点「抽签 / 公布」
        List<Semester> candidates = semesterService.list(Wrappers.<Semester>lambdaQuery()
            .eq(Semester::getDrawMode, DRAW_MODE_AUTO));
        int advanced = 0;
        for (Semester semester : candidates) {
            try {
                String phaseBefore = semester.getLotteryPhase();
                Semester after = autoAdvance(semester);
                if (after != null && !Objects.equals(phaseBefore, after.getLotteryPhase())) {
                    advanced++;
                }
            } catch (Exception ex) {
                log.warn("[抽签] 定时自动推进失败 semesterId={}", semester.getId(), ex);
            }
        }
        return advanced;
    }

    @Override
    public LocalDateTime nextAutoAdvanceTime() {
        if (!properties.getLottery().isEnabled()) {
            return null;
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime earliest = null;
        for (Semester semester : semesterService.list(Wrappers.<Semester>lambdaQuery()
            .eq(Semester::getDrawMode, DRAW_MODE_AUTO))) {
            // 历史学期不排期：写操作与自动推进都只作用于当前学期
            if (archivedReason(semester) != null) {
                continue;
            }
            LotteryPhase phase = phaseOf(semester);
            // 已截止待开奖：立即需要一次推进
            if (phase == LotteryPhase.R1_LOCKED || phase == LotteryPhase.R2_LOCKED) {
                return now;
            }
            if (!phase.isCollecting() || semester.getWishEndTime() == null) {
                continue;
            }
            LocalDateTime due = semester.getWishEndTime().isAfter(now) ? semester.getWishEndTime() : now;
            if (earliest == null || due.isBefore(earliest)) {
                earliest = due;
            }
        }
        return earliest;
    }

    /** 抽签时间线（截止时间 / 阶段 / 执行方式）变化后通知调度器重新排期 */
    private void publishTimelineChanged(Long semesterId, String reason) {
        applicationEventPublisher.publishEvent(new SemesterLotteryEvent(semesterId, reason));
    }


    /**
     * 自动执行：{@code AUTO} 模式下把「截止 → 抽签 → 公布」推进到位。
     *
     * <p>由定时任务调用，管理端查询可作为兜底；学生端查询不经过这里。
     * 抽签结果由志愿快照 + seed 决定，与触发时刻无关，因此重复调用是幂等的。
     * 为防止多个实例或管理员刷新同时推进，用 {@link RedisKeys#LOTTERY_AUTO_LOCK}
     * 做一次性互斥，抢不到锁的调用直接返回当前状态。</p>
     */
    private Semester autoAdvance(Semester semester) {
        if (semester == null || !semester.isAutoDraw()) {
            return semester;
        }
        // 历史学期绝不能因为「被打开看一眼」而自动推进：
        // 管理端选中旧学期同样会调用状态接口，若不拦住，仅浏览就会触发截止→抽签→公布
        if (archivedReason(semester) != null) {
            return semester;
        }
        LotteryPhase phase = phaseOf(semester);
        LocalDateTime now = LocalDateTime.now();
        boolean deadlineReached = phase.isCollecting()
            && semester.getWishEndTime() != null
            && !now.isBefore(semester.getWishEndTime());
        boolean pendingDraw = phase == LotteryPhase.R1_LOCKED || phase == LotteryPhase.R2_LOCKED;
        if (!deadlineReached && !pendingDraw) {
            return semester;
        }

        String lockKey = RedisKeys.LOTTERY_AUTO_LOCK + semester.getId();
        Boolean acquired = stringRedisTemplate.opsForValue()
            .setIfAbsent(lockKey, UUID.randomUUID().toString(), Duration.ofSeconds(60));
        if (!Boolean.TRUE.equals(acquired)) {
            return semester;
        }
        try {
            // 整段推进都按「系统」记账：operator / publish_by / void_by 均落到 system
            AUTO_ADVANCE_TRIGGER.set(Boolean.TRUE);
            if (deadlineReached) {
                lockInternal(semester.getId());
            }
            LotteryPhase latest = phaseOf(loadSemester(semester.getId()));
            if (latest == LotteryPhase.R1_LOCKED || latest == LotteryPhase.R2_LOCKED) {
                int round = latest.roundNo();
                drawInternal(semester.getId());
                // 同类自调用会绕过事务代理，公布这一步显式开事务
                new TransactionTemplate(transactionManager)
                    .executeWithoutResult(status -> publishInternal(semester.getId()));
                // 自动推进由查询请求触发，没有独立接口调用，@OperationLog 切面不会记录。
                // 不补这条日志，管理员在操作日志里只看到「截止填报」，会误以为抽签/公布被别处改了。
                recordAutoAdvanceLog(semester.getId(), round);
            }
            return loadSemester(semester.getId());
        } catch (Exception ex) {
            // 自动执行失败不影响本次查询：保持当前阶段，下次访问继续重试
            log.warn("[抽签] 自动出结果失败，将在下次访问时重试 semesterId={}", semester.getId(), ex);
            return semester;
        } finally {
            AUTO_ADVANCE_TRIGGER.remove();
            stringRedisTemplate.delete(lockKey);
        }
    }

    /**
     * 记录自动推进（截止 → 抽签 → 公布）的系统日志。
     *
     * <p>自动执行由任意一次查询触发，没有对应的接口调用，{@code @OperationLog} 切面自然不会记录。
     * 补这条日志后，管理员在「操作日志」里能看到是哪一轮被系统自动跑完，
     * 不必再怀疑是「结束本轮选课」之类的操作改动了后续轮次。</p>
     */
    private void recordAutoAdvanceLog(Long semesterId, int round) {
        try {
            SysLog sysLog = new SysLog();
            sysLog.setUsername("system");
            sysLog.setModule("抽签管理");
            sysLog.setOperation(round == 2 ? "系统自动完成 R2 抽签公布" : "系统自动完成 R1 抽签公布");
            sysLog.setMethod("AUTO");
            sysLog.setRequestUri("/internal/lottery/" + semesterId + "/auto-advance");
            sysLog.setRequestParam("semesterId=" + semesterId + ", round=" + round);
            sysLog.setSuccess(1);
            sysLog.setCreateTime(LocalDateTime.now());
            sysLogService.saveAsync(sysLog);
        } catch (Exception ex) {
            log.warn("[抽签] 自动执行日志写入失败 semesterId={}", semesterId, ex);
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Semester openR2(Long semesterId, LocalDateTime wishEnd) {
        requireAdmin();
        Semester semester = loadSemester(semesterId);
        requireWritableSemester(semester);
        requireChannelOpen();
        LotteryPhase phase = phaseOf(semester);
        BusinessException.throwIf(phase != LotteryPhase.R1_PUBLISHED,
            ResultCode.LOTTERY_PHASE_INVALID, "仅 R1 结果公布后可开启 R2 填报");

        // 与 R1 一致：截止时间必填，不再静默兜底「次日此刻」——
        // 兜底会让管理员误以为按自己选择的时间截止，实际却在 24 小时后才出结果。
        LocalDateTime now = LocalDateTime.now();
        BusinessException.throwIf(wishEnd == null, ResultCode.PARAM_ERROR, "请选择填报截止时间");
        BusinessException.throwIf(!wishEnd.isAfter(now), ResultCode.PARAM_ERROR,
            "R2 填报截止时间必须晚于当前时间");
        LocalDateTime end = wishEnd;

        // 开启 R2 视为「关闭 R1 退选窗口」：把截止时刻收敛到当前，避免已退选名额继续变化
        LocalDateTime deadline = semester.getR1DropDeadline();
        LocalDateTime effectiveDeadline = deadline == null || deadline.isAfter(now) ? now : deadline;

        semesterService.update(Wrappers.<Semester>lambdaUpdate()
            .eq(Semester::getId, semesterId)
            .set(Semester::getLotteryPhase, LotteryPhase.R2_COLLECTING.name())
            .set(Semester::getWishStartTime, now)
            .set(Semester::getWishEndTime, end)
            .set(Semester::getR1DropDeadline, effectiveDeadline));
        log.info("[抽签] 开启 R2 填报 semesterId={}, end={}, R1退选截止={}", semesterId, end, effectiveDeadline);
        publishTimelineChanged(semesterId, "OPEN_R2");
        return semesterService.getById(semesterId);
    }

    /**
     * 恢复 R2 流程（{@code CLOSED} → {@code R2_COLLECTING}）。
     *
     * <p><b>为什么需要它</b>：R1 公布后「结束本轮选课」与「开启 R2 填报」两个按钮同时出现，
     * 误点结束会把学期直接置为终态，而 {@code openR2} 只接受 {@code R1_PUBLISHED}，
     * 此时除了重开 R1 没有任何补救口，等于把第二轮机白白作废。</p>
     *
     * <p><b>为什么以批次而不是阶段判断</b>：{@code CLOSED} 不记录结束在哪一轮。
     * 取「最后一次执行的批次」：最新是 R1 才允许恢复；若最新是 R2，说明两轮都已完成，
     * 恢复会覆盖已生效的最终结果，应走回滚而不是恢复。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Semester resumeR2(Long semesterId, LocalDateTime wishEnd) {
        requireAdmin();
        Semester semester = loadSemester(semesterId);
        requireWritableSemester(semester);
        requireChannelOpen();
        LotteryPhase phase = phaseOf(semester);
        BusinessException.throwIf(phase != LotteryPhase.CLOSED,
            ResultCode.LOTTERY_PHASE_INVALID, "仅「已结束」的学期可恢复 R2 流程");

        LotteryBatch latest = latestExecutedBatch(semesterId);
        BusinessException.throwIf(latest == null,
            ResultCode.LOTTERY_BATCH_NOT_FOUND, "R1 尚未完成抽签，无法恢复 R2 流程");
        BusinessException.throwIf(latest.getRoundNo() != 1,
            ResultCode.LOTTERY_PHASE_INVALID, "R2 已执行过，如需重跑请先回滚 R2 结果");

        LocalDateTime now = LocalDateTime.now();
        BusinessException.throwIf(wishEnd == null, ResultCode.PARAM_ERROR, "请选择填报截止时间");
        BusinessException.throwIf(!wishEnd.isAfter(now), ResultCode.PARAM_ERROR,
            "R2 填报截止时间必须晚于当前时间");

        // 与正常开启 R2 一致：关闭 R1 退选窗口，避免恢复期间名额继续变化
        LocalDateTime deadline = semester.getR1DropDeadline();
        LocalDateTime effectiveDeadline = deadline == null || deadline.isAfter(now) ? now : deadline;

        semesterService.update(Wrappers.<Semester>lambdaUpdate()
            .eq(Semester::getId, semesterId)
            .eq(Semester::getLotteryPhase, LotteryPhase.CLOSED.name())
            .set(Semester::getLotteryPhase, LotteryPhase.R2_COLLECTING.name())
            .set(Semester::getWishStartTime, now)
            .set(Semester::getWishEndTime, wishEnd)
            .set(Semester::getR1DropDeadline, effectiveDeadline)
            // 结束选课时学期被置为「已结束」，恢复后必须拉回「选课中」，
            // 否则学生端仍会显示学期已结束、无法填报
            .set(Semester::getStatus, Constants.SEMESTER_STATUS_SELECTING));
        log.warn("[抽签] 恢复 R2 流程 semesterId={}, 截止={}", semesterId, wishEnd);
        publishTimelineChanged(semesterId, "RESUME_R2");
        return semesterService.getById(semesterId);
    }

    /**
     * 回滚本轮抽签（仅在结果公布前可用）。
     *
     * <p>为什么用 {@link TransactionTemplate} 而不是方法上的 {@code @Transactional}：
     * 数据回滚与阶段回退的边界不同——作废批次、重置选课、校正计数必须原子完成
     * （否则会出现「批次已作废但选课还在」的脏数据）；而阶段字段是独立的一行更新，
     * 放在同一事务里会让阶段回退也受长事务影响。手动事务把「重活」圈在一起，
     * 阶段回退单独执行。</p>
     *
     * <p>批次<b>不再物理删除</b>：只把 {@code status} 置为 {@code REVERTED} 并记录回滚人/时间，
     * 明细继续挂在原 batchId 下留档；学生看到的「有效结果」由 {@code EFFECTIVE} 过滤。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void revert(Long semesterId, String reason) {
        requireAdmin();
        Semester semester = loadSemester(semesterId);
        requireWritableSemester(semester);
        requireReason(reason, "回滚必须填写原因（不少于 2 个字符）");
        LotteryPhase phase = phaseOf(semester);
        BusinessException.throwIf(phase != LotteryPhase.R1_DRAWING && phase != LotteryPhase.R2_DRAWING,
            ResultCode.LOTTERY_PHASE_INVALID, "仅未公布的本轮结果可回滚");
        int round = phase.roundNo();
        String normalizedReason = normalizeReason(reason);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            revokeActiveBatch(semesterId, round, normalizedReason);
            resetRoundSelections(semesterId, round);
            syncSelectedCounts(semesterId);
        });
        setPhase(semesterId, round == 1 ? LotteryPhase.R1_LOCKED : LotteryPhase.R2_LOCKED);
        log.warn("[抽签] 已回滚（批次留档）semesterId={}, round={}, 原因={}",
            semesterId, round, normalizedReason);
        publishTimelineChanged(semesterId, "REVERT");
    }

    /**
     * 结束本轮选课。
     *
     * <p><b>为什么只能从 {@code *_PUBLISHED} 结束</b>：结果没公布就关闭，学生会以为
     * 「抽签没跑」；抽签没跑完就关闭，本轮数据不完整。因此把 CLOSED 严格定义为
     * 「本轮已完整走完（或明确不办下一轮）」的终态。</p>
     *
     * <p>学期 {@code status} 同步置为已结束，避免抽签阶段已 CLOSED、
     * 学期却仍显示「选课中」的口径不一致。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Semester close(Long semesterId) {
        requireAdmin();
        Semester semester = loadSemester(semesterId);
        LotteryPhase phase = phaseOf(semester);
        BusinessException.throwIf(!phase.isPublished(),
            ResultCode.LOTTERY_PHASE_INVALID, "仅结果已公布的轮次可结束选课");

        semesterService.update(Wrappers.<Semester>lambdaUpdate()
            .eq(Semester::getId, semesterId)
            .eq(Semester::getLotteryPhase, phase.name())
            .set(Semester::getLotteryPhase, LotteryPhase.CLOSED.name())
            .set(Semester::getStatus, Constants.SEMESTER_STATUS_FINISHED));
        log.info("[抽签] 结束本轮选课 semesterId={}, from={}", semesterId, phase);
        return semesterService.getById(semesterId);
    }

    @Override
    public List<LotteryBatch> listBatches(Long semesterId, boolean includeHistory) {
        requireAdmin();
        // 审计视图：默认只给「当前有效」批次，避免日常操作误选历史；
        // 需要追溯时由前端显式打开 includeHistory
        LambdaQueryWrapper<LotteryBatch> query = Wrappers.<LotteryBatch>lambdaQuery()
            .eq(LotteryBatch::getSemesterId, semesterId);
        if (!includeHistory) {
            query.eq(LotteryBatch::getStatus, LotteryBatch.STATUS_EFFECTIVE);
        }
        query.orderByDesc(LotteryBatch::getCreateTime)
            .orderByDesc(LotteryBatch::getId);
        return batchMapper.selectList(query);
    }

    @Override
    public byte[] snapshot(Long batchId) {
        requireAdmin();
        BusinessException.throwIf(batchId == null, ResultCode.PARAM_ERROR);
        LotterySnapshot snapshot = snapshotMapper.selectOne(Wrappers.<LotterySnapshot>lambdaQuery()
            .eq(LotterySnapshot::getBatchId, batchId)
            .last("LIMIT 1"));
        BusinessException.throwIf(snapshot == null, ResultCode.LOTTERY_BATCH_NOT_FOUND,
            "该批次没有输入快照（可能产生于留档升级之前）");
        try (GZIPInputStream gzip = new GZIPInputStream(
            new ByteArrayInputStream(snapshot.getContent()))) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(
                snapshot.getContentSize() == null ? 8192 : snapshot.getContentSize());
            gzip.transferTo(out);
            byte[] json = out.toByteArray();
            // DB 内容被意外改写时立刻暴露，避免拿被污染的「证据」做复算
            BusinessException.throwIf(!sha256Hex(json).equalsIgnoreCase(snapshot.getContentHash()),
                ResultCode.FAIL, "输入快照完整性校验失败，请联系管理员");
            return json;
        } catch (IOException ex) {
            log.error("[抽签] 输入快照解压失败 batchId={}", batchId, ex);
            throw new BusinessException(ResultCode.FAIL, "输入快照解压失败");
        }
    }

    /**
     * 批次报表：按课程聚合中签/调剂数，并统计「零中签学生」。
     *
     * <p>三个统计口径必须说清，否则管理员对账时会对不上：</p>
     * <ul>
     *   <li><b>零中签学生</b>：本批次出现过志愿、但没有任何一条明细 hit=1 的学生
     *       （先按 studentId 去重再判断，同一学生多条未中志愿只算一人）；</li>
     *   <li><b>中签数</b>：明细中 hit=1 的条数，含调剂（调剂也是一次中签）；</li>
     *   <li><b>剩余名额</b>：容量 - 学期当前有效选课数，兜底{@code Math.max(..., 0)}
     *       防止超选后出现负数。</li>
     * </ul>
     *
     * <p>结果按志愿数倒序：管理员最关心的是「抢的人最多的课」。</p>
     */
    @Override
    public LotteryReportVO report(Long batchId) {
        requireAdmin();
        LotteryBatch batch = batchMapper.selectById(batchId);
        BusinessException.throwIf(batch == null, ResultCode.LOTTERY_BATCH_NOT_FOUND);

        LotteryReportVO vo = new LotteryReportVO();
        vo.setBatch(batch);

        // 有快照就按抽签时刻的输入口径出报表：课程容量、志愿数、剩余名额
        // 都可能在此后被修改，直接用当前数据会让历史批次「看起来对不上」
        LotterySnapshot snapshot = snapshotMapper.selectOne(Wrappers.<LotterySnapshot>lambdaQuery()
            .eq(LotterySnapshot::getBatchId, batchId)
            .last("LIMIT 1"));
        SnapshotStats snapshotStats = snapshot == null ? null : loadSnapshotStats(snapshot);
        boolean snapshotBased = snapshotStats != null;
        vo.setSnapshotAvailable(snapshot != null);
        vo.setSnapshotHash(snapshot == null ? null : snapshot.getContentHash());
        vo.setSnapshotSize(snapshot == null ? null : snapshot.getContentSize());
        vo.setSeatBasis(snapshotBased ? "DRAW_SNAPSHOT" : "CURRENT");

        List<LotteryResult> results = resultMapper.selectDetails(batchId, null);
        Map<Long, List<LotteryResult>> byCourse = results.stream()
            .collect(Collectors.groupingBy(LotteryResult::getCourseId));
        Map<Long, Long> hitStudents = results.stream()
            .filter(r -> Integer.valueOf(1).equals(r.getHit()))
            .collect(Collectors.groupingBy(LotteryResult::getStudentId, Collectors.counting()));
        vo.setZeroHitStudents((int) results.stream()
            .map(LotteryResult::getStudentId)
            .distinct()
            .filter(studentId -> !hitStudents.containsKey(studentId))
            .count());

        Map<Long, Course> courseById = courseMapper.selectList(Wrappers.<Course>lambdaQuery()
                .eq(Course::getSemesterId, batch.getSemesterId()))
            .stream().collect(Collectors.toMap(Course::getId, c -> c, (a, b) -> a));
        Map<Long, Integer> wishCounts = loadWishCounts(batch.getSemesterId(), batch.getRoundNo(), null);
        Map<Long, Integer> selectedCounts = loadSelectedCounts(batch.getSemesterId());

        for (Map.Entry<Long, List<LotteryResult>> entry : byCourse.entrySet()) {
            Course course = courseById.get(entry.getKey());
            if (course == null) {
                continue;
            }
            LotteryReportVO.CourseStat stat = new LotteryReportVO.CourseStat();
            stat.setCourseId(course.getId());
            stat.setCourseName(course.getCourseName());
            stat.setCourseType(course.getCourseType());
            stat.setCapacity(snapshotBased
                && snapshotStats.capacityByCourse().containsKey(course.getId())
                ? snapshotStats.capacityByCourse().get(course.getId())
                : course.getMaxCapacity());
            int hitCount = (int) entry.getValue().stream()
                .filter(r -> Integer.valueOf(1).equals(r.getHit())).count();
            stat.setWishCount(snapshotBased
                ? snapshotStats.wishCountByCourse().getOrDefault(course.getId(), 0)
                : wishCounts.getOrDefault(course.getId(), 0));
            stat.setHitCount(hitCount);
            stat.setAdjustCount((int) entry.getValue().stream()
                .filter(r -> Constants.WISH_REASON_ADJUST.equals(r.getReason())).count());
            // 抽签后剩余 = 抽签前快照剩余 - 本批次中签数；取消课程不在快照课程池里，退回当前口径
            stat.setRemainingSeat(snapshotBased
                && snapshotStats.remainingByCourse().containsKey(course.getId())
                ? Math.max(snapshotStats.remainingByCourse().get(course.getId()) - hitCount, 0)
                : Math.max((course.getMaxCapacity() == null ? 0 : course.getMaxCapacity())
                    - selectedCounts.getOrDefault(course.getId(), 0), 0));
            vo.getCourses().add(stat);
        }
        vo.getCourses().sort(Comparator.comparingInt(LotteryReportVO.CourseStat::getWishCount).reversed());
        return vo;
    }

    // ==================================================================
    // 抽签执行：快照 → 算法 → 落库
    // ==================================================================

    /**
     * 执行一轮抽签：取快照 → 纯内存算法 → 落库。
     *
     * <p><b>为什么先算后写</b>：算法是纯内存的（毫秒级），落库才是慢操作。
     * 把算法放在事务之外，可以避免长事务占用数据库连接；
     * 落库阶段再开一个短事务，失败整体回滚，重跑幂等。</p>
     *
     * <p><b>快照口径</b>（口径错一处，抽签结果就不可复现）：</p>
     * <ul>
     *   <li>课程池：只取本学期课程；<b>下架/不可选</b>与<b>未达最低开课人数</b>的课程
     *       不参与投档，报他们的志愿在结果里记 {@code COURSE_CANCELLED}；</li>
     *   <li>剩余名额 = 容量 - 本学期已有效选课数，下限 0（防止超选后出现负数）；</li>
     *   <li>学生已占用时段/学分取自本学期<b>有效</b>选课（含管理员代选），
     *       用于判断新中签是否会与既有课程冲突、是否超学分上限；</li>
     *   <li>整学期排课一次性取回后在内存判冲突，避免逐门查库的 N+1。</li>
     * </ul>
     *
     * <p><b>零志愿不算异常</b>：R1 已满足需求时学生 R2 不再填报，此时仍生成空批次，
     * 让「抽签 → 公布」流程能正常收尾，而不是卡在 LOCKED。</p>
     */
    private LotteryBatch executeDraw(Semester semester, int round) {
        Long semesterId = semester.getId();
        List<CourseWish> wishes = wishMapper.selectWishDetails(semesterId, round, null);
        if (wishes.isEmpty()) {
            // 零志愿不是错误：R1 已满足需求时，学生在 R2 没有理由再填。
            // 生成空批次让本轮能正常「抽签 → 公布」收尾，而不是卡在 LOCKED。
            return persistEmptyBatch(semester, round);
        }

        Set<Long> studentIds = wishes.stream().map(CourseWish::getStudentId)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        Map<Long, Student> studentById = studentMapper.selectBatchIds(studentIds).stream()
            .collect(Collectors.toMap(Student::getId, s -> s, (a, b) -> a));

        List<Course> courses = courseMapper.selectList(Wrappers.<Course>lambdaQuery()
            .eq(Course::getSemesterId, semesterId));
        Map<Long, Course> courseById = courses.stream()
            .collect(Collectors.toMap(Course::getId, c -> c, (a, b) -> a));

        // 整学期排课一次取回，纯内存判冲突（避免 N+1）
        Map<Long, List<Slot>> slotsByCourse = new HashMap<>();
        for (CourseSchedule schedule : scheduleMapper.selectBySemesterId(semesterId)) {
            slotsByCourse.computeIfAbsent(schedule.getCourseId(), key -> new ArrayList<>())
                .add(toSlot(schedule));
        }

        List<CourseSelection> selections = selectionMapper.selectValidSelectionsBySemester(semesterId);
        Map<Long, Integer> selectedCountByCourse = new HashMap<>();
        Map<Long, List<Slot>> occupiedSlots = new HashMap<>();
        for (CourseSelection selection : selections) {
            selectedCountByCourse.merge(selection.getCourseId(), 1, Integer::sum);
            occupiedSlots.computeIfAbsent(selection.getStudentId(), key -> new ArrayList<>())
                .addAll(slotsByCourse.getOrDefault(selection.getCourseId(), List.of()));
        }
        Map<Long, BigDecimal> occupiedCredit = occupiedCredits(selections, courseById);

        Map<Long, Integer> wishCountByCourse = new HashMap<>();
        for (CourseWish wish : wishes) {
            wishCountByCourse.merge(wish.getCourseId(), 1, Integer::sum);
        }

        int minOpen = properties.getLottery().getMinOpenWishCount();
        List<CourseInfo> courseInfos = new ArrayList<>();
        for (Course course : courses) {
            // 状态异常或教务关闭了选课的课程不参与投档，对应志愿记 COURSE_CANCELLED
            if (!Constants.COURSE_STATUS_NORMAL.equals(course.getStatus())
                || !Integer.valueOf(1).equals(course.getSelectable())) {
                continue;
            }
            int wishCount = wishCountByCourse.getOrDefault(course.getId(), 0);
            // 未达最低开课人数 → 本轮停开（该课志愿会得到 COURSE_CANCELLED）
            if (minOpen > 0 && wishCount < minOpen) {
                log.info("[抽签] 课程未达最低开课人数，本轮停开 courseId={}, wishCount={}, minOpen={}",
                    course.getId(), wishCount, minOpen);
                continue;
            }
            int remaining = Math.max(
                (course.getMaxCapacity() == null ? 0 : course.getMaxCapacity())
                    - selectedCountByCourse.getOrDefault(course.getId(), 0), 0);
            courseInfos.add(new CourseInfo(course.getId(), course.getCourseName(),
                course.getCourseType(), course.getDeptId(),
                course.getCredit() == null ? BigDecimal.ZERO : course.getCredit(),
                remaining, slotsByCourse.getOrDefault(course.getId(), List.of())));
        }

        List<StudentInfo> studentInfos = new ArrayList<>();
        for (Long studentId : studentIds) {
            Student student = studentById.get(studentId);
            if (student == null) {
                log.warn("[抽签] 志愿对应的学生已不存在，跳过 studentId={}", studentId);
                continue;
            }
            studentInfos.add(new StudentInfo(student.getId(), student.getDeptId(),
                student.getTotalCredit(), 0,
                occupiedSlots.getOrDefault(studentId, List.of()),
                occupiedCredit.getOrDefault(studentId, BigDecimal.ZERO)));
        }

        List<Wish> algorithmWishes = new ArrayList<>(wishes.size());
        for (CourseWish wish : wishes) {
            if (!studentById.containsKey(wish.getStudentId())) {
                continue;
            }
            algorithmWishes.add(new Wish(wish.getStudentId(), wish.getCourseId(),
                wish.getPriority() == null ? 1 : wish.getPriority(),
                wish.getPoints() == null ? 0 : wish.getPoints(),
                Integer.valueOf(1).equals(wish.getAcceptAdjust())));
        }

        String seed = generateSeed(semesterId, round);
        BigDecimal creditLimit = BigDecimal.valueOf(properties.getSelection().getMaxCredit());
        LotteryAlgorithm algorithm = new LotteryAlgorithm(
            properties.getLottery().getWeightStrategy(), creditLimit);
        // R2 是最后一次统一分配，未中签者强制调剂
        boolean forceAdjust = round == 2 || properties.getLottery().isForceAdjust();
        Outcome outcome = algorithm.allocate(studentInfos, algorithmWishes, courseInfos,
            seed, true, forceAdjust, round);

        LotteryBatch batch = buildBatch(semesterId, round, seed, outcome);
        // 冻结本次抽签的完整输入：课程容量/剩余名额、学生已占用时段/学分、全部志愿。
        // 之后即使课程容量或志愿被修改，也能凭快照 + seed 独立复算，回应申诉与审计
        byte[] snapshotJson = buildSnapshotJson(semester, round, seed, forceAdjust,
            snapshotCourses(courseInfos, courseById), studentInfos, algorithmWishes);
        persistBatch(batch, outcome, semesterId, round, snapshotJson);
        return batch;
    }

    /**
     * 课程快照：在算法入参之外补上 {@code capacity}。
     *
     * <p>算法只需要 {@code remaining}，但报表要展示「名额」，且容量可能在抽签后被调整，
     * 因此快照必须同时冻结容量，历史报告才能与当时口径一致。</p>
     */
    private List<Map<String, Object>> snapshotCourses(List<CourseInfo> courseInfos,
                                                      Map<Long, Course> courseById) {
        List<Map<String, Object>> rows = new ArrayList<>(courseInfos.size());
        for (CourseInfo info : courseInfos) {
            Course course = courseById.get(info.courseId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("courseId", info.courseId());
            row.put("courseName", info.courseName());
            row.put("courseType", info.courseType());
            row.put("deptId", info.deptId());
            row.put("credit", info.credit());
            row.put("capacity", course == null ? null : course.getMaxCapacity());
            row.put("remaining", info.remaining());
            row.put("slots", info.slots());
            rows.add(row);
        }
        return rows;
    }

    private LotteryBatch buildBatch(Long semesterId, int round, String seed, Outcome outcome) {
        LocalDateTime now = LocalDateTime.now();
        LotteryBatch batch = new LotteryBatch();
        batch.setSemesterId(semesterId);
        batch.setRoundNo(round);
        batch.setSeed(seed);
        batch.setWeightStrategy(properties.getLottery().getWeightStrategy());
        batch.setParticipantCount(outcome.participantCount());
        batch.setWishCount(outcome.wishCount());
        batch.setHitCount(outcome.hitCount());
        BigDecimal rate = outcome.participantCount() == 0
            ? BigDecimal.ZERO
            : BigDecimal.valueOf(outcome.hitStudents() * 100.0 / outcome.participantCount())
                .setScale(2, RoundingMode.HALF_UP);
        batch.setSatisfyRate(rate);
        batch.setStartTime(now);
        batch.setEndTime(now);
        batch.setOperator(currentUsername());
        return batch;
    }

    /**
     * 零志愿收尾：生成一个不含明细的空批次。
     *
     * <p><b>为什么不再抛异常</b>：原本零志愿直接报「本轮没有有效志愿」，
     * 而 {@code drawInternal} 的 catch 会把阶段写回 {@code *_LOCKED}；
     * 此时 {@code revert} 只认 {@code *_DRAWING}、{@code openR2} 只认 {@code R1_PUBLISHED}，
     * 整个学期会永久卡在「已截止待抽签」。空批次让「公布」照常可执行，
     * 学生端看到的是「本轮没有志愿记录」，已写入的选课记录不受影响。</p>
     *
     * <p>明细为空，但仍沿用「作废旧批次 → 重置本轮选课 → 写新批次」的顺序，
     * 保证重跑语义与普通抽签一致；旧批次保留为历史，不删除。</p>
     */
    private LotteryBatch persistEmptyBatch(Semester semester, int round) {
        Long semesterId = semester.getId();
        LocalDateTime now = LocalDateTime.now();
        String seed = generateSeed(semesterId, round);
        LotteryBatch batch = new LotteryBatch();
        batch.setSemesterId(semesterId);
        batch.setRoundNo(round);
        batch.setSeed(seed);
        batch.setWeightStrategy(properties.getLottery().getWeightStrategy());
        batch.setParticipantCount(0);
        batch.setWishCount(0);
        batch.setHitCount(0);
        batch.setSatisfyRate(BigDecimal.ZERO);
        batch.setStartTime(now);
        batch.setEndTime(now);
        batch.setOperator(currentUsername());
        // 空批次也留快照：证明「本轮确实没有任何有效志愿」，而不是漏跑
        byte[] snapshotJson = buildSnapshotJson(semester, round, seed,
            round == 2 || properties.getLottery().isForceAdjust(),
            List.of(), List.of(), List.of());

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            prepareNewAttempt(batch, semesterId, round);
            resetRoundSelections(semesterId, round);
            batch.setEndTime(LocalDateTime.now());
            batchMapper.insert(batch);
            saveSnapshot(batch, snapshotJson);
            syncSelectedCounts(semesterId);
        });
        log.warn("[抽签] 第 {} 轮无有效志愿，已生成空批次收尾 batchId={}, attempt={}",
            round, batch.getId(), batch.getAttemptNo());
        return batch;
    }

    /**
     * 落库：作废旧批次（留档）→ 重置本轮选课 → 写新批次 → 写明细 → 校正计数。
     */
    private void persistBatch(LotteryBatch batch, Outcome outcome, Long semesterId, int round,
                              byte[] snapshotJson) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            prepareNewAttempt(batch, semesterId, round);
            resetRoundSelections(semesterId, round);

            batch.setEndTime(LocalDateTime.now());
            batchMapper.insert(batch);
            // 快照与批次、明细同事务落库：任一失败都不会留下「有批次无证据」的半成品
            saveSnapshot(batch, snapshotJson);

            List<LotteryResult> resultRows = new ArrayList<>(outcome.outcomes().size());
            for (WishOutcome wishOutcome : outcome.outcomes()) {
                LotteryResult result = new LotteryResult();
                result.setBatchId(batch.getId());
                result.setStudentId(wishOutcome.studentId());
                result.setCourseId(wishOutcome.courseId());
                result.setWishPriority(wishOutcome.priority());
                result.setPoints(wishOutcome.points());
                result.setHit(wishOutcome.hit() ? 1 : 0);
                result.setReason(wishOutcome.reason());
                result.setRankInCourse(wishOutcome.rankInCourse());
                resultRows.add(result);
            }
            // 分批写入：单条 INSERT 是抽签接口超时的头号原因
            for (int from = 0; from < resultRows.size(); from += RESULT_BATCH_SIZE) {
                resultMapper.insertBatch(
                    resultRows.subList(from, Math.min(from + RESULT_BATCH_SIZE, resultRows.size())));
            }

            LocalDateTime now = LocalDateTime.now();
            Set<Long> affected = new HashSet<>();
            for (Assignment assignment : outcome.assignments()) {
                upsertSelection(semesterId, assignment, now);
                affected.add(assignment.courseId());
            }
            // 名额口径以数据库为准，落库后统一校正 selected_count（含被重置的课程）
            syncSelectedCounts(semesterId);
            log.debug("[抽签] 落库完成 batchId={}, 分配记录={}, 涉及课程={}",
                batch.getId(), outcome.assignments().size(), affected.size());
        });
    }

    /**
     * 写入（或复用）一条中签记录。
     *
     * <p>不能直接 INSERT：{@code uk_student_course_semester} 对「逻辑删除的旧行」同样生效，
     * 而学生退选/重跑都会留下同键旧行。因此必须「有则更新、无则新增」。</p>
     */
    private void upsertSelection(Long semesterId, Assignment assignment, LocalDateTime now) {
        CourseSelection existing = selectionMapper.selectOne(Wrappers.<CourseSelection>lambdaQuery()
            .eq(CourseSelection::getStudentId, assignment.studentId())
            .eq(CourseSelection::getCourseId, assignment.courseId())
            .eq(CourseSelection::getSemesterId, semesterId));
        int dropLocked = assignment.roundNo() == 2 ? Constants.DROP_LOCKED : Constants.DROP_UNLOCKED;

        if (existing == null) {
            CourseSelection selection = new CourseSelection();
            selection.setStudentId(assignment.studentId());
            selection.setCourseId(assignment.courseId());
            selection.setSemesterId(semesterId);
            selection.setSelectTime(now);
            selection.setStatus(Constants.SELECTION_SELECTED);
            selection.setSelectType(assignment.selectType());
            selection.setLotteryRound(assignment.roundNo());
            selection.setDropLocked(dropLocked);
            selectionMapper.insert(selection);
            return;
        }

        if (Constants.SELECTION_SELECTED.equals(existing.getStatus())
            && (existing.getSelectType() == null
                || (!Constants.SELECT_TYPE_LOTTERY.equals(existing.getSelectType())
                    && !Constants.SELECT_TYPE_ADJUST.equals(existing.getSelectType())))) {
            // 该生已通过教务代选等方式占用此课，抽签不应覆盖既有有效记录
            log.warn("[抽签] 学生已存在非抽签选课记录，跳过抽签写入 studentId={}, courseId={}",
                assignment.studentId(), assignment.courseId());
            return;
        }

        selectionMapper.update(null, Wrappers.<CourseSelection>lambdaUpdate()
            .eq(CourseSelection::getId, existing.getId())
            .set(CourseSelection::getStatus, Constants.SELECTION_SELECTED)
            .set(CourseSelection::getSelectTime, now)
            .set(CourseSelection::getDropTime, null)
            .set(CourseSelection::getSelectType, assignment.selectType())
            .set(CourseSelection::getLotteryRound, assignment.roundNo())
            .set(CourseSelection::getDropLocked, dropLocked));
    }

    /** 把本轮抽签记录置为「已退选」，供重跑前清理（不清除行，避免撞唯一键） */
    private void resetRoundSelections(Long semesterId, int round) {
        selectionMapper.update(null, Wrappers.<CourseSelection>lambdaUpdate()
            .eq(CourseSelection::getSemesterId, semesterId)
            .eq(CourseSelection::getLotteryRound, round)
            .in(CourseSelection::getSelectType,
                Constants.SELECT_TYPE_LOTTERY, Constants.SELECT_TYPE_ADJUST)
            .eq(CourseSelection::getStatus, Constants.SELECTION_SELECTED)
            .set(CourseSelection::getStatus, Constants.SELECTION_DROPPED)
            .set(CourseSelection::getDropLocked, Constants.DROP_UNLOCKED)
            .set(CourseSelection::getDropTime, LocalDateTime.now()));
    }

    /**
     * 新批次落库前：作废同轮旧批次并分配抽签次数。
     *
     * <p>旧批次和它的 {@code lottery_result} 明细<b>全部保留</b>，只把状态改为
     * {@code SUPERSEDED}；「当前有效结果」由 {@code status = EFFECTIVE} 唯一确定。</p>
     *
     * <p>次数取 {@code MAX(attempt_no) + 1}：抽签已有 Redis 单写者锁，
     * 同一轮不会并发写入；唯一键 {@code (semester_id, round_no, attempt_no)} 兜底。</p>
     */
    private void prepareNewAttempt(LotteryBatch batch, Long semesterId, int round) {
        String operator = currentUsername();
        // 正常路径下旧批次在回滚/重开时已带原因作废；这里只兜底同轮并发或异常残留，
        // 因此使用可辨识的系统原因，避免出现「无原因覆盖」
        supersedeEffectiveBatches(semesterId, round, "同一轮重跑抽签", operator);
        batch.setAttemptNo(batchMapper.selectMaxAttemptNo(semesterId, round) + 1);
        batch.setStatus(LotteryBatch.STATUS_EFFECTIVE);
        batch.setVoidTime(null);
        batch.setVoidBy(null);
        batch.setVoidReason(null);
        batch.setOperator(operator);
    }

    /**
     * 作废某学期（可限定轮次）的全部生效批次，保留批次与明细供审计。
     *
     * <p>所有作废都必须带原因：重开一轮、回滚、或同轮重跑的兜底。
     * 缺少原因时无法回答「哪一次结果对外生效、为什么被换掉」。</p>
     */
    private void supersedeEffectiveBatches(Long semesterId,
                                           Integer roundNo,
                                           String reason,
                                           String operator) {
        batchMapper.update(null, Wrappers.<LotteryBatch>lambdaUpdate()
            .eq(LotteryBatch::getSemesterId, semesterId)
            .eq(roundNo != null, LotteryBatch::getRoundNo, roundNo)
            .eq(LotteryBatch::getStatus, LotteryBatch.STATUS_EFFECTIVE)
            .set(LotteryBatch::getStatus, LotteryBatch.STATUS_SUPERSEDED)
            .set(LotteryBatch::getVoidTime, LocalDateTime.now())
            .set(LotteryBatch::getVoidBy, operator)
            .set(LotteryBatch::getVoidReason, normalizeReason(reason)));
    }

    /** 把本轮当前有效的批次标记为「已回滚」，保留批次与明细供审计 */
    private void revokeActiveBatch(Long semesterId, int round, String reason) {
        batchMapper.update(null, Wrappers.<LotteryBatch>lambdaUpdate()
            .eq(LotteryBatch::getSemesterId, semesterId)
            .eq(LotteryBatch::getRoundNo, round)
            .eq(LotteryBatch::getStatus, LotteryBatch.STATUS_EFFECTIVE)
            .set(LotteryBatch::getStatus, LotteryBatch.STATUS_REVERTED)
            .set(LotteryBatch::getVoidTime, LocalDateTime.now())
            .set(LotteryBatch::getVoidBy, currentUsername())
            .set(LotteryBatch::getVoidReason, normalizeReason(reason)));
    }

    /** 按数据库真值校正课程已选人数（抽签落库后的统一收口） */
    private void syncSelectedCounts(Long semesterId) {
        List<Course> courses = courseMapper.selectList(Wrappers.<Course>lambdaQuery()
            .eq(Course::getSemesterId, semesterId));
        for (Course course : courses) {
            courseMapper.syncSelectedCount(course.getId());
        }
    }

    // ==================================================================
    // 快照与展示辅助
    // ==================================================================

    /**
     * 生成公开随机种子。
     *
     * <p>种子在公布时对全体学生可见，配合志愿快照即可被第三方独立复算，
     * 这也是「不内定」唯一可验证的证明方式。</p>
     */
    private String generateSeed(Long semesterId, int round) {
        String raw = semesterId + "|" + round + "|" + System.currentTimeMillis()
            + "|" + UUID.randomUUID();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception ex) {
            return UUID.randomUUID().toString().replace("-", "");
        }
    }

    /**
     * 冻结一次抽签的完整算法输入。
     *
     * <p>只有 seed 与统计值无法复算：课程名额、学生已占用时段/学分、志愿都可能
     * 在抽签后被修改。这里直接序列化算法入参（课程池、学生上下文、志愿），
     * 事后用同一份 seed 重跑算法即可逐条对账。</p>
     */
    private byte[] buildSnapshotJson(Semester semester,
                                     int round,
                                     String seed,
                                     boolean forceAdjust,
                                     List<?> courses,
                                     List<StudentInfo> students,
                                     List<Wish> wishes) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("version", 1);
        snapshot.put("semesterId", semester.getId());
        snapshot.put("semesterCode", semester.getSemesterCode());
        snapshot.put("semesterName", semester.getSemesterName());
        snapshot.put("roundNo", round);
        snapshot.put("generatedAt", LocalDateTime.now().toString());
        snapshot.put("seed", seed);
        snapshot.put("weightStrategy", properties.getLottery().getWeightStrategy());
        snapshot.put("creditLimit", properties.getSelection().getMaxCredit());
        snapshot.put("forceAdjust", forceAdjust);
        snapshot.put("minOpenWishCount", properties.getLottery().getMinOpenWishCount());
        snapshot.put("courseCount", courses.size());
        snapshot.put("studentCount", students.size());
        snapshot.put("wishCount", wishes.size());
        snapshot.put("courses", courses);
        snapshot.put("students", students);
        snapshot.put("wishes", wishes);
        try {
            return objectMapper.writeValueAsBytes(snapshot);
        } catch (JsonProcessingException ex) {
            log.error("[抽签] 生成输入快照失败 semesterId={}, round={}", semester.getId(), round, ex);
            throw new BusinessException(ResultCode.FAIL, "抽签输入快照生成失败");
        }
    }

    /** 压缩并落库输入快照（与批次、明细同事务） */
    private void saveSnapshot(LotteryBatch batch, byte[] json) {
        String hash = sha256Hex(json);
        byte[] compressed;
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(1024, json.length / 4));
             GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(json);
            gzip.finish();
            compressed = out.toByteArray();
        } catch (IOException ex) {
            log.error("[抽签] 输入快照压缩失败 batchId={}", batch.getId(), ex);
            throw new BusinessException(ResultCode.FAIL, "抽签输入快照压缩失败");
        }
        LotterySnapshot snapshot = new LotterySnapshot();
        snapshot.setBatchId(batch.getId());
        snapshot.setSemesterId(batch.getSemesterId());
        snapshot.setRoundNo(batch.getRoundNo());
        snapshot.setAttemptNo(batch.getAttemptNo());
        snapshot.setContent(compressed);
        snapshot.setContentHash(hash);
        snapshot.setContentSize(json.length);
        snapshot.setCreateTime(LocalDateTime.now());
        snapshotMapper.insert(snapshot);
    }

    private String sha256Hex(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(data);
            StringBuilder hex = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    /** 快照里报表需要的口径：抽签时容量、抽签前剩余名额、各课程志愿数 */
    private record SnapshotStats(Map<Long, Integer> capacityByCourse,
                                 Map<Long, Integer> remainingByCourse,
                                 Map<Long, Integer> wishCountByCourse) {
    }

    /** 读取快照统计口径；快照损坏时返回 {@code null}，报表退回当前数据口径 */
    private SnapshotStats loadSnapshotStats(LotterySnapshot snapshot) {
        if (snapshot.getContent() == null) {
            return null;
        }
        Map<Long, Integer> capacity = new HashMap<>();
        Map<Long, Integer> remaining = new HashMap<>();
        Map<Long, Integer> wishCounts = new HashMap<>();
        try (GZIPInputStream gzip = new GZIPInputStream(
            new ByteArrayInputStream(snapshot.getContent()))) {
            JsonNode root = objectMapper.readTree(gzip);
            for (JsonNode node : root.path("courses")) {
                long courseId = node.path("courseId").asLong();
                remaining.put(courseId, node.path("remaining").asInt());
                if (node.hasNonNull("capacity")) {
                    capacity.put(courseId, node.path("capacity").asInt());
                }
            }
            for (JsonNode node : root.path("wishes")) {
                wishCounts.merge(node.path("courseId").asLong(), 1, Integer::sum);
            }
            return new SnapshotStats(capacity, remaining, wishCounts);
        } catch (IOException ex) {
            log.warn("[抽签] 读取输入快照失败 batchId={}", snapshot.getBatchId(), ex);
            return null;
        }
    }

    private Map<Long, BigDecimal> occupiedCredits(List<CourseSelection> selections,
                                                  Map<Long, Course> courseById) {
        Map<Long, BigDecimal> result = new HashMap<>();
        for (CourseSelection selection : selections) {
            Course course = courseById.get(selection.getCourseId());
            if (course == null) {
                continue;
            }
            result.merge(selection.getStudentId(),
                course.getCredit() == null ? BigDecimal.ZERO : course.getCredit(), BigDecimal::add);
        }
        return result;
    }

    private Map<Long, Integer> loadSelectedCounts(Long semesterId) {
        Map<Long, Integer> result = new HashMap<>();
        for (CourseSelection selection : selectionMapper.selectValidSelectionsBySemester(semesterId)) {
            result.merge(selection.getCourseId(), 1, Integer::sum);
        }
        return result;
    }

    private Map<Long, Integer> loadWishCounts(Long semesterId, int round, Collection<Long> courseIds) {
        Map<Long, Integer> result = new HashMap<>();
        for (CourseWishCountVO row : wishMapper.countByCourse(semesterId, round, courseIds)) {
            result.put(row.getCourseId(), row.getWishCount() == null ? 0 : row.getWishCount());
        }
        return result;
    }

    private Map<Long, CourseWish> loadWishMap(Long semesterId, int round, Long studentId) {
        Map<Long, CourseWish> result = new LinkedHashMap<>();
        for (CourseWish wish : wishMapper.selectWishDetails(semesterId, round, studentId)) {
            result.put(wish.getCourseId(), wish);
        }
        return result;
    }

    private Map<Long, List<CourseSchedule>> loadSchedules(List<Long> courseIds, Long semesterId) {
        if (courseIds == null || courseIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<CourseSchedule>> result = new HashMap<>();
        for (CourseSchedule schedule : scheduleMapper.selectByCourseIds(courseIds, semesterId)) {
            result.computeIfAbsent(schedule.getCourseId(), key -> new ArrayList<>()).add(schedule);
        }
        return result;
    }

    private Map<Long, List<CourseSchedule>> loadWishSchedules(Long semesterId, Collection<Long> wishCourseIds) {
        return loadSchedules(new ArrayList<>(wishCourseIds), semesterId);
    }

    private Map<Long, Course> loadCourses(Collection<Long> courseIds) {
        if (courseIds == null || courseIds.isEmpty()) {
            return Map.of();
        }
        return courseMapper.selectBatchIds(courseIds).stream()
            .collect(Collectors.toMap(Course::getId, c -> c, (a, b) -> a));
    }

    /**
     * 学生「已确定占用」上下文。
     *
     * <p>只包含已落库 {@code status = 1} 的记录：草稿志愿不算占用，
     * 否则会主动扼杀「A 不中落 B」。</p>
     */
    private StudentContext loadStudentContext(Long studentId, Long semesterId) {
        Student student = studentMapper.selectById(studentId);
        BusinessException.throwIf(student == null, ResultCode.STUDENT_NOT_FOUND);

        List<CourseSelection> selections = selectionMapper.selectList(Wrappers.<CourseSelection>lambdaQuery()
            .eq(CourseSelection::getStudentId, studentId)
            .eq(CourseSelection::getSemesterId, semesterId)
            .eq(CourseSelection::getStatus, Constants.SELECTION_SELECTED));
        Set<Long> selectedCourseIds = selections.stream()
            .map(CourseSelection::getCourseId).collect(Collectors.toSet());
        List<CourseSchedule> lockedSchedules = selectedCourseIds.isEmpty()
            ? List.of()
            : scheduleMapper.selectByCourseIds(new ArrayList<>(selectedCourseIds), semesterId);
        BigDecimal credit = selectionMapper.sumSelectedCredit(studentId, semesterId);
        return new StudentContext(student, selectedCourseIds, lockedSchedules,
            credit == null ? BigDecimal.ZERO : credit);
    }

    private LotteryCourseVO toCourseVO(Course course, Semester semester, LotteryPhase phase, int round,
                                       int wishCount, List<CourseSchedule> schedules,
                                       StudentContext context, Map<Long, CourseWish> myWishes,
                                       Map<Long, List<CourseSchedule>> wishSchedules) {
        LotteryCourseVO vo = new LotteryCourseVO();
        vo.setId(course.getId());
        vo.setCourseCode(course.getCourseCode());
        vo.setCourseName(course.getCourseName());
        vo.setCourseType(course.getCourseType());
        vo.setCredit(course.getCredit());
        vo.setHours(course.getHours());
        vo.setExamType(course.getExamType());
        vo.setTeacherName(course.getTeacherName());
        vo.setDeptId(course.getDeptId());
        vo.setDeptName(course.getDeptName());
        vo.setCapacity(course.getMaxCapacity());
        vo.setCandidateCount(wishCount);
        vo.setRemainingSeat(remainingSeat(course));
        vo.setHotLevel(hotLevel(wishCount, course.getMaxCapacity()));
        vo.setHotRatio(ratio(wishCount, course.getMaxCapacity()));
        vo.setSchedules(toSlotVOs(schedules));
        vo.setScheduleText(scheduleText(schedules));

        fillHardBlocks(vo, course, semester, phase, round, context, schedules);

        // 软约束：与「已填但未中签」的志愿时段重叠，只提示不阻断
        for (Map.Entry<Long, CourseWish> entry : myWishes.entrySet()) {
            if (Objects.equals(entry.getKey(), course.getId())) {
                continue;
            }
            if (conflicts(schedules, wishSchedules.get(entry.getKey()))) {
                CourseWish wished = entry.getValue();
                vo.getSoftWarnings().add(new LotteryCourseVO.Reason(
                    WARN_WISH_TIME_CONFLICT,
                    String.format("与你第 %d 志愿《%s》时段重叠，若其先中签本志愿将自动降级",
                        wished.getPriority() == null ? 0 : wished.getPriority(),
                        wished.getCourseName()),
                    wished.getCourseId(), wished.getCourseName()));
                break;
            }
        }

        CourseWish mine = myWishes.get(course.getId());
        if (mine != null) {
            vo.setWished(true);
            vo.setWishPriority(mine.getPriority());
            vo.setWishPoints(mine.getPoints());
        }
        return vo;
    }

    /**
     * 填充「硬阻断」原因：命中任意一条，该志愿<b>必然</b>不中签，前端置灰。
     *
     * <p>六类条件按检查成本从低到高排列，且彼此不互斥（可能同时命中多条，
     * 一次性全部返回，学生一次就能看全问题）：</p>
     * <ol>
     *   <li>课程不可选（下架/结课）；</li>
     *   <li>不属于当前学期（历史学期课程残留）；</li>
     *   <li>学生已选中该课程（含管理员代选），无需再报志愿；</li>
     *   <li>单门学分已超本学期上限；</li>
     *   <li>已确定占用的学分已达上限（{@code >=}，等于上限时也无法再中签）；</li>
     *   <li>与已选课程时段冲突；R2 阶段额外检查剩余名额。</li>
     * </ol>
     *
     * <p>注意与「软警告」的分工：软警告（时段重叠、合计学分超限）只提示可能降级，
     * 由 {@link #precheck} 负责，不在这里处理。</p>
     */
    private void fillHardBlocks(LotteryCourseVO vo, Course course, Semester semester,
                                LotteryPhase phase, int round, StudentContext context,
                                List<CourseSchedule> courseSchedules) {
        BigDecimal limit = BigDecimal.valueOf(properties.getSelection().getMaxCredit());
        BigDecimal credit = course.getCredit() == null ? BigDecimal.ZERO : course.getCredit();

        if (!Constants.COURSE_STATUS_NORMAL.equals(course.getStatus())
            || !Integer.valueOf(1).equals(course.getSelectable())) {
            vo.getBlockReasons().add(new LotteryCourseVO.Reason(BLOCK_COURSE_OFF,
                "该课程当前不可选（已下架或已结课）"));
        }
        if (!Objects.equals(course.getSemesterId(), semester.getId())) {
            vo.getBlockReasons().add(new LotteryCourseVO.Reason(BLOCK_SEMESTER_MISMATCH,
                "该课程不属于当前学期"));
        }
        if (context.selectedCourseIds.contains(course.getId())) {
            vo.getBlockReasons().add(new LotteryCourseVO.Reason(BLOCK_ALREADY_SELECTED,
                "你已选中该课程"));
        }
        if (credit.compareTo(limit) > 0) {
            vo.getBlockReasons().add(new LotteryCourseVO.Reason(BLOCK_CREDIT_SINGLE_EXCEED,
                String.format("该课程 %s 学分，已超过本学期上限 %s 学分",
                    credit.stripTrailingZeros().toPlainString(),
                    limit.stripTrailingZeros().toPlainString())));
        }
        if (context.credit.compareTo(limit) >= 0) {
            vo.getBlockReasons().add(new LotteryCourseVO.Reason(BLOCK_CREDIT_NO_QUOTA,
                "本学期已确定占用的学分已达上限，无法再中签新课程"));
        }

        CourseSchedule lockedConflict = firstConflict(courseSchedules, context.lockedSchedules);
        if (lockedConflict != null) {
            vo.getBlockReasons().add(new LotteryCourseVO.Reason(BLOCK_TIME_CONFLICT_LOCKED,
                String.format("与已选《%s》的 %s %s 冲突",
                    lockedConflict.getCourseName(),
                    ScheduleConflictUtils.dayText(lockedConflict.getDayOfWeek()),
                    ScheduleConflictUtils.sectionText(
                        lockedConflict.getStartSection(), lockedConflict.getEndSection())),
                lockedConflict.getCourseId(), lockedConflict.getCourseName()));
        }

        // R2 只应出现剩余名额课程；非剩余课统一置灰
        if (round == 2 && phase.isCollecting() && remainingSeat(course) <= 0) {
            vo.getBlockReasons().add(new LotteryCourseVO.Reason(BLOCK_NO_REMAINING_SEAT,
                "该课程已无剩余名额"));
        }
        vo.setEligible(vo.getBlockReasons().isEmpty());
    }

    private CourseSchedule firstConflict(List<CourseSchedule> candidate, List<CourseSchedule> occupied) {
        if (candidate == null || candidate.isEmpty() || occupied == null || occupied.isEmpty()) {
            return null;
        }
        for (CourseSchedule a : candidate) {
            for (CourseSchedule b : occupied) {
                if (Objects.equals(a.getCourseId(), b.getCourseId())) {
                    continue;
                }
                if (ScheduleConflictUtils.isConflict(a, b)) {
                    return b;
                }
            }
        }
        return null;
    }

    private boolean conflicts(List<CourseSchedule> a, List<CourseSchedule> b) {
        return firstConflict(a, b) != null;
    }

    private List<LotteryCourseVO.SlotVO> toSlotVOs(List<CourseSchedule> schedules) {
        List<LotteryCourseVO.SlotVO> result = new ArrayList<>();
        if (schedules == null) {
            return result;
        }
        for (CourseSchedule schedule : schedules) {
            LotteryCourseVO.SlotVO slot = new LotteryCourseVO.SlotVO();
            slot.setDayOfWeek(schedule.getDayOfWeek());
            slot.setStartSection(schedule.getStartSection());
            slot.setEndSection(schedule.getEndSection());
            slot.setStartWeek(defaultWeek(schedule.getStartWeek(), ScheduleConflictUtils.DEFAULT_START_WEEK));
            slot.setEndWeek(defaultWeek(schedule.getEndWeek(), ScheduleConflictUtils.DEFAULT_END_WEEK));
            slot.setWeekType(schedule.getWeekType() == null
                ? Constants.WEEK_TYPE_ALL : schedule.getWeekType());
            result.add(slot);
        }
        return result;
    }

    private Slot toSlot(CourseSchedule schedule) {
        return new Slot(schedule.getCourseId(), schedule.getCourseName(),
            schedule.getDayOfWeek(), schedule.getStartSection(), schedule.getEndSection(),
            defaultWeek(schedule.getStartWeek(), ScheduleConflictUtils.DEFAULT_START_WEEK),
            defaultWeek(schedule.getEndWeek(), ScheduleConflictUtils.DEFAULT_END_WEEK),
            schedule.getWeekType() == null ? Constants.WEEK_TYPE_ALL : schedule.getWeekType());
    }

    private int defaultWeek(Integer value, int fallback) {
        return value == null ? fallback : value;
    }

    /**
     * 批量构建「课程 → 排课文本」映射，结果页回填用。
     *
     * <p>结果明细 SQL 不联排课表：selectDetails 会被管理端复用查全量学生，
     * 在 SQL 里拼文本会拖慢全量查询；这里按单个学生视角的少量课程一次批量查回。</p>
     */
    private Map<Long, String> scheduleTextsByCourse(List<Long> courseIds, Long semesterId) {
        if (courseIds.isEmpty()) {
            return Map.of();
        }
        return scheduleMapper.selectByCourseIds(courseIds, semesterId).stream()
            .collect(Collectors.groupingBy(CourseSchedule::getCourseId,
                Collectors.collectingAndThen(Collectors.toList(), this::scheduleText)));
    }

    private String scheduleText(List<CourseSchedule> schedules) {
        if (schedules == null || schedules.isEmpty()) {
            return "暂未排课";
        }
        return schedules.stream().map(s -> {
            String text = String.format("%s %s %s",
                ScheduleConflictUtils.dayText(s.getDayOfWeek()),
                ScheduleConflictUtils.sectionText(s.getStartSection(), s.getEndSection()),
                ScheduleConflictUtils.weekText(
                    defaultWeek(s.getStartWeek(), ScheduleConflictUtils.DEFAULT_START_WEEK),
                    defaultWeek(s.getEndWeek(), ScheduleConflictUtils.DEFAULT_END_WEEK),
                    s.getWeekType()));
            // 教室与排课同源（classroom 联表），缺失时只显示时段
            String room = (s.getBuilding() == null ? "" : s.getBuilding())
                + (s.getRoomNo() == null ? "" : s.getRoomNo());
            return room.isBlank() ? text : text + " " + room;
        }).collect(Collectors.joining("；"));
    }

    private int remainingSeat(Course course) {
        int capacity = course.getMaxCapacity() == null ? 0 : course.getMaxCapacity();
        int selected = course.getSelectedCount() == null ? 0 : course.getSelectedCount();
        return Math.max(capacity - selected, 0);
    }

    private Double ratio(int wishCount, Integer capacity) {
        if (capacity == null || capacity <= 0) {
            return null;
        }
        return BigDecimal.valueOf((double) wishCount / capacity)
            .setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    /** 分档阈值全部可配：不同学校/学期的供需差异很大，写死会误导学生 */
    private String hotLevel(int wishCount, Integer capacity) {
        if (capacity == null || capacity <= 0) {
            return "UNKNOWN";
        }
        double ratio = (double) wishCount / capacity;
        ElectiveProperties.Lottery config = properties.getLottery();
        if (ratio < config.getHotThresholdMedium()) {
            return "LOW";
        }
        if (ratio < config.getHotThresholdHigh()) {
            return "MEDIUM";
        }
        if (ratio < config.getHotThresholdExtreme()) {
            return "HIGH";
        }
        return "EXTREME";
    }

    private String phaseText(LotteryPhase phase) {
        return switch (phase) {
            case IDLE -> "未开启志愿填报";
            case R1_COLLECTING -> "第一轮志愿填报中";
            case R1_LOCKED -> "第一轮填报已截止，等待抽签";
            case R1_DRAWING -> "第一轮抽签执行中";
            case R1_PUBLISHED -> "第一轮结果已公布（可退选）";
            case R2_COLLECTING -> "第二轮志愿填报中（仅剩余名额课程）";
            case R2_LOCKED -> "第二轮填报已截止，等待抽签";
            case R2_DRAWING -> "第二轮抽签执行中";
            case R2_PUBLISHED -> "第二轮结果已公布（最终结果不可退选）";
            case CLOSED -> "本轮选课已结束";
        };
    }

    // ==================================================================
    // 阶段 / 权限 / 事务辅助
    // ==================================================================

    private Semester requireLotterySemester() {
        Semester semester = semesterService.getCurrentSemester();
        BusinessException.throwIf(semester == null, ResultCode.CURRENT_SEMESTER_NOT_SET);
        BusinessException.throwIf(!semester.isLotteryMode(), ResultCode.LOTTERY_PHASE_INVALID,
            "当前学期未启用「志愿 + 抽签」模式");
        BusinessException.throwIf(!properties.getLottery().isEnabled(),
            ResultCode.LOTTERY_PHASE_INVALID, "抽签功能已关闭");
        return semester;
    }

    private LotteryPhase phaseOf(Semester semester) {
        return LotteryPhase.of(semester.getLotteryPhase());
    }

    /**
     * 选课通道总闸：未开启时不允许开启任何一轮填报。
     *
     * <p>避免「阶段已是填报中，但 Redis 总闸为 off」导致学生看得到填报界面却提交被拒。</p>
     */
    private void requireChannelOpen() {
        String switchState = stringRedisTemplate.opsForValue().get(RedisKeys.SELECTION_SWITCH);
        BusinessException.throwIf("off".equalsIgnoreCase(switchState), ResultCode.SELECTION_CLOSED,
            "选课通道未开启，请先开启「选课通道」再开启填报");
    }

    private LotteryPhase requireCollecting(Semester semester) {
        LotteryPhase phase = phaseOf(semester);
        BusinessException.throwIf(!phase.isCollecting(), ResultCode.LOTTERY_PHASE_INVALID,
            "当前不在志愿填报阶段，无法修改志愿");
        // 填报通道总闸：配置开关 + 管理员运行期开关（elective:selection:switch=off）
        BusinessException.throwIf(!properties.getSelection().isEnabled(), ResultCode.SELECTION_CLOSED,
            "志愿填报已关闭");
        String switchState = stringRedisTemplate.opsForValue().get(RedisKeys.SELECTION_SWITCH);
        BusinessException.throwIf("off".equalsIgnoreCase(switchState), ResultCode.SELECTION_CLOSED,
            "选课通道已关闭，请稍后再试");
        return phase;
    }

    private int resolveRound(Integer requested, LotteryPhase phase) {
        int round = requested == null ? phase.roundNo() : requested;
        BusinessException.throwIf(round != 1 && round != 2, ResultCode.PARAM_ERROR,
            "轮次只能为 1 或 2");
        return round;
    }

    private void validateRoundEditable(int round, LotteryPhase phase) {
        BusinessException.throwIf(phase.isCollecting() && round != phase.roundNo(),
            ResultCode.LOTTERY_PHASE_INVALID,
            String.format("当前处于第 %d 轮填报，不能修改第 %d 轮志愿", phase.roundNo(), round));
    }

    private Semester loadSemester(Long semesterId) {
        BusinessException.throwIf(semesterId == null, ResultCode.PARAM_ERROR);
        Semester semester = semesterService.getById(semesterId);
        BusinessException.throwIf(semester == null, ResultCode.SEMESTER_NOT_FOUND);
        return semester;
    }

    /**
     * 历史学期只读原因。
     *
     * <p><b>为什么用「非当前学期 + 结束日期」而不是 {@code status}</b>：
     * 当前学期也可能被「结束本轮选课」置为已结束，之后仍需允许重开一轮；
     * 而历史学期无论其 {@code status} 是否被正确维护，都不应再产生新的抽签。</p>
     *
     * @return 只读原因；可写时返回 {@code null}
     */
    private String archivedReason(Semester semester) {
        if (semester == null) {
            return "学期不存在，仅可查看历史记录";
        }
        if (semester.getEndDate() != null && semester.getEndDate().isBefore(LocalDate.now())) {
            return "该学期已结束，仅可查看历史记录";
        }
        if (!Integer.valueOf(1).equals(semester.getIsCurrent())) {
            return "非当前学期，仅可查看历史记录";
        }
        return null;
    }

    /**
     * 写操作前置校验：历史学期（非当前或已过结束日期）一律拒绝。
     *
     * <p>放在服务层而不是只靠前端隐藏按钮：直接调用接口同样必须被拦住，
     * 否则「查看历史」时的一次误操作仍会把旧学期重新推进一轮。</p>
     */
    private void requireWritableSemester(Semester semester) {
        String reason = archivedReason(semester);
        BusinessException.throwIf(reason != null, ResultCode.SEMESTER_ARCHIVED, reason);
    }

    /** 作废类操作必须留下可审计的书面原因 */
    private void requireReason(String reason, String message) {
        BusinessException.throwIf(reason == null || reason.trim().length() < REASON_MIN_LENGTH,
            ResultCode.PARAM_ERROR, message);
    }

    /** 原因入库前统一裁剪：去换行（防日志注入）、限长 200（防列截断） */
    private String normalizeReason(String reason) {
        String text = reason == null ? "" : reason.trim().replaceAll("[\\r\\n]+", " ");
        return text.length() > 200 ? text.substring(0, 200) : text;
    }

    /**
     * 取本学期轮次最大的<b>有效</b>批次，用于 {@code CLOSED} 阶段回看最后一轮结果。
     *
     * <p>批次改为逐次留档后，历史（被覆盖/已回滚）批次仍留在表里，
     * 必须按 {@code EFFECTIVE} 过滤，否则学生回看会命中旧结果。</p>
     */
    private LotteryBatch latestBatch(Long semesterId) {
        List<LotteryBatch> batches = batchMapper.selectList(Wrappers.<LotteryBatch>lambdaQuery()
            .eq(LotteryBatch::getSemesterId, semesterId)
            .eq(LotteryBatch::getStatus, LotteryBatch.STATUS_EFFECTIVE)
            .orderByDesc(LotteryBatch::getRoundNo)
            .orderByDesc(LotteryBatch::getAttemptNo));
        return batches.isEmpty() ? null : batches.get(0);
    }

    /**
     * 取最近一次<b>实际执行</b>的批次（按执行时间，而不是轮次）。
     *
     * <p>重开 R1 后，上一轮遗留的 R2 批次仍在库里：按轮次取会误判成「最后跑的是 R2」，
     * 从而错误地拒绝恢复 R2 流程。判断「当前流程走到哪一轮」必须看时间顺序。</p>
     */
    private LotteryBatch latestExecutedBatch(Long semesterId) {
        return batchMapper.selectOne(Wrappers.<LotteryBatch>lambdaQuery()
            .eq(LotteryBatch::getSemesterId, semesterId)
            .eq(LotteryBatch::getStatus, LotteryBatch.STATUS_EFFECTIVE)
            .orderByDesc(LotteryBatch::getCreateTime)
            .orderByDesc(LotteryBatch::getId)
            .last("LIMIT 1"));
    }

    /** 取某轮当前有效的批次（历史批次不参与公布、回看与恢复判断） */
    private LotteryBatch findBatch(Long semesterId, int round) {
        return batchMapper.selectOne(Wrappers.<LotteryBatch>lambdaQuery()
            .eq(LotteryBatch::getSemesterId, semesterId)
            .eq(LotteryBatch::getRoundNo, round)
            .eq(LotteryBatch::getStatus, LotteryBatch.STATUS_EFFECTIVE)
            .orderByDesc(LotteryBatch::getAttemptNo)
            .last("LIMIT 1"));
    }

    private void setPhase(Long semesterId, LotteryPhase phase) {
        semesterService.update(Wrappers.<Semester>lambdaUpdate()
            .eq(Semester::getId, semesterId)
            .set(Semester::getLotteryPhase, phase.name()));
    }

    private void requireAdmin() {
        BusinessException.throwIf(!SecurityUtils.getLoginUser().isAdmin(),
            ResultCode.ROLE_NOT_ALLOWED, "仅管理员可执行该操作");
    }

    private String currentUsername() {
        if (Boolean.TRUE.equals(AUTO_ADVANCE_TRIGGER.get())) {
            return "system";
        }
        try {
            return SecurityUtils.getUsername();
        } catch (Exception ex) {
            return "system";
        }
    }

    /**
     * 释放抽签锁。
     *
     * <p>用带 token 比对的 Lua 脚本释放，避免锁过期后被其它实例重新获取，
     * 而本次调用把别人的锁删掉。</p>
     */
    private void releaseDrawLock(String lockKey, String token) {
        try {
            stringRedisTemplate.execute(releaseLockScript, List.of(lockKey), token);
        } catch (Exception ex) {
            log.warn("[抽签] 释放抽签锁失败，等待 TTL 自动过期 lockKey={}", lockKey, ex);
        }
    }

    /** 学生已确定占用上下文 */
    private record StudentContext(Student student,
                                  Set<Long> selectedCourseIds,
                                  List<CourseSchedule> lockedSchedules,
                                  BigDecimal credit) {
    }
}
