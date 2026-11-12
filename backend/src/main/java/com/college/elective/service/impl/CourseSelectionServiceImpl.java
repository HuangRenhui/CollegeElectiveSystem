package com.college.elective.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.college.elective.common.*;
import com.college.elective.config.ElectiveProperties;
import com.college.elective.dto.CourseQueryDTO;
import com.college.elective.entity.*;
import com.college.elective.mapper.CourseGradeMapper;
import com.college.elective.mapper.CourseMapper;
import com.college.elective.mapper.CourseScheduleMapper;
import com.college.elective.mapper.CourseSelectionMapper;
import com.college.elective.mapper.StudentMapper;
import com.college.elective.security.LoginUser;
import com.college.elective.security.SecurityUtils;
import com.college.elective.service.CourseSelectionService;
import com.college.elective.service.MailNoticeService;
import com.college.elective.service.MessageNoticeService;
import com.college.elective.service.SelectionSwitchService;
import com.college.elective.service.SemesterService;
import com.college.elective.vo.ConflictVO;
import com.college.elective.vo.QueueStatusVO;
import com.college.elective.vo.SelectionQuotaVO;
import com.college.elective.vo.SelectionResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisOperations;
import org.springframework.data.redis.core.SessionCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * 选课服务实现。
 *
 * <h3>能力范围</h3>
 * <p>本类承担三类职责：</p>
 * <ul>
 *   <li><b>学生侧</b>：{@link #selectCourse(Long)}、{@link #dropCourse(Long)}、
 *       {@link #checkConflict(Long)}、{@link #pageAvailableCourses}、
 *       {@link #pageMySelections}、{@link #pageCourseStudents}</li>
 *   <li><b>管理员侧</b>：{@link #pageStudentSelections}、{@link #adminAddSelection}、
 *       {@link #adminRemoveSelection}</li>
 *   <li><b>缓存与运维</b>：{@link #preloadCourseCache}、{@link #syncSelectionCount()}
 *       （含缓存回源私有方法 {@code prepareCourseCache}）</li>
 * </ul>
 *
 * <h3>学生选课 vs 教务代选（关键差异）</h3>
 * <p>两者的<b>数据正确性校验完全一致</b>（课程状态、学分上限、时间冲突、
 * 容量、重复选课），差异仅在于<b>是否受选课窗口约束</b>：</p>
 * <ul>
 *   <li>学生选课：需校验「选课开关（配置 + Redis 动态开关）」与「学期状态 + 时间窗口」。</li>
 *   <li>教务代选：<b>跳过</b>上述两项——代选用于选课期结束后的补救场景，
 *       若仍受窗口限制则功能形同虚设；但其余校验一项都不能少。</li>
 * </ul>
 * <p>代选写入的记录 {@code select_type = 2}，与正常选课（{@code 1}）区分，便于审计追溯。</p>
 *
 * <h3>学期基准（重要）</h3>
 * <p>学分统计与时间冲突检测<b>一律以「课程所属学期」为基准</b>，而不是「当前学期」。
 * 课程可能不属于管理员当前设置的学期，若两处各取各的基准，
 * 会出现「学分统计在 A 学期、冲突比对在 B 学期」的数据错位。</p>
 *
 * <h3>核心设计要点</h3>
 * <ol>
 *   <li><b>Redis 原子预占</b>：通过 Lua 脚本在 Redis 中一次性完成
 *       「查重 → 余量判断 → 扣减 → 写入已选集合」，保证并发安全、防止超选。
 *       脚本已注册为 Bean：{@code selectCourseScript}、{@code dropCourseScript}。
 *       脚本内对容量 Key 与已选集合 Key <b>同步设置 TTL</b>，避免集合永久残留
 *       导致 {@code SISMEMBER} 误判为「已选过」。</li>
 *   <li><b>时间冲突校验</b>：基于「星期 + 节次区间 + 周次区间 + 单双周」四维判定。</li>
 *   <li><b>两轮校验</b>：事务外先做一遍无锁校验（快速失败、减少锁竞争），
 *       事务内锁定学生行后再复检一次（防止并发期间的学分/冲突状态变更）。</li>
 *   <li><b>落库与回滚</b>：预占成功后写入选课记录，失败需归还 Redis 预占，
 *       避免「Redis 已扣减、数据库无记录」的永久偏差。</li>
 *   <li><b>一致性兜底</b>：定时任务 {@link #syncSelectionCount()} 校正数据库计数与 Redis 余量。</li>
 *   <li><b>审计追溯</b>：代选/代退选的 {@code reason} 通过
 *       {@code @OperationLog(saveParam = true)} 写入 {@code sys_log.request_param}，
 *       无需在 {@code course_selection} 表额外增加字段。</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CourseSelectionServiceImpl extends ServiceImpl<CourseSelectionMapper, CourseSelection>
    implements CourseSelectionService {

    /**
     * 课程 Mapper：查询课程详情、校验选课权限、同步数据库侧的已选人数计数
     */
    private final CourseMapper courseMapper;

    /**
     * 成绩 Mapper：选课列表需要展示课程历史平均分（批量聚合，见 fillAvgScores）
     */
    private final CourseGradeMapper gradeMapper;

    /**
     * 站内信服务：选课成功后通知学生
     */
    private final MessageNoticeService messageNoticeService;

    /**
     * 邮件通知服务：选课成功后异步发提醒邮件（未配置 SMTP 时自动跳过）
     */
    private final MailNoticeService mailNoticeService;

    /**
     * 学期服务：选课开关与时间窗口以「当前学期」为准；冲突检测的学期由调用方显式传入
     */
    private final SemesterService semesterService;

    /**
     * 选课开关服务：Redis 动态开关的读取与自动关闭统一放在这里，
     * 避免本类与管理端各写一套判定导致口径漂移
     */
    private final SelectionSwitchService selectionSwitchService;

    /**
     * 排课 Mapper：冲突检测需要目标课程与该生已选课程的排课明细
     */
    private final CourseScheduleMapper scheduleMapper;

    /**
     * Redis 模板：以 String 序列化读写容量与已选学生集合，编码方式必须与 Lua 脚本一致
     */
    private final StringRedisTemplate stringRedisTemplate;

    /**
     * 选课原子脚本：查重 + 余量扣减 + 写入已选集合（resources/lua/select_course.lua）
     */
    private final DefaultRedisScript<Long> selectCourseScript;

    /**
     * 退课原子脚本：移出已选集合 + 归还余量（resources/lua/drop_course.lua），也用于预占回滚
     */
    private final DefaultRedisScript<Long> dropCourseScript;

    /**
     * 持锁重建容量与已选集合，避免 Java 侧分段写入被并发预占插队
     */
    private final DefaultRedisScript<Long> rebuildCourseCacheScript;

    /**
     * 按锁令牌释放回源短锁，避免误删后来者持有的锁
     */
    private final DefaultRedisScript<Long> releaseLockScript;

    /**
     * 选课排队取号脚本：幂等发号 + 队列容量控制（resources/lua/acquire_queue_token.lua）
     */
    private final DefaultRedisScript<Long> acquireQueueTokenScript;

    /**
     * 排队令牌释放脚本：放弃排队或选课成功后清理占位
     */
    private final DefaultRedisScript<Long> releaseQueueTokenScript;

    /**
     * 选课落库前锁定学生行，串行化学分与冲突复检
     */
    private final StudentMapper studentMapper;

    private final PlatformTransactionManager transactionManager;

    /**
     * 业务配置：读取选课开关与学分上限（对应 application.yml 的 elective.selection.*）
     */
    private final ElectiveProperties properties;

    // ---------------------------- Lua 脚本返回码 ----------------------------
    // 取值与 resources/lua/select_course.lua 的 return 一一对应，任一侧改动必须同步修改

    /**
     * 预占成功，可以继续落库
     */
    private static final int LUA_OK = 0;

    /**
     * 该学生已存在于已选集合中（重复选课）
     */
    private static final int LUA_ALREADY_SELECTED = 1;

    /**
     * 余量不足（容量已扣减到 0）
     */
    private static final int LUA_FULL = 2;

    /**
     * 容量 key 不存在：缓存尚未就绪，需要先回源重建
     */
    private static final int LUA_CACHE_NOT_READY = 3;

    /**
     * 退课脚本：正在回源，调用方应稍后重试
     */
    private static final int LUA_DROP_LOCKED = 2;

    /**
     * 非预期返回码（含极端情况下脚本返回 null），统一走「系统繁忙」分支
     */
    private static final int LUA_UNEXPECTED = -1;

    // ---------------------------- 缓存回源自旋参数 ----------------------------

    /**
     * 未抢到回源锁时的最大自旋次数
     */
    private static final int CACHE_LOCK_SPIN_MAX_RETRY = 5;

    /**
     * 每次自旋前的等待毫秒数（5 × 50ms = 最长等待 250ms）
     */
    private static final long CACHE_LOCK_SPIN_INTERVAL_MILLIS = 50L;

    /**
     * 回源短锁的持有时长（秒），需大于一次「查库 + 写 Redis」的最长耗时
     */
    private static final long CACHE_LOCK_TTL_SECONDS = 3L;
    /**
     * 选课方式：正常选课（学生自主）
     */
    private static final int SELECT_TYPE_NORMAL = 1;

    /**
     * 选课方式：管理员代选
     */
    private static final int SELECT_TYPE_ADMIN = 2;

    /**
     * 学生选课。
     *
     * <p><b>整体流程</b>（任一步失败即中断，已完成的 Redis 预占会被归还）：</p>
     * <ol>
     *   <li>从登录态取当前学生 ID，不接受请求参数，避免越权为他人选课；</li>
     *   <li>校验选课开关与选课时间窗口；</li>
     *   <li>校验课程存在且状态正常；</li>
     *   <li>校验学分上限；</li>
     *   <li>检测上课时间冲突；</li>
     *   <li>确保 Redis 缓存就绪（必要时从数据库回源）；</li>
     *   <li>执行 Lua 脚本原子预占；</li>
     *   <li>落库写入选课记录；</li>
     *   <li>同步数据库侧的已选人数计数。</li>
     * </ol>
     *
     * <p>Redis 预占不纳入事务，避免自旋等待占用数据库连接。落库通过
     * {@link TransactionTemplate} 开启事务：锁定学生行后复检学分与冲突，
     * 再写入选课记录并同步计数。失败时归还 Redis 预占。</p>
     *
     * @param courseId 课程ID
     * @return 选课结果，包含最新的 Redis 剩余容量
     */
    @Override
    public SelectionResultVO selectCourse(Long courseId) {
        Long studentId = SecurityUtils.requireStudentId();

        // 排队令牌校验（削峰准入）：未叫到号的学生在此被拦下，
        // 不进入后续的校验与落库流程，从而避免峰值请求打满数据库。
        // 排在关闭时该方法首行即返回，无任何额外开销
        verifyQueueToken(courseId, studentId);

        checkSelectionOpen();

        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        BusinessException.throwIf(!Constants.COURSE_STATUS_NORMAL.equals(course.getStatus()),
            ResultCode.COURSE_NOT_FOUND, "该课程当前不可选（已下架或已结课）");

        Long semesterId = course.getSemesterId();
        BusinessException.throwIf(semesterId == null, ResultCode.COURSE_NOT_FOUND, "课程未关联学期，无法选课");

        checkCreditLimit(studentId, semesterId, course);
        List<ConflictVO> conflicts = findConflicts(studentId, courseId, semesterId);
        if (!conflicts.isEmpty()) {
            throw new BusinessException(ResultCode.COURSE_TIME_CONFLICT, conflicts.get(0).getDescription());
        }

        prepareCourseCache(courseId, course);

        int result = normalizeLuaResult(executeSelectCourseScript(courseId, studentId));
        if (result == LUA_CACHE_NOT_READY) {
            prepareCourseCache(courseId, course);
            result = normalizeLuaResult(executeSelectCourseScript(courseId, studentId));
        }
        switch (result) {
            case LUA_OK -> {
            }
            case LUA_ALREADY_SELECTED -> throw new BusinessException(ResultCode.COURSE_ALREADY_SELECTED);
            case LUA_FULL -> throw new BusinessException(ResultCode.COURSE_FULL);
            case LUA_CACHE_NOT_READY -> throw new BusinessException(ResultCode.COURSE_CACHE_NOT_READY);
            default -> throw new BusinessException(ResultCode.SYSTEM_BUSY);
        }

        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                lockStudentRow(studentId);
                checkCreditLimit(studentId, semesterId, course);
                List<ConflictVO> lockedConflicts = findConflicts(studentId, courseId, semesterId);
                if (!lockedConflicts.isEmpty()) {
                    throw new BusinessException(ResultCode.COURSE_TIME_CONFLICT,
                        lockedConflicts.get(0).getDescription());
                }
                persistSelection(studentId, courseId, semesterId);
                if (courseMapper.increaseSelectedCount(courseId) == 0) {
                    throw new BusinessException(ResultCode.COURSE_FULL);
                }
            });
        } catch (RuntimeException e) {
            rollbackReservation(courseId, studentId);
            throw e;
        }

        Integer remaining = currentCapacity(courseId);
        log.info("[选课] 成功 studentId={}, courseId={}, 剩余容量={}", studentId, courseId, remaining);

        // 事务提交后发送站内信。注意 studentId 是学生表主键，
        // 而站内信的 receiver_id 指向 sys_user.id，必须经 student.userId 转换。
        // 通知失败不影响选课结果（主流程已提交），故在此处 try-catch 兜底。
        notifySelectionSuccess(studentId, course);

        return new SelectionResultVO(true, courseId, course.getCourseName(), remaining, "选课成功");
    }

    /**
     * 选课成功后发送站内信。
     *
     * <p><b>为什么 studentId 要转 userId</b>：选课流程里流转的是 {@code student.id}
     * （学生表主键），而站内信的 {@code receiver_id} 指向 {@code sys_user.id}，
     * 二者不是同一个 ID，必须经 {@code student.user_id} 转换。</p>
     *
     * <p><b>为什么容错</b>：通知是附带动作，此时选课已提交成功，
     * 若因通知失败把整体判为失败，会出现「课已选上却提示失败」的不一致。</p>
     */
    private void notifySelectionSuccess(Long studentId, Course course) {
        try {
            Student student = studentMapper.selectById(studentId);
            if (student == null || student.getUserId() == null) {
                log.warn("[站内信] 选课成功通知跳过：学生或关联用户不存在 studentId={}", studentId);
                return;
            }
            messageNoticeService.send(
                student.getUserId(),
                "SELECTION",
                "选课成功",
                String.format("你已成功选上《%s》（%s 学分），上课时间：%s。",
                    course.getCourseName(), course.getCredit(),
                    course.getScheduleText() == null ? "待定" : course.getScheduleText()),
                course.getId(),
                "COURSE");

            // 邮件通道：异步发送，不阻塞选课响应；未配置 SMTP 时内部自动跳过
            mailNoticeService.sendToUser(
                student.getUserId(),
                "选课成功",
                String.format("<p>你已成功选上《<b>%s</b>》（%s 学分）。</p>"
                        + "<p>上课时间：%s</p>"
                        + "<p>可登录系统在「我的课表」中查看完整安排。</p>",
                    course.getCourseName(), course.getCredit(),
                    course.getScheduleText() == null ? "待定" : course.getScheduleText()));
        } catch (Exception e) {
            log.warn("[站内信] 选课成功通知发送失败 studentId={}, courseId={}",
                studentId, course.getId(), e);
        }
    }

    /**
     * 锁定学生行，使同一学生的选课落库串行化，避免学分/冲突的 TOCTOU。
     */
    private void lockStudentRow(Long studentId) {
        Student student = studentMapper.selectOne(Wrappers.<Student>lambdaQuery()
            .eq(Student::getId, studentId)
            .last("FOR UPDATE"));
        BusinessException.throwIf(student == null, ResultCode.STUDENT_NOT_FOUND);
    }

    /**
     * 把 Lua 脚本的原始返回值归一化为统一的返回码。
     *
     * <p>{@code StringRedisTemplate#execute} 的返回类型是包装类型 {@link Long}，
     * 极端情况下可能为 {@code null}；此处统一折算为 {@link #LUA_UNEXPECTED}，
     * 由 switch 的 default 分支按「系统繁忙」处理，避免直接拆箱触发 NPE、
     * 被全局异常处理器包装成 500 系统错误。</p>
     *
     * @param result 脚本原始返回值，可能为 {@code null}
     * @return 0-3 为脚本约定的返回码，-1 表示非预期返回
     */
    private int normalizeLuaResult(Long result) {
        return result == null ? LUA_UNEXPECTED : result.intValue();
    }

    /**
     * 读取课程当前的 Redis 剩余容量，用于组装返回给前端的提示信息。
     *
     * @param courseId 课程ID
     * @return 剩余容量；key 不存在（缓存已过期）时返回 {@code null}，前端展示为「-」
     */
    private Integer currentCapacity(Long courseId) {
        String value = stringRedisTemplate.opsForValue().get(RedisKeys.COURSE_CAPACITY + courseId);
        if (StrUtil.isBlank(value)) {
            return null;
        }
        Integer parsed = parseCapacity(value);
        if (parsed == null) {
            log.warn("[选课] 容量缓存不是合法整数，courseId={}, value={}", courseId, value);
        }
        return parsed;
    }

    /**
     * 归还 Redis 预占（选课失败时的回滚）。
     *
     * <p><b>为什么复用退课脚本</b>：退课与「回滚预占」要做的事完全一致——
     * 把学生从已选集合中移除并归还一个余量，因此直接执行 {@code drop_course.lua} 即可，
     * 无需为回滚单独维护一个脚本，避免两份语义各自的漂移。</p>
     *
     * <p><b>为什么吞掉异常</b>：本方法处在异常处理路径上，若回滚本身再抛异常，
     * 会覆盖掉导致回滚的原始业务异常，让前端看到错误的失败原因。
     * 回滚失败只记录 error 日志，最终一致性由 {@code SelectionSyncTask} 定时校正兜底。</p>
     *
     * @param courseId  课程ID
     * @param studentId 学生ID
     */
    private void rollbackReservation(Long courseId, Long studentId) {
        try {
            returnReservation(courseId, studentId);
        } catch (Exception ex) {
            log.error("[选课回滚] 归还 Redis 预占失败，courseId={}, studentId={}，将由 SelectionSyncTask 校正",
                courseId, studentId, ex);
        }
    }

    /**
     * 落库写入选课记录：无记录则新增，已有历史记录则复用。
     *
     * <p><b>为什么要处理「复用」</b>：{@code course_selection} 上有唯一键
     * {@code uk_student_course_semester(student_id, course_id, semester_id)}，
     * 同一学生对同一门课在同一学期只可能存在一行；而退课是「置 status = 0」的软删除，
     * 记录会保留下来。因此重新选课时不能直接 insert（会撞唯一键），必须复用原行。</p>
     *
     * <p><b>复用时的字段处理</b>：置 {@code status = 1}、刷新 {@code selectTime}、
     * 清空 {@code dropTime}、并把 {@code selectType} 重置为 1（正常选课）。</p>
     *
     * <p><b>为什么用 LambdaUpdateWrapper 而不是 updateById</b>：MyBatis-Plus 的
     * {@code updateById} 默认忽略值为 {@code null} 的字段（{@code FieldStrategy.NOT_NULL}），
     * 因此 {@code dropTime} 传 null 根本不会被写进 SQL，退课痕迹清不掉。
     * 必须用 {@code set(SFunction, null)} 显式声明，生成的 SQL 才会是 {@code drop_time = null}。</p>
     *
     * <p><b>关于重修（existing.status = 2）</b>：此处<b>刻意不清空</b> {@code score}。
     * 原因是 {@code score} 只是便于列表展示的冗余字段，成绩的权威数据在 {@code course_grade} 表，
     * 重修成绩应由成绩录入流程覆盖写入；在这里清空反而会丢失上一次的成绩展示值。
     * 若后续要求重修必须清空历史成绩，应改为同时清理 {@code course_grade}，而不是只清冗余字段。</p>
     *
     * @param studentId  学生ID
     * @param courseId   课程ID
     * @param semesterId 学期ID（课程所属学期）
     */
    private void persistSelection(Long studentId, Long courseId, Long semesterId) {
        CourseSelection existing = baseMapper.selectOne(Wrappers.<CourseSelection>lambdaQuery()
            .eq(CourseSelection::getStudentId, studentId)
            .eq(CourseSelection::getCourseId, courseId)
            .eq(CourseSelection::getSemesterId, semesterId));

        // 数据库侧的二重防重：Redis 集合已查过一次，此处再以数据库为准兜底，
        // 避免「缓存丢失 → 回源后 SISMEMBER 未命中」时重复插入有效记录
        BusinessException.throwIf(existing != null && Constants.SELECTION_SELECTED.equals(existing.getStatus()),
            ResultCode.COURSE_ALREADY_SELECTED);

        LocalDateTime now = LocalDateTime.now();

        // 场景一：从未选过该课程，新增记录
        if (existing == null) {
            CourseSelection selection = new CourseSelection();
            selection.setStudentId(studentId);
            selection.setCourseId(courseId);
            selection.setSemesterId(semesterId);
            selection.setSelectTime(now);
            selection.setStatus(Constants.SELECTION_SELECTED);
            // 选课方式：走学生自主选课路径，固定为 1（管理员代选为 2）
            selection.setSelectType(SELECT_TYPE_NORMAL);
            baseMapper.insert(selection);
            return;
        }

        // 场景二：存在历史记录（status = 0 已退选，或 status = 2 已修完重修），复用该行。
        // 注意 selectType 也要一并重置：若该行上次是管理员代选的记录，
        // 学生本次自主复选后应更新为「正常选课」，否则审计时会误判操作来源。
        baseMapper.update(null, Wrappers.<CourseSelection>lambdaUpdate()
            .eq(CourseSelection::getId, existing.getId())
            .set(CourseSelection::getStatus, Constants.SELECTION_SELECTED)
            .set(CourseSelection::getSelectTime, now)
            .set(CourseSelection::getDropTime, null)
            .set(CourseSelection::getSelectType, SELECT_TYPE_NORMAL));
    }

    /**
     * 执行选课原子脚本。
     *
     * <p>参数约定必须与 {@code resources/lua/select_course.lua} 保持一致：</p>
     * <ul>
     *   <li>KEYS[1] = {@code elective:course:capacity:{courseId}}（String，剩余容量）</li>
     *   <li>KEYS[2] = {@code elective:course:selected:{courseId}}（Set，已选学生ID）</li>
     *   <li>ARGV[1] = studentId</li>
     *   <li>ARGV[2] = TTL 秒数，用于让容量 key 与集合 key 保持同一生命周期</li>
     * </ul>
     *
     * <p><b>为什么用 StringRedisTemplate</b>：脚本内部用 {@code GET/DECR/SADD} 直接操作字符串数值，
     * 必须用 String 序列化器读写；若改用带 JSON 序列化的 {@code RedisTemplate}，
     * 写进去的值会多一层引号，导致 {@code tonumber(capacity)} 得到 nil 而误判为缓存未就绪。</p>
     *
     * @param courseId  课程ID
     * @param studentId 学生ID
     * @return 脚本返回码：0-成功 / 1-已选过 / 2-余量不足 / 3-缓存未就绪
     */
    private Long executeSelectCourseScript(Long courseId, Long studentId) {
        return stringRedisTemplate.execute(
            selectCourseScript,
            List.of(
                RedisKeys.COURSE_CAPACITY + courseId,
                RedisKeys.COURSE_SELECTED + courseId,
                RedisKeys.COURSE_SELECT_LOCK + courseId),
            String.valueOf(studentId),
            String.valueOf(RedisKeys.DEFAULT_CACHE_SECONDS));
    }

    /**
     * 确保课程缓存就绪：容量 key 不存在时，依据数据库重建「剩余容量 + 已选学生集合」。
     *
     * <p><b>为什么必须加短锁</b>：回源是「读数据库 → 写 Redis」两步且非原子。
     * 若多个线程同时回源，后写的线程会用它读取到的旧数据覆盖容量，
     * 把并发期间其它线程已经扣减掉的余量「还」回去，造成超卖。
     * 因此同一时刻只允许一个线程真正执行回源。</p>
     *
     * <p><b>为什么未抢到锁时要自旋等待，而不是直接返回</b>：
     * 未抢到锁说明此刻有线程正在回源、容量 key 尚未写入。
     * 若立即返回，紧随其后的 Lua 脚本必然返回 3（缓存未就绪），
     * 在「首次开放选课」这类缓存大面积失效的瞬间会产生大量 3010 失败。
     * 这里改为短暂自旋探测（最多 {@link #CACHE_LOCK_SPIN_MAX_RETRY} 次、
     * 每次间隔 {@link #CACHE_LOCK_SPIN_INTERVAL_MILLIS} 毫秒）：
     * 持锁线程一旦写成功即可立即继续，把瞬时失败率降到最低。</p>
     *
     * <p><b>最坏情况</b>：自旋耗尽仍未就绪，则由 {@link #selectCourse} 在 Lua 返回 3 时
     * 回源重试一次，最终仍失败才返回 3010。这是可接受的降级——自旋总耗时（最坏 250ms）
     * 远小于「回源查库 + 写 Redis」的耗时上限。</p>
     *
     * @param courseId 课程ID
     * @param course   课程详情，提供 maxCapacity，避免回源时再查一次库
     */
    private void prepareCourseCache(Long courseId, Course course) {
        String capacityKey = RedisKeys.COURSE_CAPACITY + courseId;

        // 快路径：缓存已就绪。绝大多数请求走这里，不产生任何额外 Redis 开销
        if (Boolean.TRUE.equals(stringRedisTemplate.hasKey(capacityKey))) {
            return;
        }

        // 慢路径：抢回源锁。SET NX EX 保证只有一个线程能进入重建逻辑
        String lockKey = RedisKeys.COURSE_SELECT_LOCK + courseId;
        String lockToken = UUID.randomUUID().toString();
        Boolean locked = stringRedisTemplate.opsForValue()
            .setIfAbsent(lockKey, lockToken, Duration.ofSeconds(CACHE_LOCK_TTL_SECONDS));

        if (!Boolean.TRUE.equals(locked)) {
            awaitCacheReady(capacityKey);
            return;
        }

        try {
            if (Boolean.TRUE.equals(stringRedisTemplate.hasKey(capacityKey))) {
                return;
            }
            if (rebuildCourseCacheLocked(courseId, course, lockToken)) {
                log.info("[选课回源] 缓存重建完成 courseId={}", courseId);
            }
        } finally {
            releaseRebuildLock(lockKey, lockToken);
        }
    }

    /**
     * 以「数据库有效选课 ∪ Redis 已有成员」重建缓存，保留尚未落库的预占，避免回源超选。
     * 调用前必须已持有回源锁；select/drop 脚本在锁存在时不会改这两个 key。
     *
     * <p><b>为什么必须校验脚本返回值</b>：脚本首行会比对锁令牌，
     * 一旦本次重建耗时超过锁 TTL（锁被他人或过期清理拿走），脚本直接返回 0 且不做任何写入。
     * 旧实现忽略返回值，日志照样打印「缓存重建完成」，
     * 于是运维看到的是「同步正常」，实际缓存始终没写进去——掩盖真实故障。</p>
     *
     * @return {@code true} 表示脚本确实完成了写回；{@code false} 表示已失去锁、本次未写入
     */
    private boolean rebuildCourseCacheLocked(Long courseId, Course course, String lockToken) {
        List<CourseSelection> validSelections =
            baseMapper.selectValidSelectionsByCourseIds(List.of(courseId));
        LinkedHashSet<String> members = new LinkedHashSet<>();
        for (CourseSelection selection : validSelections) {
            members.add(String.valueOf(selection.getStudentId()));
        }
        Set<String> cached = stringRedisTemplate.opsForSet().members(RedisKeys.COURSE_SELECTED + courseId);
        if (cached != null) {
            members.addAll(cached);
        }

        int maxCapacity = course.getMaxCapacity() == null ? 0 : course.getMaxCapacity();
        int remaining = Math.max(maxCapacity - members.size(), 0);

        List<String> args = new ArrayList<>();
        args.add(lockToken);
        args.add(String.valueOf(remaining));
        args.add(String.valueOf(RedisKeys.DEFAULT_CACHE_SECONDS));
        args.addAll(members);

        Long result = stringRedisTemplate.execute(
            rebuildCourseCacheScript,
            List.of(
                RedisKeys.COURSE_CAPACITY + courseId,
                RedisKeys.COURSE_SELECTED + courseId,
                RedisKeys.COURSE_SELECT_LOCK + courseId,
                // 临时集合 key：脚本分批写入后 RENAME 覆盖正式 key，避免残缺集合暴露给读请求
                RedisKeys.COURSE_SELECTED + courseId + ":rebuild"),
            args.toArray());

        if (result != null && result == 1L) {
            return true;
        }
        log.warn("[选课回源] 已失去回源锁，本次重建未写入 courseId={}, members={}", courseId, members.size());
        return false;
    }

    private void releaseRebuildLock(String lockKey, String lockToken) {
        stringRedisTemplate.execute(releaseLockScript, List.of(lockKey), lockToken);
    }

    /**
     * 自旋等待容量 key 被其它线程写入就绪。
     *
     * <p>每次重试前先休眠固定间隔，再探测一次 key，命中即返回。
     * 全部重试耗尽后静默返回，由调用方按「缓存仍未就绪」继续后续流程。</p>
     *
     * <p>本方法不再处于数据库事务内，自旋不会占用连接池。</p>
     *
     * @param capacityKey 容量 key
     */
    private void awaitCacheReady(String capacityKey) {
        for (int i = 0; i < CACHE_LOCK_SPIN_MAX_RETRY; i++) {
            try {
                Thread.sleep(CACHE_LOCK_SPIN_INTERVAL_MILLIS);
            } catch (InterruptedException e) {
                // 恢复中断标记后立即退出等待，不吞掉中断状态，交由上层按未就绪处理
                Thread.currentThread().interrupt();
                return;
            }
            if (Boolean.TRUE.equals(stringRedisTemplate.hasKey(capacityKey))) {
                return;
            }
        }
        log.debug("[选课回源] 自旋等待缓存就绪超时，capacityKey={}", capacityKey);
    }

    /**
     * 学分上限校验：本学期已选学分 + 本课程学分 不得超过配置上限。
     *
     * <p>已选学分由 {@code CourseSelectionMapper#sumSelectedCredit} 统计，
     * 该 SQL 内层使用 {@code IFNULL(SUM(...), 0)} 且按 {@code status = 1} 过滤，
     * 因此无选课记录时返回 0（而非 null），也不会计入已退选与已修完的记录。</p>
     *
     * <p><b>学期口径</b>：{@code semesterId} 由调用方传入「课程所属学期」，
     * 与本次选课要落入的学期保持一致，避免与其它学期的学分混算。</p>
     *
     * @param studentId  学生ID
     * @param semesterId 学期ID（课程所属学期）
     * @param course     待选课程
     */
    private void checkCreditLimit(Long studentId, Long semesterId, Course course) {
        BigDecimal selected = baseMapper.sumSelectedCredit(studentId, semesterId);
        BigDecimal credit = course.getCredit() == null ? BigDecimal.ZERO : course.getCredit();
        BigDecimal total = selected.add(credit);
        BigDecimal limit = resolveCreditLimit(studentId);

        if (total.compareTo(limit) > 0) {
            // stripTrailingZeros + toPlainString：避免提示出现「30.00」或被格式化成科学计数法
            throw new BusinessException(ResultCode.CREDIT_LIMIT_EXCEEDED,
                String.format("选课后总学分将达到 %s，超过本学期上限 %s 学分",
                    total.stripTrailingZeros().toPlainString(),
                    limit.stripTrailingZeros().toPlainString()));
        }
    }

    /**
     * 解析该生的选课学分上限。
     *
     * <p>优先取学生个人的 {@code credit_limit}（管理员可为个别学生放宽/收紧），
     * 未设置或非正数时回落到系统默认上限 {@code elective.selection.max-credit}。
     * 个人上限为 0 视为未设置，避免误配成 0 导致学生完全无法选课。</p>
     *
     * @param studentId 学生ID
     * @return 本次选课生效的学分上限
     */
    private BigDecimal resolveCreditLimit(Long studentId) {
        Student student = studentMapper.selectById(studentId);
        if (student != null && student.getCreditLimit() != null
                && student.getCreditLimit().compareTo(BigDecimal.ZERO) > 0) {
            return student.getCreditLimit();
        }
        return BigDecimal.valueOf(properties.getSelection().getMaxCredit());
    }

    /**
     * 选课开关与选课时间窗口校验，四项全部通过才放行。
     *
     * <p>校验顺序按「代价从低到高」排列，尽量在触及数据库之前就拒绝掉无效请求：</p>
     * <ol>
     *   <li><b>全局配置开关</b>：{@code elective.selection.enabled}，通常用于紧急停用选课；</li>
     *   <li><b>Redis 动态开关</b>：{@code elective:selection:switch}，管理员可在运行时切换，
     *       约定值 {@code off} 表示关闭，其余（含 key 不存在）一律视为开启；</li>
     *   <li><b>学期状态</b>：{@code semester.status = 1}（选课中）。该字段由管理员手工维护；</li>
     *   <li><b>选课时间窗口</b>：{@code semester.selectStartTime ~ selectEndTime}，
     *       由 {@link Semester#inSelectionPeriod()} 按服务器时间自动判定。</li>
     * </ol>
     *
     * <p><b>为什么状态与时间窗口取交集</b>：两者可能不一致——例如管理员忘记把状态改为
     * 「选课中」，但设置的时间已到。当前设计采取保守策略（都满足才放行），
     * 宁可拒绝也不能让未确认的选课窗口意外开放。若日后希望「时间到就自动开放」，
     * 需要改为并集，或用定时任务同步 {@code status}，那是一处明确的产品决策。</p>
     */
    private void checkSelectionOpen() {
        // 1. 全局配置开关
        BusinessException.throwIf(!properties.getSelection().isEnabled(), ResultCode.SELECTION_CLOSED);

        // 2. Redis 动态开关：只有显式的 off 才算关闭，key 不存在按开启处理，避免运维漏配导致选课不可用
        //    判定统一走 SelectionSwitchService，管理端展示与这里共用同一口径
        BusinessException.throwIf(!selectionSwitchService.isSwitchOn(), ResultCode.SELECTION_CLOSED);

        // 3. 学期状态
        Semester semester = semesterService.getCurrentSemester();
        BusinessException.throwIf(semester == null, ResultCode.CURRENT_SEMESTER_NOT_SET);
        BusinessException.throwIf(!Constants.SEMESTER_STATUS_SELECTING.equals(semester.getStatus()),
            ResultCode.SELECTION_NOT_OPEN, "当前学期未开放选课");

        // 4. 选课时间窗口
        BusinessException.throwIf(!semester.inSelectionPeriod(),
            ResultCode.SELECTION_NOT_OPEN, "当前不在选课时间段内");
    }

    /**
     * 学生退课。
     *
     * <p><b>流程</b>：课程可退选校验 → 定位选课记录 → 已录成绩拦截
     * → 归还 Redis 余量 → 记录置为已退选（软删除）→ 同步数据库计数。</p>
     *
     * <p><b>为什么采用软删除而非物理删除</b>：{@code course_selection} 上有唯一键
     * {@code uk_student_course_semester(student_id, course_id, semester_id)}，
     * 物理删除会让审计痕迹丢失；保留记录（{@code status = 0} + {@code dropTime}）
     * 既便于审计，也让重新选课能复用同一行，避免插入时撞唯一键。</p>
     *
     * <p><b>为什么 Redis 归还失败不阻断退课</b>：数据库才是权威数据源。
     * 若因缓存异常让学生「退不了课」，体验损失远大于一次余量偏差；
     * 偏差交由 {@link #syncSelectionCount()} 的定时任务校正。</p>
     *
     * <p><b>为什么不受选课时间窗口限制</b>：退课只受 {@code course.selectable} 约束，
     * 与选课开关、学期状态、选课时间窗口均无关——学生不应因窗口关闭而被锁定在课程中。</p>
     *
     * <p><b>事务边界</b>：方法内有两处写库（选课记录置为已退选、课程计数 -1），
     * 必须处于同一事务，否则第二步失败会留下「已退课但计数没减」的不一致。</p>
     *
     * @param courseId 课程ID
     * @return 退课结果，包含最新剩余容量
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public SelectionResultVO dropCourse(Long courseId) {
        Long studentId = SecurityUtils.requireStudentId();
        // 1. 课程存在且允许退选（course.selectable = 1）
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        BusinessException.throwIf(!Constants.STATUS_ENABLED.equals(course.getSelectable()),
            ResultCode.DROP_NOT_ALLOWED, "该课程不允许退选");
        Long semesterId = course.getSemesterId();
        BusinessException.throwIf(semesterId == null, ResultCode.COURSE_NOT_FOUND, "课程未关联学期，无法退课");

        // 2. 定位该生在本课程上的选课记录
        CourseSelection selection = baseMapper.selectOne(Wrappers.<CourseSelection>lambdaQuery()
            .eq(CourseSelection::getStudentId, studentId)
            .eq(CourseSelection::getCourseId, courseId)
            .eq(CourseSelection::getSemesterId, semesterId));
        BusinessException.throwIf(selection == null, ResultCode.COURSE_NOT_SELECTED);

        // 记录存在但状态不是「已选课」时，区分两种语义给出准确提示：
        //   status = 0（已退选）→ 语义上等同「未选该课程」，返回 3004
        //   status = 2（已修完）→ 属于不允许退课，返回 3009
        if (Constants.SELECTION_DROPPED.equals(selection.getStatus())) {
            throw new BusinessException(ResultCode.COURSE_NOT_SELECTED);
        }

        // 3. 与列表闸门同源（resolveDropBlockReason）：已修完 / 已录入成绩 /
        //    课程不可退 / 已结课，提示文案与前端 tooltip 完全一致，
        //    避免「页面说能退、接口说不能」的两套判定
        String blockReason = resolveDropBlockReason(selection, course);
        BusinessException.throwIf(blockReason != null,
            ResultCode.DROP_NOT_ALLOWED, blockReason);

        // 4. 归还 Redis 余量。脚本返回 0-归还成功 / 1-该生不在已选集合中
        //    注意：Redis 失败不阻断退课——数据库才是权威数据，
        //    余量偏差由 SelectionSyncTask 定时校正；若在此抛异常，会让学生「退不了课」
        returnReservation(courseId, studentId);
        // 5. 记录置为已退选（软删除，不物理删除）
        LocalDateTime now = LocalDateTime.now();
        baseMapper.update(null, Wrappers.<CourseSelection>lambdaUpdate()
            .eq(CourseSelection::getId, selection.getId())
            .set(CourseSelection::getStatus, Constants.SELECTION_DROPPED)
            .set(CourseSelection::getDropTime, now));
        // 6. 同步数据库计数（SQL 自带 selected_count > 0 条件，不会减成负数）
        courseMapper.decreaseSelectedCount(courseId);
        Integer remaining = currentCapacity(courseId);
        log.info("[退课] 成功 studentId={}, courseId={}, 剩余容量={}", studentId, courseId, remaining);
        return new SelectionResultVO(true, courseId, course.getCourseName(), remaining, "退课成功");
    }

    /**
     * 归还 Redis 预占（退课 / 选课回滚共用）。
     *
     * <p>脚本返回 1（学生不在已选集合中）属正常情况——例如缓存回源时该生恰好已退课，
     * 此时无需归还余量，仅记录 warn 便于排查。</p>
     */
    private void returnReservation(Long courseId, Long studentId) {
        try {
            Long result = stringRedisTemplate.execute(
                dropCourseScript,
                List.of(
                    RedisKeys.COURSE_CAPACITY + courseId,
                    RedisKeys.COURSE_SELECTED + courseId,
                    RedisKeys.COURSE_SELECT_LOCK + courseId),
                String.valueOf(studentId),
                String.valueOf(RedisKeys.DEFAULT_CACHE_SECONDS));
            if (result != null && result == LUA_DROP_LOCKED) {
                awaitCacheReady(RedisKeys.COURSE_CAPACITY + courseId);
                result = stringRedisTemplate.execute(
                    dropCourseScript,
                    List.of(
                        RedisKeys.COURSE_CAPACITY + courseId,
                        RedisKeys.COURSE_SELECTED + courseId,
                        RedisKeys.COURSE_SELECT_LOCK + courseId),
                    String.valueOf(studentId),
                    String.valueOf(RedisKeys.DEFAULT_CACHE_SECONDS));
            }
            if (result != null && result == 1L) {
                log.warn("[退课] 学生不在 Redis 已选集合中，未归还余量，courseId={}, studentId={}",
                    courseId, studentId);
            }
        } catch (Exception ex) {
            // 交由定时任务校正，不阻断退课
            log.error("[退课] 归还 Redis 余量失败，courseId={}, studentId={}，将由 SelectionSyncTask 校正",
                courseId, studentId, ex);
        }
    }

    @Override
    public int backfillSelectionScoreFromGrades() {
        int rows = baseMapper.backfillSelectionScoreFromGrades();
        if (rows > 0) {
            log.info("[数据校正] 用已发布成绩回填选课总评，影响行数={}", rows);
        }
        return rows;
    }

    @Override
    public PageResult<CourseSelection> pageMySelections(Long pageNum, Long pageSize, Long semesterId,
                                                        Integer status, String courseType,
                                                        String teacherName, String action) {
        Long studentId = SecurityUtils.requireStudentId();
        IPage<CourseSelection> page = baseMapper.selectStudentSelections(
            new Page<>(Pages.pageNum(pageNum), Pages.pageSize(pageSize)), studentId, semesterId, status, null, null,
            StrUtil.blankToDefault(StrUtil.trim(courseType), null),
            StrUtil.blankToDefault(StrUtil.trim(teacherName), null),
            StrUtil.blankToDefault(StrUtil.trim(action), null));
        // 回填退选闸门：前端据此禁用按钮并给出原因，不必等点击后由后端报 3009
        fillDropGate(page.getRecords());
        // 回填上课时间：列表页要展示「星期 节次 周次 教室」，单表查询取不到排课
        fillScheduleText(page.getRecords());
        return PageResult.of(page);
    }

    @Override
    public SelectionQuotaVO getMyQuota() {
        Long studentId = SecurityUtils.requireStudentId();
        Long semesterId = semesterService.getCurrentSemesterId();

        Student student = studentMapper.selectById(studentId);
        BigDecimal personal = student == null ? null : student.getCreditLimit();
        boolean usePersonal = personal != null && personal.compareTo(BigDecimal.ZERO) > 0;

        SelectionQuotaVO vo = new SelectionQuotaVO();
        vo.setPersonalLimit(usePersonal);
        vo.setCreditLimit(usePersonal
                ? personal
                : BigDecimal.valueOf(properties.getSelection().getMaxCredit()));
        BigDecimal selected = semesterId == null
                ? BigDecimal.ZERO
                : baseMapper.sumSelectedCredit(studentId, semesterId);
        vo.setSelectedCredit(selected == null ? BigDecimal.ZERO : selected);
        vo.setSemesterId(semesterId);
        Semester current = semesterService.getCurrentSemester();
        vo.setSemesterName(current == null ? null : current.getSemesterName());
        return vo;
    }

    @Override
    public PageResult<CourseSelection> pageCourseStudents(Long courseId, Long pageNum, Long pageSize,
                                                          String keyword, Boolean scoreEntered) {
        checkCourseAccess(courseId);
        IPage<CourseSelection> page = baseMapper.selectCourseStudents(
            new Page<>(Pages.pageNum(pageNum), Pages.pageSize(pageSize)), courseId,
            StrUtil.blankToDefault(StrUtil.trim(keyword), null), scoreEntered);
        return PageResult.of(page);
    }

    @Override
    public List<CourseSelection> listCourseStudentsForExport(Long courseId) {
        checkCourseAccess(courseId);
        return baseMapper.selectCourseStudentList(courseId);
    }

    /**
     * 校验当前用户是否有权访问指定课程的名单。
     *
     * <p>管理员不受限；教师仅能访问自己授课的课程。</p>
     *
     * <p>{@code teacherId} 为空必须单独拦：双方都是 null 时 {@code Objects.equals}
     * 会返回 true，未关联教师档案的账号就能看到任意课程的名单。</p>
     *
     * @param courseId 课程ID
     */
    private void checkCourseAccess(Long courseId) {
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);

        LoginUser loginUser = SecurityUtils.getLoginUser();
        if (loginUser.isAdmin()) {
            return;
        }
        BusinessException.throwIf(!loginUser.isTeacher()
                || loginUser.getTeacherId() == null
                || !Objects.equals(course.getTeacherId(), loginUser.getTeacherId()),
            ResultCode.NOT_COURSE_TEACHER);
    }

    /**
     * 选课前的冲突预检（对外接口），返回冲突明细，不产生任何副作用。
     *
     * <p><b>学期基准</b>：与 {@link #selectCourse(Long)} 一致，取课程所属学期。</p>
     *
     * <p>当前学期未设置时返回 {@code 5005} 而不是静默返回空列表：
     * 冲突检测 SQL 中 {@code semester_id} 是硬编码条件，传入 null 会查不到任何数据，
     * 从而让「检测通过」变成假象，这是必须避免的静默失效。</p>
     *
     * @param courseId 课程ID
     * @return 冲突列表，无冲突时返回空集合
     */
    @Override
    public List<ConflictVO> checkConflict(Long courseId) {
        Long studentId = SecurityUtils.requireStudentId();

        // 课表按学期划分，冲突比对必须在同一学期内进行，否则会与历史学期课程误判
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        Long semesterId = course.getSemesterId();
        BusinessException.throwIf(semesterId == null, ResultCode.CURRENT_SEMESTER_NOT_SET, "课程未关联学期，无法检测冲突");

        return findConflicts(studentId, courseId, semesterId);
    }

    /**
     * 按指定学期检测「目标课程」与该生「已选课程」的上课时间冲突。
     *
     * <p><b>学期为什么由调用方传入</b>：预检接口需要当前学期，而选课流程需要课程所属学期。
     * 把学期抽成参数，可让两处共用同一套判定逻辑，同时各自使用正确的基准，
     * 避免「学分按 A 学期算、冲突按 B 学期比」的错位。</p>
     *
     * <p>判定维度为「星期 + 节次区间 + 周次区间 + 周类型」，实现在
     * {@link ScheduleConflictUtils#isConflict(CourseSchedule, CourseSchedule)} 中，
     * 与排课校验（{@code CourseServiceImpl#validateScheduleConflict}）共用，避免两处行为不一致。</p>
     *
     * @param studentId  学生ID
     * @param courseId   目标课程ID
     * @param semesterId 比对所在学期ID
     * @return 冲突列表；目标课程无排课、或该生该学期无已选排课时返回空集合
     */
    private List<ConflictVO> findConflicts(Long studentId, Long courseId, Long semesterId) {
        // 目标课程的排课。没有排课（如纯线上课）时不存在冲突
        List<CourseSchedule> schedules = scheduleMapper.selectByCourseId(courseId);
        if (schedules.isEmpty()) {
            return Collections.emptyList();
        }

        // 该学生本学期的排课（SQL 已限定 status = 1，不含已退选）
        List<CourseSchedule> selectedSchedules = scheduleMapper.selectByStudentSelection(studentId, semesterId);
        if (selectedSchedules.isEmpty()) {
            return Collections.emptyList();
        }

        // 两两比对，命中即记录一条冲突信息，供前端逐条展示
        List<ConflictVO> conflicts = new ArrayList<>();
        for (CourseSchedule schedule : schedules) {
            for (CourseSchedule selected : selectedSchedules) {
                // 目标课程可能已在已选列表中（重复选课场景），跳过自身避免误报冲突
                if (Objects.equals(schedule.getCourseId(), selected.getCourseId())) {
                    continue;
                }
                if (ScheduleConflictUtils.isConflict(schedule, selected)) {
                    conflicts.add(toConflictVO(schedule, selected));
                }
            }
        }
        return conflicts;
    }

    /**
     * 构造冲突提示信息。
     *
     * @param target   本次准备选修的课程排课
     * @param selected 学生已选课程的排课
     * @return 冲突信息，描述以「已选课程」为主体，便于学生定位是撞了哪门课
     */
    private ConflictVO toConflictVO(CourseSchedule target, CourseSchedule selected) {
        String day = ScheduleConflictUtils.dayText(target.getDayOfWeek());
        String section = ScheduleConflictUtils.sectionText(target.getStartSection(), target.getEndSection());
        String week = ScheduleConflictUtils.weekText(defaultStartWeek(target), defaultEndWeek(target), target.getWeekType());

        String description = String.format("与已选课程《%s》的 %s %s %s 时间冲突", StrUtil.blankToDefault(selected.getCourseName(), "未知课程"), day, section, week);

        return new ConflictVO(selected.getCourseName(), selected.getCourseCode(), description, target.getDayOfWeek(), section, week);
    }

    /**
     * 起始周默认值：未指定时视为第 1 周
     */
    private int defaultStartWeek(CourseSchedule schedule) {
        return schedule.getStartWeek() == null ? ScheduleConflictUtils.DEFAULT_START_WEEK : schedule.getStartWeek();
    }

    /**
     * 结束周默认值：未指定时视为第 16 周
     */
    private int defaultEndWeek(CourseSchedule schedule) {
        return schedule.getEndWeek() == null ? ScheduleConflictUtils.DEFAULT_END_WEEK : schedule.getEndWeek();
    }

    /**
     * 单门课程的缓存预热数据：一次 pipeline 提交所需的最小信息集。
     *
     * <p><b>为什么需要这个载体</b>：缓存预热要执行「查询数据库 → 写入 Redis」两步。
     * 若在同一个循环里逐门课程调用 {@code executePipelined}，网络往返次数等于课程数（N 次）。
     * 因此先在第一轮循环中把结果暂存为 {@code CourseCachePayload}，
     * 再统一遍历该列表，把全部 Redis 命令合并到<b>一次</b> pipeline 提交，
     * 从而把 N 次往返压缩为 1 次。</p>
     *
     * <p>使用 {@code record} 而非普通类，是因为它只承担不可变的数据传输职责，
     * 不包含任何行为：编译器会自动生成规范构造器、访问器方法
     * （{@code courseId()} / {@code studentIds()} / {@code remaining()}）以及
     * {@code equals} / {@code hashCode} / {@code toString}，无需手写样板代码。</p>
     *
     * <p><b>字段在 Redis 写入中的作用</b>：</p>
     * <ul>
     *   <li>{@code courseId} —— 拼接两个 Redis Key：
     *       {@code elective:course:capacity:{courseId}} 与 {@code elective:course:selected:{courseId}}</li>
     *   <li>{@code studentIds} —— 写入已选学生集合（Set），作为选课查重（{@code SISMEMBER}）的依据</li>
     *   <li>{@code remaining} —— 写入剩余容量（String），供选课脚本 {@code DECR} 扣减</li>
     * </ul>
     *
     * @param courseId   课程ID
     * @param studentIds 真实已选学生ID（已去重，字符串形式）；无学生时为空集合，不可为 {@code null}
     * @param remaining  剩余容量，取值不小于 0（{@code maxCapacity - 已选人数}，负数按 0 处理）
     */
    private record CourseCachePayload(Long courseId, List<String> studentIds, int remaining) {
    }

    @Override
    public void preloadCourseCache(Long semesterId) {
        // 1. 查询目标课程：status = 1（正常）；若指定了学期则加学期条件
        List<Course> courses = courseMapper.selectList(Wrappers.<Course>lambdaQuery().eq(Course::getStatus, 1).eq(semesterId != null, Course::getSemesterId, semesterId));
        if (courses.isEmpty()) {
            log.warn("[缓存预热] 未找到可预热课程，semesterId={}", semesterId);
            return;
        }

        // 2. 一次查出所有课程的有效选课学生，避免逐门课程查询（N 次 IO 压缩为 1 次）
        List<Long> courseIds = courses.stream().map(Course::getId).toList();
        List<CourseSelection> validSelections = baseMapper.selectValidSelectionsByCourseIds(courseIds);

        // 在内存中按课程分组，得到每门课程的已选学生ID集合
        Map<Long, Set<String>> studentIdsByCourse = new HashMap<>();
        for (CourseSelection selection : validSelections) {
            studentIdsByCourse.computeIfAbsent(selection.getCourseId(), key -> new HashSet<>()).add(String.valueOf(selection.getStudentId()));
        }

        // 3. 计算每门课程待写入 Redis 的剩余容量
        List<CourseCachePayload> payloads = new ArrayList<>(courses.size());
        int studentCount = 0;
        for (Course course : courses) {
            // 该课程的已选学生（数据库查不到时为空的不可变集合）
            List<String> studentIds = List.copyOf(studentIdsByCourse.getOrDefault(course.getId(), Set.of()));
            int maxCapacity = course.getMaxCapacity() == null ? 0 : course.getMaxCapacity();
            int remaining = Math.max(maxCapacity - studentIds.size(), 0);

            payloads.add(new CourseCachePayload(course.getId(), studentIds, remaining));
            studentCount += studentIds.size();
        }

        // 4. 所有课程的 Redis 命令合并为一次 pipeline 提交，把 N 轮往返压缩为 1 轮
        stringRedisTemplate.executePipelined(new SessionCallback<Object>() {
            @Override
            @SuppressWarnings({"rawtypes", "unchecked"})
            public Object execute(RedisOperations operations) {
                for (CourseCachePayload payload : payloads) {
                    Long courseId = payload.courseId();

                    // 4.1 重建「已选学生集合」：先删后写，保证与数据库一致（幂等）
                    // 空集合时 key 不存在，expire 不生效；此后首次选课由 select_course.lua 补齐 TTL
                    String selectedKey = RedisKeys.COURSE_SELECTED + courseId;
                    operations.delete(selectedKey);
                    if (!payload.studentIds().isEmpty()) {
                        operations.opsForSet().add(selectedKey, payload.studentIds().toArray(new String[0]));
                        operations.expire(selectedKey, RedisKeys.DEFAULT_CACHE_MINUTES, TimeUnit.MINUTES);
                    }

                    // 4.2 写入「剩余容量」：覆盖写，即使为 0 也要写；容量 key 与集合 key 同生命周期
                    String capacityKey = RedisKeys.COURSE_CAPACITY + courseId;
                    operations.opsForValue().set(capacityKey, String.valueOf(payload.remaining()), RedisKeys.DEFAULT_CACHE_MINUTES, TimeUnit.MINUTES);
                }
                return null;
            }
        });

        log.info("[缓存预热] 完成，课程数={}，涉及选课记录数={}，semesterId={}", payloads.size(), studentCount, semesterId);
    }

    /**
     * 同步选课人数：以数据库真实选课数为准，校正「数据库计数 + Redis 容量 + Redis 已选集合」。
     *
     * <p><b>为什么以数据库为准</b>：选课路径是「Redis 预占 → 落库」，Redis 是性能层、
     * 数据库是权威层。任何一次回滚失败或人工改库都可能造成偏差，
     * 用数据库反向校正 Redis 才是收敛方向。</p>
     *
     * <p><b>为什么容量与集合必须一起校正</b>：容量（String）决定能否继续选课，
     * 已选集合（Set）是 Lua 脚本中 {@code SISMEMBER} 查重的唯一依据，二者语义耦合：</p>
     * <ul>
     *   <li>集合残留已退课学生 → 该生重新选课被误判为「已选过」，返回 3003；</li>
     *   <li>集合缺失成员 → 同一学生可被重复选入（虽由数据库唯一键兜底，
     *       但要多走一次写库才会失败）。</li>
     * </ul>
     * <p>因此两者必须同源、同 TTL 一起写回（集合 key 缺少 TTL 正是历史上踩过的坑）。</p>
     *
     * <p><b>触发条件（三方比对）</b>：数据库计数、Redis 容量、集合基数任一不符即修复。
     * 若只比对数据库计数，则「数据库没问题、Redis 余量被写错」的场景会被直接跳过，
     * 而验收清单明确要求「手工制造数据偏差后，同步接口能校正」。</p>
     *
     * <p><b>性能取舍</b>：数据库侧用一次批量查询取出全部课程的选课记录并按课程分组，
     * 替代逐门 {@code selectCount}（N 次查询压缩为 1 次），分组结果同时就是重建集合的成员列表；
     * Redis 侧只对判定为偏差的课程执行写回，避免在选课进行中无谓刷新健康课程的缓存。</p>
     *
     * <p><b>建议执行时机</b>：低峰或关闭选课的时段。若在选课进行中运行，
     * 写回容量可能覆盖并发请求刚完成的扣减，造成 1 个余量的瞬时偏差。</p>
     */
    @Override
    public void syncSelectionCount() {
        // 1. 取全部在架课程（不按学期过滤：历史学期课程的计数同样需要校正）
        List<Course> courses = courseMapper.selectList(Wrappers.<Course>lambdaQuery()
            .eq(Course::getStatus, Constants.COURSE_STATUS_NORMAL));
        if (courses.isEmpty()) {
            log.warn("[人数同步] 无可同步课程");
            return;
        }
        List<Long> courseIds = courses.stream().map(Course::getId).toList();

        // 2. 一次批量查出全部课程的有效选课记录（SQL 已限定 status = 1、deleted = 0），
        //    按 courseId 分组后：分组大小即真实人数，成员列表即重建 Redis 集合所需数据
        Map<Long, Set<String>> studentIdsByCourse = new HashMap<>();
        for (CourseSelection selection : baseMapper.selectValidSelectionsByCourseIds(courseIds)) {
            studentIdsByCourse
                .computeIfAbsent(selection.getCourseId(), key -> new HashSet<>())
                .add(String.valueOf(selection.getStudentId()));
        }

        int fixedCount = 0;
        int skippedCount = 0;
        for (Course course : courses) {
            Long courseId = course.getId();
            Set<String> studentIds = studentIdsByCourse.getOrDefault(courseId, Set.of());
            int real = studentIds.size();
            int recorded = course.getSelectedCount() == null ? 0 : course.getSelectedCount();
            int maxCapacity = course.getMaxCapacity() == null ? 0 : course.getMaxCapacity();
            int expected = Math.max(maxCapacity - real, 0);

            // 3. 三方比对，任一不符即需修复
            boolean dbMismatch = real != recorded;
            String cachedCapacity = stringRedisTemplate.opsForValue()
                .get(RedisKeys.COURSE_CAPACITY + courseId);
            boolean capacityMismatch = cachedCapacity == null
                || !String.valueOf(expected).equals(cachedCapacity);
            Long cachedSetSize = stringRedisTemplate.opsForSet()
                .size(RedisKeys.COURSE_SELECTED + courseId);
            int setSize = cachedSetSize == null ? 0 : cachedSetSize.intValue();
            boolean setMismatch = setSize != real;

            if (!dbMismatch && !capacityMismatch && !setMismatch) {
                continue;
            }

            // 4. 数据库计数偏差：按真实值重置（XML 内部按 status = 1 重新统计）
            if (dbMismatch) {
                courseMapper.syncSelectedCount(courseId);
            }

            String lockKey = RedisKeys.COURSE_SELECT_LOCK + courseId;
            String lockToken = UUID.randomUUID().toString();
            Boolean locked = stringRedisTemplate.opsForValue()
                .setIfAbsent(lockKey, lockToken, Duration.ofSeconds(CACHE_LOCK_TTL_SECONDS));
            boolean written = false;
            if (Boolean.TRUE.equals(locked)) {
                try {
                    written = rebuildCourseCacheLocked(courseId, course, lockToken);
                } finally {
                    releaseRebuildLock(lockKey, lockToken);
                }
            } else {
                log.warn("[人数同步] 课程正在回源，跳过 Redis 写回 courseId={}", courseId);
            }

            if (!written) {
                // 未写回时不能记为「已校正」，否则任务日志会掩盖真实未修复的课程
                skippedCount++;
                continue;
            }

            fixedCount++;
            log.info("[人数同步] 校正课程 courseId={}, 库内计数 {} -> {}, 集合 {} -> {}, 余量重算为 {}",
                courseId, recorded, real, setSize, real, expected);
        }
        log.info("[人数同步] 完成，共检查 {} 门课程，校正 {} 门，跳过 {} 门",
            courses.size(), fixedCount, skippedCount);
    }

    /**
     * 可选课程查询（学生视角），返回带「实时余量」与「是否已选」标记的课程分页。
     *
     * <p>余量优先读 Redis（选课期间的真实可用量），Redis 缺失的课程回退到
     * {@code maxCapacity - selectedCount} 计算，避免缓存未预热时列表余量全部为空。</p>
     *
     * @param query     查询条件，其 {@code semesterId} 为空时回退到当前学期
     * @param studentId 学生ID，用于标记每门课程的 {@code selected} 字段
     * @return 课程分页结果
     */
    @Override
    public PageResult<Course> pageAvailableCourses(CourseQueryDTO query, Long studentId) {
        // 1. 分页查询课程（SQL 已联表教师、院系、学期，并支持各类筛选条件）
        query.setPageNum(Pages.pageNum(query.getPageNum()));
        query.setPageSize(Pages.pageSize(query.getPageSize()));
        // 「已选/可选」筛选依赖学生身份，必须由服务层注入，不能信任前端传值
        query.setFilterStudentId(studentId);
        IPage<Course> page = courseMapper.selectCoursePage(new Page<>(query.getPageNum(), query.getPageSize()), query);
        List<Course> courses = page.getRecords();
        if (courses.isEmpty()) {
            return PageResult.of(page);
        }
        //  2. 批量读取 Redis 余量（multiGet），为空则回退到 course.selected_count 计算
        List<Long> courseIds = courses.stream().map(Course::getId).toList();
        Map<Long, Integer> remainingByCourse = loadRemainingCapacity(courseIds);
        //  3. 查询该学生已选课程ID集合，为每门课程设置 selected 标记
        Set<Long> selectedCourseIds = new HashSet<>();
        Long semesterId = query.getSemesterId() != null ? query.getSemesterId() : semesterService.getCurrentSemesterId();
        if (semesterId != null) {
            selectedCourseIds.addAll(baseMapper.selectSelectedCourseIds(studentId, semesterId));
        }
        // 4. 逐门课程填充「实时余量」与「是否已选」两个展示字段
        for (Course course : courses) {
            course.setRemainingCapacity(remainingByCourse.get(course.getId()));
            course.setSelected(selectedCourseIds.contains(course.getId()));
        }

        // 5. 已选课程回填退选闸门：与 dropCourse 共用同一套判定，
        //    前端据此禁用「退选」并展示原因，避免点击后才被 3009 打断
        fillCourseDropGate(courses, studentId, semesterId);

        // 6. 用 Redis 实时余量精修「可选/已满」筛选结果（见方法注释）
        List<Course> refined = refineByRealtimeCapacity(courses, query.getSelectionFilter());
        if (refined.size() != courses.size()) {
            page.setRecords(refined);
            page.setTotal(Math.max(0, page.getTotal() - (courses.size() - refined.size())));
        }

        // 6. 批量填充「历史平均分」展示字段
        fillAvgScores(refined);
        return PageResult.of(page);
    }

    /**
     * 给列表中「已选」的课程回填退选闸门。
     *
     * <p>判定完全复用 {@link #resolveDropBlockReason}，与 {@link #dropCourse(Long)}
     * 的拦截条件一一对应；前端只负责渲染，不再自己拼「status=1 就能退」的条件。</p>
     *
     * <p>选课记录按课程批量查询，一页 N 门已选课程只产生 1 次查询。</p>
     *
     * @param courses    当前页课程（已回填 {@code selected}）
     * @param studentId  学生ID
     * @param semesterId 查询学期
     */
    private void fillCourseDropGate(List<Course> courses, Long studentId, Long semesterId) {
        List<Course> selectedCourses = courses.stream()
                .filter(c -> Boolean.TRUE.equals(c.getSelected()))
                .toList();
        if (selectedCourses.isEmpty()) {
            return;
        }
        List<Long> courseIds = selectedCourses.stream().map(Course::getId).toList();
        List<CourseSelection> selections = baseMapper.selectStudentSelectionsByCourseIds(
                studentId, semesterId, courseIds);
        Map<Long, CourseSelection> byCourse = new HashMap<>(selections.size());
        for (CourseSelection selection : selections) {
            byCourse.putIfAbsent(selection.getCourseId(), selection);
        }
        for (Course course : selectedCourses) {
            CourseSelection selection = byCourse.get(course.getId());
            String reason = selection == null
                    ? "未找到选课记录，不可退选"
                    : resolveDropBlockReason(selection, course);
            course.setDropAllowed(reason == null);
            course.setDropBlockReason(reason);
        }
    }

    /**
     * 用 Redis 实时余量精修「可选 / 已满」筛选结果。
     *
     * <p><b>为什么 SQL 过滤后还要再筛一次</b>：SQL 依据 {@code course.selected_count}，
     * 该计数由选课流程与定时任务维护，选课高峰期间可能与 Redis 余量存在短暂偏差，
     * 导致余量已经是 0 的课程仍出现在「可选」列表里，学生点进去才被拒绝。</p>
     *
     * <p>余量为 null 时按「有余量」处理，与 {@code loadRemainingCapacity} 的兜底一致。</p>
     *
     * @param courses 已回填 {@code remainingCapacity} 的课程列表
     * @param filter  列表筛选：available/full 才需要精修，其它取值原样返回
     * @return 精修后的课程列表（不修改入参集合）
     */
    private List<Course> refineByRealtimeCapacity(List<Course> courses, String filter) {
        boolean available = "available".equals(filter);
        boolean full = "full".equals(filter);
        if (courses.isEmpty() || (!available && !full)) {
            return courses;
        }
        List<Course> result = new ArrayList<>(courses.size());
        for (Course course : courses) {
            Integer remaining = course.getRemainingCapacity();
            boolean hasRemaining = remaining == null || remaining > 0;
            if (available && !hasRemaining) {
                continue;
            }
            if (full && hasRemaining) {
                continue;
            }
            result.add(course);
        }
        return result;
    }

    /**
     * 教务代选弹窗的「可选课程」列表：在学生视角列表基础上排除该生已选课程。
     *
     * <p><b>为什么不直接改 {@link #pageAvailableCourses}</b>：学生选课页需要保留已选课程
     * 来展示「已选」状态并统计已选学分，若通用方法一律排除，学生端的学分汇总会恒为 0。
     * 因此排除条件只由本方法（管理端专用）注入。</p>
     *
     * @param query     查询条件
     * @param studentId 目标学生ID（来自路径参数，调用方已校验管理员角色）
     * @return 该生尚未选修的课程分页
     */
    @Override
    public PageResult<Course> pageStudentAvailableCourses(CourseQueryDTO query, Long studentId) {
        query.setExcludeStudentId(studentId);
        return pageAvailableCourses(query, studentId);
    }

    /**
     * 批量填充课程的历史平均成绩（展示字段）。
     *
     * <p><b>为什么必须批量</b>：逐门查会在 N 门课程时产生 N 次查询（N+1 问题），
     * 选课高峰会放大到数据库。这里用一次 {@code IN (...)} 聚合取回全部课程的平均分。</p>
     *
     * <p><b>为什么 avgScore 允许为 null</b>：新开课或尚无已发布成绩的课程没有平均分，
     * 此时应留空由前端隐藏标签。若填 0，用户会误以为「该课平均分是 0」。</p>
     *
     * <p><b>空列表短路</b>：courseIds 为空时不能执行查询，
     * 否则 MyBatis 拼出 {@code IN ()} 直接 SQL 语法错误。</p>
     *
     * @param courses 课程列表（非空）
     */
    private void fillAvgScores(List<Course> courses) {
        if (courses.isEmpty()) {
            return;
        }
        List<Long> courseIds = courses.stream().map(Course::getId).toList();
        List<Course> avgRows = gradeMapper.selectCourseAvgScores(courseIds);
        if (avgRows.isEmpty()) {
            return;
        }
        Map<Long, BigDecimal> avgById = new HashMap<>(avgRows.size());
        for (Course row : avgRows) {
            avgById.put(row.getId(), row.getAvgScore());
        }
        for (Course course : courses) {
            course.setAvgScore(avgById.get(course.getId()));
        }
    }

    /**
     * 批量获取课程实时余量。
     *
     * <p>优先读取 Redis；Redis 中缺失的课程按数据库兜底值补充，
     * 避免因缓存未预热导致列表余量全部为空。</p>
     *
     * @param courseIds 课程ID列表（非空）
     * @return 课程ID -> 剩余容量
     */
    private Map<Long, Integer> loadRemainingCapacity(List<Long> courseIds) {
        List<String> capacityKeys = courseIds.stream().map(id -> RedisKeys.COURSE_CAPACITY + id).toList();
        // 一次取回全部容量值，顺序与 courseIds 一一对应；不存在的 key 返回 null
        List<String> values = stringRedisTemplate.opsForValue().multiGet(capacityKeys);
        Map<Long, Integer> result = new HashMap<>(courseIds.size());
        List<Long> cacheMissIds = new ArrayList<>();
        for (int i = 0; i < courseIds.size(); i++) {
            String value = values == null ? null : values.get(i);
            Integer parsed = parseCapacity(value);
            if (parsed == null) {
                cacheMissIds.add(courseIds.get(i));
            } else {
                result.put(courseIds.get(i), parsed);
            }
        }
        // 缓存缺失的回退到数据库计算：余量 = 最大容量 - 已选人数（不小于 0）
        if (!cacheMissIds.isEmpty()) {
            List<Course> courses = courseMapper.selectBatchIds(cacheMissIds);
            for (Course course : courses) {
                int maxCapacity = course.getMaxCapacity() == null ? 0 : course.getMaxCapacity();
                int selectedCount = course.getSelectedCount() == null ? 0 : course.getSelectedCount();
                result.put(course.getId(), Math.max(maxCapacity - selectedCount, 0));
            }
        }
        return result;
    }

    /**
     * 解析 Redis 中的剩余容量。
     *
     * <p>委托给 {@link RedisValueUtils}，与 {@code CourseServiceImpl} 共用同一套容错口径：
     * 非法值一律视为「缓存缺失」并回源重建，避免一个脏 key 让课程列表接口 500。</p>
     */
    private Integer parseCapacity(String value) {
        return RedisValueUtils.parseNonNegativeInt(value);
    }

    // ==================== 教务代选（管理员） ====================

    /**
     * 查询指定学生的选课记录（管理员视角）。
     *
     * <p><b>为什么必须校验角色</b>：学生ID 来自请求参数而非登录态，
     * 若不校验，任何登录用户都能通过改参数查别人的选课记录（水平越权）。
     * 这是本方法与 {@link #pageMySelections} 的本质差异——
     * 后者从登录态取学生ID，天然免疫越权。</p>
     *
     * <p><b>为什么先校验学生存在</b>：学生被删除后查询会返回空列表，
     * 管理员无法区分「该生确实没选课」与「该生不存在」，
     * 提前拦截可给出明确提示。</p>
     *
     * @param studentId  目标学生ID
     * @param pageNum    页码
     * @param pageSize   每页条数
     * @param semesterId 学期ID（可选，不传则查询全部学期）
     * @param status     选课状态（可选）：0-已退选 1-已选课 2-已修完
     * @param selectType 选课方式（可选）：1-学生自选 2-教务代选
     * @param keyword    课程名称/编号关键字（可选）
     * @return 分页选课记录
     */
    @Override
    public PageResult<CourseSelection> pageStudentSelections(Long studentId, Long pageNum,
                                                             Long pageSize, Long semesterId, Integer status,
                                                             Integer selectType, String keyword) {
        requireAdmin();
        BusinessException.throwIf(studentId == null, ResultCode.PARAM_ERROR);
        // 学生可能已被删除，提前拦截给出明确提示，避免返回空列表被误认为「该生没选课」
        BusinessException.throwIf(studentMapper.selectById(studentId) == null,
            ResultCode.STUDENT_NOT_FOUND);

        // 分页参数经 Pages 归一化（null/越界等异常输入统一兜底为合法值）
        IPage<CourseSelection> page = baseMapper.selectStudentSelections(
            new Page<>(Pages.pageNum(pageNum), Pages.pageSize(pageSize)),
            studentId, semesterId, status,
            selectType, StrUtil.blankToDefault(StrUtil.trim(keyword), null), null, null, null);
        // 代退选弹窗与「我的选课」共用同一套闸门，避免两处判定不一致
        fillDropGate(page.getRecords());
        return PageResult.of(page);
    }

    /**
     * 批量回填选课记录的排课文本（星期 / 节次 / 周次 / 教室）。
     *
     * <p>「我的选课」要展示上课时间，而选课记录表本身只有 course_id：
     * 这里按学期分组批量查排课，避免逐条回表（一页 10 条就是 10 次额外查询）。</p>
     *
     * @param records 选课记录列表（可为空）
     */
    private void fillScheduleText(List<CourseSelection> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        Map<Long, List<Long>> courseIdsBySemester = new LinkedHashMap<>();
        for (CourseSelection record : records) {
            if (record.getSemesterId() == null || record.getCourseId() == null) {
                continue;
            }
            courseIdsBySemester.computeIfAbsent(record.getSemesterId(), k -> new ArrayList<>())
                .add(record.getCourseId());
        }
        Map<Long, String> textByCourse = new HashMap<>();
        courseIdsBySemester.forEach((semesterId, courseIds) ->
            scheduleMapper.selectByCourseIds(courseIds, semesterId).forEach(schedule ->
                textByCourse.merge(schedule.getCourseId(), scheduleTextOf(schedule),
                    (a, b) -> a + "；" + b)));
        for (CourseSelection record : records) {
            // 一门课可能有多段排课，用「；」拼接；完全没排课时给出明确文案而不是空串
            record.setScheduleText(textByCourse.getOrDefault(record.getCourseId(), "暂未排课"));
        }
    }

    /**
     * 单段排课的可读文本，形如「周三 3-4节 1-16周 A101」。
     *
     * @param schedule 排课记录（已联表教室）
     * @return 展示文本；教室为空时只返回时间部分
     */
    private String scheduleTextOf(CourseSchedule schedule) {
        String text = String.format("%s %s %s",
            ScheduleConflictUtils.dayText(schedule.getDayOfWeek()),
            ScheduleConflictUtils.sectionText(schedule.getStartSection(), schedule.getEndSection()),
            ScheduleConflictUtils.weekText(defaultStartWeek(schedule), defaultEndWeek(schedule),
                schedule.getWeekType()));
        String room = StrUtil.nullToEmpty(schedule.getBuilding()) + StrUtil.nullToEmpty(schedule.getRoomNo());
        return room.isBlank() ? text : text + " " + room;
    }

    /**
     * 回填「是否可退选」与不可退选原因。
     *
     * <p>退选条件原先只写在 {@link #dropCourse(Long)} 里，前端各页面各自判断
     * （一处看 {@code score}、一处不看），会出现「按钮可点但接口报 3009」。
     * 这里统一计算并随列表返回，前端只负责渲染。</p>
     *
     * <p>课程信息按批查询，避免逐行回表（一页 10 条就是 10 次额外查询）。</p>
     *
     * @param records 选课记录列表（可为空）
     */
    private void fillDropGate(List<CourseSelection> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        List<Long> courseIds = records.stream()
            .map(CourseSelection::getCourseId)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
        Map<Long, Course> courseMap = courseIds.isEmpty()
            ? Map.of()
            : courseMapper.selectBatchIds(courseIds).stream()
                .collect(Collectors.toMap(Course::getId, c -> c, (a, b) -> a));
        for (CourseSelection row : records) {
            String reason = resolveDropBlockReason(row, courseMap.get(row.getCourseId()));
            row.setDropAllowed(reason == null);
            row.setDropBlockReason(reason);
        }
    }

    /**
     * 判定单条选课记录为何不可退选。
     *
     * <p>与 {@code dropCourse} 的实际拦截条件一一对应；返回 {@code null} 表示可退。
     * 顺序按「学生最能理解的原因」排列：先状态，再成绩，最后课程自身状态。</p>
     *
     * @param selection 选课记录
     * @param course    对应课程（可能为 null，表示课程已删除）
     * @return 不可退选原因；可退选时返回 {@code null}
     */
    private String resolveDropBlockReason(CourseSelection selection, Course course) {
        if (Constants.SELECTION_DROPPED.equals(selection.getStatus())) {
            return "该课程已退选";
        }
        if (!Constants.SELECTION_SELECTED.equals(selection.getStatus())) {
            return "该课程已修完，不可退选";
        }
        if (selection.getScore() != null) {
            return "该课程已录入成绩，不可退选";
        }
        if (course == null) {
            return "课程不存在或已删除";
        }
        if (!Constants.STATUS_ENABLED.equals(course.getSelectable())) {
            return "该课程不允许退选";
        }
        if (Constants.COURSE_STATUS_FINISHED.equals(course.getStatus())) {
            return "课程已结课，不可退选";
        }
        return null;
    }

    /**
     * 校验当前登录用户为管理员。
     *
     * <p><b>为什么在 Service 层再校验一次</b>：Controller 层的
     * {@code @PreAuthorize} 只覆盖经过该 Controller 的请求，
     * 而 Service 方法可能被其它入口（定时任务、内部调用、后续新增的 Controller）复用。
     * 把权限校验放在 Service 内部，才能保证无论从哪个入口进入都受约束。</p>
     *
     * <p>校验失败抛 {@code ROLE_NOT_ALLOWED}，与全局异常处理配合返回 403 语义。</p>
     */
    private void requireAdmin() {
        BusinessException.throwIf(!SecurityUtils.getLoginUser().isAdmin(),
            ResultCode.ROLE_NOT_ALLOWED, "仅管理员可执行该操作");
    }

    /**
     * 教务代选：为学生手工添加一门课程。
     *
     * <p><b>为什么绕过选课窗口</b>：代选是教务在选课结束后补救学生漏选、退选误操作等场景，
     * 若仍受时间窗口限制则该功能形同虚设。但<b>容量、学分、冲突、重复选课这些
     * 数据正确性约束必须保留</b>——绕过它们会直接破坏数据一致性。</p>
     *
     * <p><b>课程状态仍要求「正常」</b>：已下架或已结课的课程不应再产生新的选课记录。</p>
     *
     * <p><b>事务与并发</b>：与 {@link #selectCourse} 相同——先 Redis 预占，
     * 再在事务内锁定学生行复检后落库，失败归还预占。锁定的是<b>被代选学生</b>的行，
     * 因为需要串行化的是「该学生的学分与冲突状态」。</p>
     *
     * <p><b>与 {@link #selectCourse} 的校验差异对照</b>（代选<b>跳过</b>的仅前两项）：</p>
     * <ul>
     *   <li>选课开关（配置 + Redis 动态开关）—— 学生校验，代选<b>跳过</b></li>
     *   <li>学期状态与选课时间窗口 —— 学生校验，代选<b>跳过</b></li>
     *   <li>课程存在且 {@code status = 1} —— 两者均校验</li>
     *   <li>学分上限 —— 两者均校验</li>
     *   <li>时间冲突（四维判定）—— 两者均校验</li>
     *   <li>容量与重复选课 —— 两者均校验</li>
     * </ul>
     *
     * @param studentId 目标学生ID
     * @param courseId  课程ID
     * @param reason    代选原因（不少于 2 个字符），随操作日志落库供审计追溯
     * @return 代选结果，包含最新剩余容量
     */
    @Override
    public SelectionResultVO adminAddSelection(Long studentId, Long courseId, String reason) {
        requireAdmin();
        // 代选原因必填：随操作日志（@OperationLog saveParam）落库，供后续审计追溯
        BusinessException.throwIf(StrUtil.isBlank(reason) || reason.trim().length() < 2,
            ResultCode.PARAM_ERROR, "请填写代选原因（不少于 2 个字符）");
        BusinessException.throwIf(studentId == null, ResultCode.PARAM_ERROR);
        BusinessException.throwIf(courseId == null, ResultCode.PARAM_ERROR);
        BusinessException.throwIf(studentMapper.selectById(studentId) == null,
            ResultCode.STUDENT_NOT_FOUND);
        // 课程校验：代选虽绕过时间窗口，但课程本身必须存在、处于「正常」状态且关联学期。
        // 已下架/已结课的课程再产生选课记录会破坏课表与成绩数据的一致性。
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        BusinessException.throwIf(!Constants.COURSE_STATUS_NORMAL.equals(course.getStatus()),
            ResultCode.COURSE_NOT_FOUND, "该课程当前不可选（已下架或已结课）");
        // 学期从课程反查，而非取「当前学期」——代选可能发生在选课期之外，
        // 此时当前学期未必是课程的所属学期，用当前学期会导致校验与落库都错位。
        Long semesterId = course.getSemesterId();
        BusinessException.throwIf(semesterId == null, ResultCode.COURSE_NOT_FOUND, "课程未关联学期，无法代选");

        // ---------------- 第一轮校验（无锁，快速失败） ----------------
        // 先做一遍廉价校验，让绝大多数非法请求在进入事务前就被拒绝，减少锁竞争与事务开销。
        // 学分与冲突：与学生选课同一套逻辑，代选同样不该制造冲突课表或超学分。
        checkCreditLimit(studentId, semesterId, course);
        List<ConflictVO> conflicts = findConflicts(studentId, courseId, semesterId);
        if (!conflicts.isEmpty()) {
            throw new BusinessException(ResultCode.COURSE_TIME_CONFLICT, conflicts.get(0).getDescription());
        }

        // ---------------- Redis 原子预占 ----------------
        // prepareCourseCache 保证容量与已选集合两个 Key 就绪后再执行 Lua，
        // 否则脚本会因 capacityKey 不存在而返回 LUA_CACHE_NOT_READY(3)。
        prepareCourseCache(courseId, course);

        int result = normalizeLuaResult(executeSelectCourseScript(courseId, studentId));
        // 缓存可能刚好在两步之间过期，此处重试一次：重建缓存后再试，
        // 仍失败才向上抛出 3010，避免因一次偶发的过期而让教务操作失败。
        if (result == LUA_CACHE_NOT_READY) {
            prepareCourseCache(courseId, course);
            result = normalizeLuaResult(executeSelectCourseScript(courseId, studentId));
        }
        // Lua 约定返回值：0-成功 1-已选过 2-余量不足 3-缓存未就绪；其余视为异常
        switch (result) {
            case LUA_OK -> {
                // 预占成功，继续落库
            }
            case LUA_ALREADY_SELECTED -> throw new BusinessException(ResultCode.COURSE_ALREADY_SELECTED);
            case LUA_FULL -> throw new BusinessException(ResultCode.COURSE_FULL);
            case LUA_CACHE_NOT_READY -> throw new BusinessException(ResultCode.COURSE_CACHE_NOT_READY);
            default -> throw new BusinessException(ResultCode.SYSTEM_BUSY);
        }

        // ---------------- 第二轮校验 + 落库（事务内，锁定学生行） ----------------
        // 为什么要复检：预占只保证了「课程容量」的原子性，但学分与时间冲突依赖的是
        // 「该学生已选课程集合」，这一集合在预占到落库之间可能被并发选课改变。
        // 因此锁住学生行再复检，把「同一学生的选课决策」串行化。
        try {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                lockStudentRow(studentId);
                checkCreditLimit(studentId, semesterId, course);
                List<ConflictVO> lockedConflicts = findConflicts(studentId, courseId, semesterId);
                if (!lockedConflicts.isEmpty()) {
                    throw new BusinessException(ResultCode.COURSE_TIME_CONFLICT,
                        lockedConflicts.get(0).getDescription());
                }
                persistAdminSelection(studentId, courseId, semesterId);
                // 数据库层兜底：若已选人数已达上限则返回 0，说明并发的其他请求抢先占满，
                // 此时回滚而非超卖（Redis 与 DB 双保险）。
                if (courseMapper.increaseSelectedCount(courseId) == 0) {
                    throw new BusinessException(ResultCode.COURSE_FULL);
                }
            });
        } catch (RuntimeException e) {
            // 落库失败必须归还 Redis 预占：Redis 是余量主数据，
            // 若不归还会出现「Redis 已扣减、数据库无记录」的永久偏差。
            rollbackReservation(courseId, studentId);
            throw e;
        }

        Integer remaining = currentCapacity(courseId);
        log.info("[教务代选] 成功 studentId={}, courseId={}, 剩余容量={}", studentId, courseId, remaining);
        return new SelectionResultVO(true, courseId, course.getCourseName(), remaining, "代选成功");
    }

    /**
     * 代选落库：逻辑与 {@link #persistSelection} 一致，仅 {@code selectType} 写入 2。
     *
     * <p><b>为什么不复用 {@code persistSelection}</b>：给后者加一个 selectType 参数
     * 会改动已验证的学生选课主路径；拆成独立私有方法，
     * 既能共用「有记录则复用、无记录则新增」的策略，又互不影响。</p>
     *
     * <p><b>为什么优先复用历史记录</b>：{@code course_selection} 存在
     * {@code (student_id, course_id, semester_id)} 唯一索引。
     * 学生退课后记录仍在（软删除），若直接 INSERT 会撞唯一键；
     * 复用旧记录既能避免冲突，又能保留原始选课历史链路。</p>
     */
    private void persistAdminSelection(Long studentId, Long courseId, Long semesterId) {
        CourseSelection existing = baseMapper.selectOne(Wrappers.<CourseSelection>lambdaQuery()
            .eq(CourseSelection::getStudentId, studentId)
            .eq(CourseSelection::getCourseId, courseId)
            .eq(CourseSelection::getSemesterId, semesterId));

        // 数据库侧二重防重：Redis 已选集合已查过一次，此处以库为准兜底。
        // 之所以要两层，是因为 Redis 集合可能因过期/回源而短暂缺失，DB 唯一索引才是最终防线。
        BusinessException.throwIf(existing != null && Constants.SELECTION_SELECTED.equals(existing.getStatus()),
            ResultCode.COURSE_ALREADY_SELECTED);

        // 已修完（status = 2）的记录不能复用：它已绑定成绩，重置为「已选课」会出现
        // 「刚代选就显示成绩」；同一学期同一课程本就不存在第二次修读
        BusinessException.throwIf(existing != null
                && Constants.SELECTION_FINISHED.equals(existing.getStatus()),
            ResultCode.COURSE_FINISHED_CANNOT_SELECT);

        LocalDateTime now = LocalDateTime.now();

        if (existing == null) {
            // 全新记录：直接插入
            CourseSelection selection = new CourseSelection();
            selection.setStudentId(studentId);
            selection.setCourseId(courseId);
            selection.setSemesterId(semesterId);
            selection.setSelectTime(now);
            selection.setStatus(Constants.SELECTION_SELECTED);
            selection.setSelectType(SELECT_TYPE_ADMIN);
            baseMapper.insert(selection);
            return;
        }

        // 复用历史记录（status = 0 已退选）：
        // 重置为「已选课」，同时清空上次的退选时间，并标记为管理员代选。
        // 注意：updateById / update(null, wrapper) 默认忽略 null 值，
        // dropTime 必须用 set(SFunction, null) 显式声明才能真正清空该列。
        baseMapper.update(null, Wrappers.<CourseSelection>lambdaUpdate()
            .eq(CourseSelection::getId, existing.getId())
            .set(CourseSelection::getStatus, Constants.SELECTION_SELECTED)
            .set(CourseSelection::getSelectTime, now)
            .set(CourseSelection::getDropTime, null)
            .set(CourseSelection::getSelectType, SELECT_TYPE_ADMIN));
    }

    /**
     * 教务代退选：为学生手工退掉一门课程。
     *
     * <p><b>为什么代退选不校验选课窗口</b>：与代选同理，退课本就不受窗口限制。</p>
     *
     * <p>与学生退课一致：<b>已录入成绩的课程不可退选</b>；
     * 采用软删除（{@code status = 0} + {@code dropTime}），保留审计痕迹。</p>
     *
     * <p><b>三种状态的处理差异</b>：</p>
     * <ul>
     *   <li>{@code status = 0}（已退选）—— 抛 3004「未选该课程」，
     *       语义上等同「该生当前不在这门课的名单里」</li>
     *   <li>{@code status = 2}（已修完）—— 抛 3009「该课程不允许退选」，
     *       已完成的课程退选会破坏成绩与学分统计</li>
     *   <li>已录入成绩（{@code score != null}）—— 抛 3009，
     *       退课会使成绩记录失去挂靠的选课记录</li>
     * </ul>
     *
     * @param studentId 目标学生ID
     * @param courseId  课程ID
     * @param reason    代退选原因（不少于 2 个字符），随操作日志落库供审计追溯
     * @return 代退选结果，包含最新剩余容量
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public SelectionResultVO adminRemoveSelection(Long studentId, Long courseId, String reason) {
        requireAdmin();
        // 代退选原因必填：随操作日志（@OperationLog saveParam）落库，供后续审计追溯
        BusinessException.throwIf(StrUtil.isBlank(reason) || reason.trim().length() < 2,
            ResultCode.PARAM_ERROR, "请填写代退选原因（不少于 2 个字符）");
        BusinessException.throwIf(studentId == null, ResultCode.PARAM_ERROR);
        BusinessException.throwIf(courseId == null, ResultCode.PARAM_ERROR);

        // 课程校验：需要正确的 semesterId 才能定位到「哪一学期的那条选课记录」
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        // 同学期反查逻辑：代退选同样可能发生在选课期之外，不能取「当前学期」
        Long semesterId = course.getSemesterId();
        BusinessException.throwIf(semesterId == null, ResultCode.COURSE_NOT_FOUND, "课程未关联学期，无法代退选");

        // 定位选课记录：三元组（学生 + 课程 + 学期）才能唯一确定一条记录
        CourseSelection selection = baseMapper.selectOne(Wrappers.<CourseSelection>lambdaQuery()
            .eq(CourseSelection::getStudentId, studentId)
            .eq(CourseSelection::getCourseId, courseId)
            .eq(CourseSelection::getSemesterId, semesterId));
        BusinessException.throwIf(selection == null, ResultCode.COURSE_NOT_SELECTED);

        // ---------------- 状态校验（三态区分） ----------------
        // 已退选(status=0)：语义上等同「该生未选此课」，用 3004 而非 3009，
        //                   便于前端提示「学生当前未选该课程」而非「该课不允许退选」。
        if (Constants.SELECTION_DROPPED.equals(selection.getStatus())) {
            throw new BusinessException(ResultCode.COURSE_NOT_SELECTED);
        }
        // 已修完(status=2)：课程已完成，不允许再退，否则成绩与学分统计会被破坏。
        BusinessException.throwIf(!Constants.SELECTION_SELECTED.equals(selection.getStatus()),
            ResultCode.DROP_NOT_ALLOWED, "该课程已修完，无法退课");
        // 已录入成绩：退课会使成绩记录失去挂靠的选课记录，故一律禁止（与学生退课一致）。
        BusinessException.throwIf(selection.getScore() != null,
            ResultCode.DROP_NOT_ALLOWED, "该课程已录入成绩，无法退课");

        // ---------------- 归还 Redis 余量 ----------------
        // 先归还余量再改库：即使后续改库失败，多余的余量也只会造成「余量偏高」，
        // 由 syncSelectionCount 定时校正兜底；反之若先改库后归还失败，
        // 会出现「已退课但余量未恢复」的容量损失，更严重。
        returnReservation(courseId, studentId);

        // ---------------- 软删除 ----------------
        // 采用 status=0 + dropTime 而非物理删除：保留选课历史，
        // 便于审计与「复选」时复用该记录（见 persistAdminSelection）。
        baseMapper.update(null, Wrappers.<CourseSelection>lambdaUpdate()
            .eq(CourseSelection::getId, selection.getId())
            .set(CourseSelection::getStatus, Constants.SELECTION_DROPPED)
            .set(CourseSelection::getDropTime, LocalDateTime.now()));
        // 同步课程表的已选人数计数，保持与 course_selection 一致
        courseMapper.decreaseSelectedCount(courseId);

        Integer remaining = currentCapacity(courseId);
        log.info("[教务代退选] 成功 studentId={}, courseId={}, 剩余容量={}", studentId, courseId, remaining);
        return new SelectionResultVO(true, courseId, course.getCourseName(), remaining, "代退选成功");
    }

    // ==================== 选课排队（高峰期削峰） ====================

    @Override
    public QueueStatusVO requestQueue(Long courseId) {
        Long studentId = SecurityUtils.requireStudentId();

        // 前置校验：不满足基本条件的请求直接拒绝，不占用排队资源。
        // 放在取号之前而非之后，可避免大量无效请求涌入队列
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        BusinessException.throwIf(!Constants.COURSE_STATUS_NORMAL.equals(course.getStatus()),
            ResultCode.COURSE_NOT_FOUND, "该课程当前不可选（已下架或已结课）");

        // 已选过或已满的学生无需排队，直接引导走选课流程（会得到明确提示）
        Long semesterId = course.getSemesterId();
        if (semesterId != null && baseMapper.selectOne(Wrappers.<CourseSelection>lambdaQuery()
            .eq(CourseSelection::getStudentId, studentId)
            .eq(CourseSelection::getCourseId, courseId)
            .eq(CourseSelection::getSemesterId, semesterId)
            .eq(CourseSelection::getStatus, Constants.SELECTION_SELECTED)) != null) {
            throw new BusinessException(ResultCode.COURSE_ALREADY_SELECTED);
        }

        ElectiveProperties.Selection queue = properties.getSelection();
        long now = System.currentTimeMillis();

        // 未启用排队：不写任何 Redis 排队数据，直接返回「可立即选课」状态。
        // 否则首次取号时 qstart 以当前时刻为基准，叫号进度从 0 开始，
        // 前端会误以为需要排队，白白等待一个轮询周期
        if (!queue.isQueueEnabled()) {
            QueueStatusVO vo = new QueueStatusVO();
            vo.setCourseId(courseId);
            vo.setMySeq(0L);
            vo.setCurrentSeq(0L);
            vo.setAheadCount(0L);
            vo.setQueuedCount(0L);
            vo.setEstimatedWaitSeconds(0L);
            vo.setTokenValid(true);
            vo.setTokenTtlSeconds(0L);
            vo.setQueueEnabled(false);
            vo.setMessage("当前无需排队，可直接选课");
            return vo;
        }

        Long seq = stringRedisTemplate.execute(
            acquireQueueTokenScript,
            List.of(
                RedisKeys.SELECTION_QSTART + courseId,
                RedisKeys.SELECTION_SEQ + courseId,
                RedisKeys.SELECTION_QUEUE + courseId,
                RedisKeys.SELECTION_TOKEN + courseId + ":" + studentId),
            String.valueOf(studentId),
            String.valueOf(queue.getQueueMaxSize()),
            String.valueOf(queue.getQueueTokenTtlSeconds()),
            String.valueOf(now));

        BusinessException.throwIf(seq == null || seq < 0, ResultCode.SYSTEM_BUSY, "排队人数已满，请稍后重试");

        // 令牌刚创建，TTL 即为配置值
        return buildQueueStatus(courseId, seq, now, queue.getQueueTokenTtlSeconds());
    }

    @Override
    public QueueStatusVO queryQueueStatus(Long courseId) {
        Long studentId = SecurityUtils.requireStudentId();
        String tokenKey = RedisKeys.SELECTION_TOKEN + courseId + ":" + studentId;

        String seqValue = stringRedisTemplate.opsForValue().get(tokenKey);
        long now = System.currentTimeMillis();

        // 令牌不存在或内容非法：可能已超时、已选课成功、从未取号，或被写入了脏值，
        // 统一提示重新取号（脏值不能直接 Long.parseLong，否则整个状态接口 500）
        Long mySeq = RedisValueUtils.parseLong(seqValue);
        if (mySeq == null) {
            if (seqValue != null) {
                log.warn("[排队] 令牌内容不是合法排队号，按失效处理 courseId={}, value={}", courseId, seqValue);
            }
            QueueStatusVO vo = buildQueueStatus(courseId, 0L, now, 0L);
            vo.setTokenValid(false);
            vo.setMessage("排队令牌已失效，请重新取号");
            return vo;
        }

        Long ttl = stringRedisTemplate.getExpire(tokenKey, TimeUnit.SECONDS);
        return buildQueueStatus(courseId, mySeq, now, ttl);
    }

    @Override
    public void cancelQueue(Long courseId) {
        Long studentId = SecurityUtils.requireStudentId();
        // Lua 脚本幂等，重复取消不会报错
        stringRedisTemplate.execute(releaseQueueTokenScript,
            List.of(RedisKeys.SELECTION_QUEUE + courseId,
                RedisKeys.SELECTION_TOKEN + courseId + ":" + studentId),
            String.valueOf(studentId));
    }

    /**
     * 校验排队令牌，决定是否放行进入选课核心流程。
     *
     * <p><b>设计取舍：这是限流（软约束），不是安全边界。</b>
     * 即便绕过它直接调选课接口，超卖仍由 {@code select_course.lua} 兜底，
     * 最多是让少量请求进入核心流程，<b>不会产生数据错误</b>。
     * 因此这里采取「有令牌但未叫到则拒绝、无令牌则放行」的宽松策略，
     * 避免因令牌服务抖动导致学生完全无法选课。</p>
     *
     * <p>若业务要求严格限流（无令牌一律拒绝），代价是
     * <b>Redis 一抖动，选课功能整体不可用</b>，需谨慎取舍。</p>
     *
     * @param courseId 课程ID
     * @param studentId 学生ID
     */
    private void verifyQueueToken(Long courseId, Long studentId) {
        if (!properties.getSelection().isQueueEnabled()) {
            return;
        }

        String tokenKey = RedisKeys.SELECTION_TOKEN + courseId + ":" + studentId;
        String seqValue = stringRedisTemplate.opsForValue().get(tokenKey);
        // 无令牌：放行，兼顾可用性（详见方法注释）
        Long mySeq = RedisValueUtils.parseLong(seqValue);
        // 令牌内容非法时同样按「无令牌」放行：限流是软约束，
        // 不能因为一个脏 key 让该学生彻底无法选课（超卖仍由 Lua 脚本兜底）
        if (mySeq == null) {
            if (seqValue != null) {
                log.warn("[排队] 令牌内容不是合法排队号，按无令牌放行 courseId={}, studentId={}, value={}",
                    courseId, studentId, seqValue);
            }
            return;
        }

        Long tokenTtl = stringRedisTemplate.getExpire(tokenKey, TimeUnit.SECONDS);
        QueueStatusVO status = buildQueueStatus(courseId, mySeq,
                System.currentTimeMillis(), tokenTtl);
        // 有令牌但尚未叫到：直接拒绝，避免无效请求穿透到数据库
        if (status.getMySeq() > status.getCurrentSeq()) {
            throw new BusinessException(ResultCode.SYSTEM_BUSY,
                String.format("正在排队中，前面还有 %d 人", status.getAheadCount()));
        }
    }

    /**
     * 组装排队状态（含叫号进度计算）。
     *
     * <p><b>叫号算法（无定时器）</b>：</p>
     * <pre>
     * 当前应放行到 = (当前时刻 - 排队起始时刻) ÷ 1000 × 每秒放行名额
     * </pre>
     *
     * <p>之所以用时间换算而非定时任务，是因为定时器在多实例部署下需要分布式协调
     *（每台机器都要维护同一份叫号进度），而时间换算是<b>纯计算、幂等、可多实例并行</b>的：
     * 任何实例在任意时刻算出的叫号进度都一致。</p>
     *
     * @param courseId 课程ID
     * @param mySeq 我的排队号（0 表示尚未取号）
     * @param now 当前时刻（epoch 毫秒）
     * @param tokenTtl 令牌剩余有效期（秒），null 或 <=0 表示已失效
     * @return 排队状态
     */
    private QueueStatusVO buildQueueStatus(Long courseId, Long mySeq, long now, Long tokenTtl) {
        ElectiveProperties.Selection queue = properties.getSelection();

        String startAtValue = stringRedisTemplate.opsForValue()
            .get(RedisKeys.SELECTION_QSTART + courseId);
        // 起始时刻可能被写脏：解析失败按「刚刚开始排队」处理（now），而不是抛异常让状态接口 500
        long startAt = RedisValueUtils.parseLong(startAtValue, now);

        // 放行速率必须为正：配置成 0 或负数时叫号进度恒为 0，整个队列永远不会前进，
        // 表现为「所有学生都在排队且预计等待时间异常」
        int perSecond = Math.max(1, queue.getQueuePerSecond());

        // 已放行到的排队号：按时间线性推进，无定时器依赖
        long elapsedSeconds = Math.max(0L, (now - startAt) / 1000);
        long currentSeq = elapsedSeconds * perSecond;

        Long queuedCount = stringRedisTemplate.opsForZSet()
            .zCard(RedisKeys.SELECTION_QUEUE + courseId);

        boolean tokenValid = tokenTtl != null && tokenTtl > 0;
        // 已叫到我（排队号不超过当前进度），可立即发起选课
        boolean admitted = mySeq <= currentSeq;

        QueueStatusVO vo = new QueueStatusVO();
        vo.setCourseId(courseId);
        vo.setMySeq(mySeq);
        vo.setCurrentSeq(currentSeq);
        vo.setQueuedCount(queuedCount == null ? 0L : queuedCount);
        vo.setAheadCount(admitted ? 0L : mySeq - currentSeq);
        vo.setTokenValid(tokenValid);
        vo.setTokenTtlSeconds(tokenTtl == null ? 0L : tokenTtl);
        vo.setQueueEnabled(queue.isQueueEnabled());

        long waitSeconds = admitted ? 0L
            : (long) Math.ceil((mySeq - currentSeq) / (double) perSecond);
        vo.setEstimatedWaitSeconds(waitSeconds);
        vo.setMessage(buildQueueMessage(admitted, tokenValid, waitSeconds));
        return vo;
    }

    private String buildQueueMessage(boolean admitted, boolean tokenValid, long waitSeconds) {
        if (tokenValid && admitted) {
            return "已叫号，请立即完成选课";
        }
        if (!tokenValid) {
            return "排队令牌已过期，请重新取号";
        }
        // 超过 1 分钟改用「分钟」表述，避免「预计 3600 秒」这类不友好文案
        if (waitSeconds > 60) {
            return String.format("排队中，预计还需等待 %d 分钟", waitSeconds / 60);
        }
        return String.format("排队中，预计 %d 秒后可提交选课", waitSeconds);
    }
}
