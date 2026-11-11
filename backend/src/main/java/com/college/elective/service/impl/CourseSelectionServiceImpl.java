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
import com.college.elective.service.SemesterService;
import com.college.elective.vo.ConflictVO;
import com.college.elective.vo.SelectionResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 选课结果服务实现（志愿 + 抽签模式）。
 *
 * <h3>能力范围</h3>
 * <p>名额由「志愿填报 + 抽签分配」产生，本类负责分配<b>之后</b>的维护与查询：</p>
 * <ul>
 *   <li><b>结果维护</b>：{@link #dropCourse}、{@link #adminAddSelection}、
 *       {@link #adminRemoveSelection}</li>
 *   <li><b>结果查询</b>：{@link #pageMySelections}、{@link #pageCourseStudents}、
 *       {@link #pageAvailableCourses}、{@link #pageStudentSelections}</li>
 *   <li><b>人数重算</b>：{@link #syncSelectionCount()} 校正 {@code course.selected_count}</li>
 * </ul>
 *
 * <h3>名额口径</h3>
 * <p>余量统一按数据库口径 {@code max_capacity - selected_count} 计算，
 * 抽签、退选、代选都在事务内同步计数，不维护任何缓存副本。</p>
 *
 * <h3>学期基准（重要）</h3>
 * <p>学分统计与时间冲突检测<b>一律以「课程所属学期」为基准</b>，而不是「当前学期」。
 * 课程可能不属于管理员当前设置的学期，若两处各取各的基准，
 * 会出现「学分统计在 A 学期、冲突比对在 B 学期」的数据错位。</p>
 *
 * <h3>审计追溯</h3>
 * <p>代选/代退选的 {@code reason} 通过 {@code @OperationLog(saveParam = true)}
 * 写入 {@code sys_log.request_param}，无需在 {@code course_selection} 表额外增加字段。</p>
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
     * 学期服务：抽签阶段与退选窗口需要读取学期配置
     */
    private final SemesterService semesterService;

    /**
     * 排课 Mapper：冲突检测需要目标课程与该生已选课程的排课明细
     */
    private final CourseScheduleMapper scheduleMapper;

    /**
     * 学生 Mapper：代选落库前锁定学生行，串行化学分与冲突复检
     */
    private final StudentMapper studentMapper;

    /**
     * 业务配置：读取学分上限（对应 application.yml 的 elective.selection.*）
     */
    private final ElectiveProperties properties;

    /**
     * 选课方式：管理员代选
     */
    private static final int SELECT_TYPE_ADMIN = 2;

    /**
     * 学生退选（抽签结果退选同样走这里）。
     *
     * <p><b>流程</b>：课程可退选校验 → 定位选课记录 → 已录成绩拦截
     * → 抽签阶段与禁退校验 → 记录置为已退选（软删除）→ 同步数据库计数。</p>
     *
     * <p><b>为什么采用软删除而非物理删除</b>：{@code course_selection} 上有唯一键
     * {@code uk_student_course_semester(student_id, course_id, semester_id)}，
     * 物理删除会让审计痕迹丢失；保留记录（{@code status = 0} + {@code dropTime}）
     * 既便于审计，也让重新选课能复用同一行，避免插入时撞唯一键。</p>
     *
     * <p><b>为什么不受选课时间窗口限制</b>：退选只受 {@code course.selectable} 约束，
     * 与选课开关、学期状态、选课时间窗口均无关——学生不应因窗口关闭而被锁定在课程中。
     * 抽签记录的退选窗口由 {@code semester.lottery_phase} 与 {@code r1_drop_deadline} 决定。</p>
     *
     * <p><b>事务边界</b>：方法内有两处写库（选课记录置为已退选、课程计数 -1），
     * 必须处于同一事务，否则第二步失败会留下「已退课但计数没减」的不一致。</p>
     *
     * @param courseId 课程ID
     * @return 退选结果，包含最新剩余容量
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
        BusinessException.throwIf(!Constants.SELECTION_SELECTED.equals(selection.getStatus()),
            ResultCode.DROP_NOT_ALLOWED, "该课程已修完，无法退课");

        // 3. 已录入成绩的课程禁止退课（score 为冗余字段，由成绩录入流程回写）
        BusinessException.throwIf(selection.getScore() != null,
            ResultCode.DROP_NOT_ALLOWED, "该课程已录入成绩，无法退课");

        // 3.1 抽签结果的禁退与退选窗口。
        // R2 是最后一次统一分配，名额不再回流；若仍可退，就会退化成「先占位再退」。
        if (selection.getDropLocked() != null && selection.getDropLocked() == Constants.DROP_LOCKED) {
            throw new BusinessException(ResultCode.SELECTION_DROP_LOCKED);
        }
        Semester semester = semesterService.getById(semesterId);
        if (semester != null && semester.isLotteryMode()) {
            LotteryPhase phase = LotteryPhase.of(semester.getLotteryPhase());
            if (phase == LotteryPhase.CLOSED) {
                throw new BusinessException(ResultCode.LOTTERY_PHASE_INVALID, "本轮选课已结束，无法退选");
            }
            BusinessException.throwIf(phase != LotteryPhase.R1_PUBLISHED,
                ResultCode.LOTTERY_PHASE_INVALID, "当前阶段不可退选，请在 R1 结果公布后的窗口内操作");
            BusinessException.throwIf(
                semester.getR1DropDeadline() != null
                    && LocalDateTime.now().isAfter(semester.getR1DropDeadline()),
                ResultCode.LOTTERY_PHASE_INVALID, "第一轮退选窗口已关闭");
        }

        // 4. 记录置为已退选（软删除，不物理删除）
        baseMapper.update(null, Wrappers.<CourseSelection>lambdaUpdate()
            .eq(CourseSelection::getId, selection.getId())
            .set(CourseSelection::getStatus, Constants.SELECTION_DROPPED)
            .set(CourseSelection::getDropTime, LocalDateTime.now()));
        // 5. 同步数据库计数（SQL 自带 selected_count > 0 条件，不会减成负数）
        courseMapper.decreaseSelectedCount(courseId);
        Integer remaining = remainingCapacity(courseId);
        log.info("[退选] 成功 studentId={}, courseId={}, 剩余={}", studentId, courseId, remaining);
        return new SelectionResultVO(true, courseId, course.getCourseName(), remaining, "退选成功");
    }

    /**
     * 分页查询「我」的选课记录，并回填每条记录是否可退选。
     *
     * <p>这里显式调用了 {@code Pages.pageNum/pageSize}：分页插件虽已在拦截器层兜底，
     * 但本接口要把 {@code current/size} 回显给前端，构造函数里用未归一化的原值
     * 会让前端分页器显示 {@code pageSize=-1} 之类的怪值。</p>
     *
     * <p>退选可行性必须由后端算，详见 {@link #fillDropability}。</p>
     *
     * @param pageNum    页码
     * @param pageSize   每页条数
     * @param semesterId 学期ID，为空表示全部学期
     * @param status     选课状态，为空表示全部状态
     * @param action     操作筛选，为空表示不筛选：DROP-可退课 PENDING_REVIEW-待评价 REVIEWED-已评价
     */
    @Override
    public PageResult<CourseSelection> pageMySelections(Long pageNum, Long pageSize, Long semesterId, Integer status,
                                                        String courseType, String teacherName, String action) {
        Long studentId = SecurityUtils.requireStudentId();
        IPage<CourseSelection> page = baseMapper.selectStudentSelections(
            new Page<>(Pages.pageNum(pageNum), Pages.pageSize(pageSize)), studentId, semesterId, status,
            null, null, courseType, teacherName, action);
        fillDropability(page.getRecords());
        fillScheduleText(page.getRecords());
        return PageResult.of(page);
    }

    /**
     * 批量回填每条选课记录的「是否可退选」。
     *
     * <p><b>为什么由后端算而不是前端算</b>：退选受多张表联合约束
     * （{@code course.selectable}、选课记录状态与成绩、{@code drop_locked}、
     * 学期抽签阶段、R1 退选截止时刻），前端只有其中一部分数据。
     * 让各页面自行拼条件，必然出现「按钮可点但接口 3014 打回」的不一致。</p>
     *
     * <p>学期一次批量查出，避免逐行查询造成 N+1。</p>
     */
    private void fillDropability(List<CourseSelection> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        Set<Long> semesterIds = new HashSet<>();
        for (CourseSelection row : records) {
            if (row.getSemesterId() != null) {
                semesterIds.add(row.getSemesterId());
            }
        }
        Map<Long, Semester> semesterById = new HashMap<>();
        if (!semesterIds.isEmpty()) {
            for (Semester semester : semesterService.listByIds(semesterIds)) {
                semesterById.put(semester.getId(), semester);
            }
        }
        LocalDateTime now = LocalDateTime.now();
        for (CourseSelection row : records) {
            String reason = dropBlockReason(row, semesterById.get(row.getSemesterId()), now);
            row.setDropBlockReason(reason);
            row.setDropAllowed(reason == null);
        }
    }

    /**
     * 退选闸门唯一判定口径。
     *
     * <p><b>与 {@link #dropCourse} 一一对应</b>：任一闸门调整（新增校验、改判条件、
     * 改提示文案）都必须两边同步，否则「我的选课」页按钮状态会与接口返回不一致。</p>
     *
     * @param selection 选课记录（需带 {@code selectable} 列）
     * @param semester  记录所属学期，可能为 {@code null}
     * @param now       判定基准时刻
     * @return {@code null} 表示可退选；否则返回展示给学生的不可退选原因
     */
    private String dropBlockReason(CourseSelection selection, Semester semester, LocalDateTime now) {
        if (!Constants.SELECTION_SELECTED.equals(selection.getStatus())) {
            return Constants.SELECTION_FINISHED.equals(selection.getStatus())
                ? "该课程已修完，无法退课" : "该课程已退选";
        }
        if (selection.getScore() != null) {
            return "该课程已录入成绩，无法退课";
        }
        if (!Constants.STATUS_ENABLED.equals(selection.getSelectable())) {
            return "该课程不允许退选";
        }
        if (selection.getDropLocked() != null && selection.getDropLocked() == Constants.DROP_LOCKED) {
            return "第二轮结果为最终结果，不可退选";
        }
        if (semester != null && semester.isLotteryMode()) {
            LotteryPhase phase = LotteryPhase.of(semester.getLotteryPhase());
            if (phase == LotteryPhase.CLOSED) {
                return "本轮选课已结束，无法退选";
            }
            if (phase != LotteryPhase.R1_PUBLISHED) {
                return "当前阶段不可退选，请在 R1 结果公布后的退选窗口内操作";
            }
            if (semester.getR1DropDeadline() != null && now.isAfter(semester.getR1DropDeadline())) {
                return "第一轮退选窗口已关闭";
            }
        }
        return null;
    }

    /**
     * 分页查询某课程的选课学生名单（教师端 / 管理端）。
     *
     * <p>先做归属校验再查数据，避免「先查出来再判断」导致越权数据已进入内存。
     * 校验口径与成绩单接口一致（{@code NOT_COURSE_TEACHER}）。</p>
     *
     * @param courseId 课程ID
     * @param pageNum  页码
     * @param pageSize 每页条数
     * @param keyword  学号/姓名模糊匹配，为空不过滤
     * @param status   选课状态，为空不过滤
     * @param scoreEntered 成绩是否已录入，为空不过滤
     */
    @Override
    public PageResult<CourseSelection> pageCourseStudents(Long courseId, Long pageNum, Long pageSize,
                                                          String keyword, Integer status, Boolean scoreEntered) {
        checkCourseAccess(courseId);
        IPage<CourseSelection> page = baseMapper.selectCourseStudents(
            new Page<>(Pages.pageNum(pageNum), Pages.pageSize(pageSize)),
            courseId, keyword, status, scoreEntered);
        return PageResult.of(page);
    }

    /**
     * 校验当前用户是否有权访问指定课程的名单。
     *
     * <p>管理员不受限；教师仅能访问自己授课的课程。越权统一返回
     * {@link ResultCode#NOT_COURSE_TEACHER}（4004），与成绩单接口保持同一口径。</p>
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
     * 学分上限校验：本学期已选学分 + 本课程学分 不得超过配置上限。
     *
     * <p>已选学分由 {@code CourseSelectionMapper#sumSelectedCredit} 统计，
     * 该 SQL 内层使用 {@code IFNULL(SUM(...), 0)} 且按 {@code status = 1} 过滤，
     * 因此无选课记录时返回 0（而非 null），也不会计入已退选与已修完的记录。</p>
     *
     * <p><b>学期口径</b>：{@code semesterId} 由调用方传入「课程所属学期」，
     * 与本次代选要落入的学期保持一致，避免与其它学期的学分混算。</p>
     *
     * @param studentId  学生ID
     * @param semesterId 学期ID（课程所属学期）
     * @param course     待代选课程
     */
    private void checkCreditLimit(Long studentId, Long semesterId, Course course) {
        BigDecimal selected = baseMapper.sumSelectedCredit(studentId, semesterId);
        BigDecimal credit = course.getCredit() == null ? BigDecimal.ZERO : course.getCredit();
        BigDecimal total = selected.add(credit);
        BigDecimal limit = BigDecimal.valueOf(properties.getSelection().getMaxCredit());

        if (total.compareTo(limit) > 0) {
            // stripTrailingZeros + toPlainString：避免提示出现「30.00」或被格式化成科学计数法
            throw new BusinessException(ResultCode.CREDIT_LIMIT_EXCEEDED,
                String.format("选课后总学分将达到 %s，超过本学期上限 %s 学分",
                    total.stripTrailingZeros().toPlainString(),
                    limit.stripTrailingZeros().toPlainString()));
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
     * 按指定学期检测「目标课程」与该生「已选课程」的上课时间冲突。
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
     * @param target   本次准备代选的课程排课
     * @param selected 学生已选课程的排课
     * @return 冲突信息，描述以「已选课程」为主体，便于定位是撞了哪门课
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
     * 重算课程已选人数：以 {@code course_selection} 中 {@code status = 1} 的记录数为准。
     *
     * <p><b>为什么仍需这个兜底</b>：抽签落库、退选、教务代选都会同步 {@code selected_count}，
     * 但任何一次异常中断、人工改库都可能留下偏差；余量完全由该字段推导，
     * 一个偏差会直接体现在课程列表与志愿填报的名额展示上。</p>
     *
     * <p><b>性能取舍</b>：用一次批量查询取出全部课程的选课记录并按课程分组，
     * 替代逐门 {@code selectCount}（N 次查询压缩为 1 次），
     * 且只对判定为偏差的课程执行写回。</p>
     */
    @Override
    public void syncSelectionCount() {
        // 1. 取全部在架课程（不按学期过滤：历史学期课程的计数同样需要校正）
        List<Course> courses = courseMapper.selectList(Wrappers.<Course>lambdaQuery()
            .eq(Course::getStatus, Constants.COURSE_STATUS_NORMAL));
        if (courses.isEmpty()) {
            log.warn("[人数重算] 无可重算课程");
            return;
        }
        List<Long> courseIds = courses.stream().map(Course::getId).toList();

        // 2. 一次批量查出全部课程的有效选课记录（SQL 已限定 status = 1、deleted = 0）
        Map<Long, Integer> realCountByCourse = new HashMap<>();
        for (CourseSelection selection : baseMapper.selectValidSelectionsByCourseIds(courseIds)) {
            realCountByCourse.merge(selection.getCourseId(), 1, Integer::sum);
        }

        int fixedCount = 0;
        for (Course course : courses) {
            int real = realCountByCourse.getOrDefault(course.getId(), 0);
            int recorded = course.getSelectedCount() == null ? 0 : course.getSelectedCount();
            if (real == recorded) {
                continue;
            }
            courseMapper.update(null, Wrappers.<Course>lambdaUpdate()
                .eq(Course::getId, course.getId())
                .set(Course::getSelectedCount, real));
            fixedCount++;
            log.info("[人数重算] 校正课程 courseId={}, 库内计数 {} -> {}", course.getId(), recorded, real);
        }
        log.info("[人数重算] 完成，共检查 {} 门课程，校正 {} 门", courses.size(), fixedCount);
    }

    /**
     * 可选课程查询（学生视角），返回带「余量」与「是否已选」标记的课程分页。
     *
     * <p>余量直接按 {@code maxCapacity - selectedCount} 计算：
     * 抽签模式下名额在抽签时已经写定，运行期没有并发扣减，无需再维护一份缓存。</p>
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
        // 学生视角列表直接排除本人已选课程（同学期 status=1）：
        // 学生选课页不再出现已选课程，代选弹窗也不会列出会撞「重复选课」校验的课
        query.setExcludeStudentId(studentId);
        IPage<Course> page = courseMapper.selectCoursePage(new Page<>(query.getPageNum(), query.getPageSize()), query);
        List<Course> courses = page.getRecords();
        if (courses.isEmpty()) {
            return PageResult.of(page);
        }
        // 2. 查询该学生已选课程ID集合，为每门课程设置 selected 标记
        Set<Long> selectedCourseIds = new HashSet<>();
        Long semesterId = query.getSemesterId() != null ? query.getSemesterId() : semesterService.getCurrentSemesterId();
        if (semesterId != null) {
            selectedCourseIds.addAll(baseMapper.selectSelectedCourseIds(studentId, semesterId));
        }
        // 3. 逐门课程填充「余量」与「是否已选」两个展示字段
        for (Course course : courses) {
            int maxCapacity = course.getMaxCapacity() == null ? 0 : course.getMaxCapacity();
            int selectedCount = course.getSelectedCount() == null ? 0 : course.getSelectedCount();
            course.setRemainingCapacity(Math.max(maxCapacity - selectedCount, 0));
            course.setSelected(selectedCourseIds.contains(course.getId()));
        }

        // 4. 批量填充「历史平均分」展示字段
        fillAvgScores(courses);
        return PageResult.of(page);
    }

    /**
     * 批量填充课程的历史平均成绩（展示字段）。
     *
     * <p><b>为什么必须批量</b>：逐门查会在 N 门课程时产生 N 次查询（N+1 问题）。
     * 这里用一次 {@code IN (...)} 聚合取回全部课程的平均分。</p>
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
     * 按数据库口径计算课程剩余名额：{@code max_capacity - selected_count}，不小于 0。
     *
     * @param courseId 课程ID
     * @return 剩余名额；课程不存在时返回 {@code null}
     */
    private Integer remainingCapacity(Long courseId) {
        Course course = courseMapper.selectById(courseId);
        if (course == null) {
            return null;
        }
        int maxCapacity = course.getMaxCapacity() == null ? 0 : course.getMaxCapacity();
        int selectedCount = course.getSelectedCount() == null ? 0 : course.getSelectedCount();
        return Math.max(maxCapacity - selectedCount, 0);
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
     * @return 分页选课记录
     */
    /**
     * 分页查询指定学生的选课记录（管理端）。
     *
     * <p>入口带 {@code studentId} 参数，因此必须经 {@link #requireAdmin()} 校验：
     * 学生不能通过改参数查看他人选课。</p>
     *
     * @param studentId 学生ID
     * @param pageNum   页码
     * @param pageSize  每页条数
     * @param semesterId 学期ID，为空表示全部学期
     * @param status     选课状态，为空表示全部
     * @param selectType 选课方式，为空表示全部
     * @param keyword    课程名称或编号关键字，为空表示不过滤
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
            studentId, semesterId, status, selectType, keyword, null, null, null);
        fillScheduleText(page.getRecords());
        return PageResult.of(page);
    }

    /**
     * 批量回填选课记录的排课文本，供「我的选课记录」等页面直接展示上课时间。
     *
     * <p>排课与学期绑定：同一课程在不同学期时段可能不同，所以按选课记录的
     * 学期分组批量查询，避免逐条 N+1；course_schedule 查询已按星期、节次排序。</p>
     */
    private void fillScheduleText(List<CourseSelection> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        Map<Long, List<Long>> courseIdsBySemester = new HashMap<>();
        for (CourseSelection record : records) {
            courseIdsBySemester.computeIfAbsent(record.getSemesterId(), k -> new ArrayList<>())
                .add(record.getCourseId());
        }
        Map<Long, String> textByCourse = new HashMap<>();
        courseIdsBySemester.forEach((semesterId, courseIds) -> scheduleMapper.selectByCourseIds(courseIds, semesterId)
            .forEach(schedule -> textByCourse.merge(schedule.getCourseId(),
                scheduleTextOf(schedule), (a, b) -> a + "；" + b)));
        for (CourseSelection record : records) {
            record.setScheduleText(textByCourse.getOrDefault(record.getCourseId(), "暂未排课"));
        }
    }

    /** 单条排课的展示文本，如「周一 第1-2节 第1-16周(每周) A栋101」；无教室时省略地点 */
    private String scheduleTextOf(CourseSchedule s) {
        String text = String.format("%s %s %s",
            ScheduleConflictUtils.dayText(s.getDayOfWeek()),
            ScheduleConflictUtils.sectionText(s.getStartSection(), s.getEndSection()),
            ScheduleConflictUtils.weekText(
                s.getStartWeek() == null ? ScheduleConflictUtils.DEFAULT_START_WEEK : s.getStartWeek(),
                s.getEndWeek() == null ? ScheduleConflictUtils.DEFAULT_END_WEEK : s.getEndWeek(),
                s.getWeekType()));
        String room = StrUtil.nullToEmpty(s.getBuilding()) + StrUtil.nullToEmpty(s.getRoomNo());
        return room.isBlank() ? text : text + " " + room;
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
     * <p><b>为什么不受抽签阶段限制</b>：代选是教务在抽签结束后补救学生漏填志愿、
     * 退选误操作等场景，若仍受阶段限制则该功能形同虚设。但<b>容量、学分、冲突、
     * 重复选课这些数据正确性约束必须保留</b>——绕过它们会直接破坏数据一致性。</p>
     *
     * <p><b>课程状态仍要求「正常」</b>：已下架或已结课的课程不应再产生新的选课记录。</p>
     *
     * <p><b>事务与并发</b>：事务内先锁定<b>被代选学生</b>的行，再复检学分与冲突后落库，
     * 串行化的是「该学生的学分与冲突状态」。名额兜底由
     * {@code increaseSelectedCount} 的条件更新完成（达上限返回 0，不超发）。</p>
     *
     * @param studentId 目标学生ID
     * @param courseId  课程ID
     * @param reason    代选原因（不少于 2 个字符），随操作日志落库供审计追溯
     * @return 代选结果，包含最新剩余容量
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public SelectionResultVO adminAddSelection(Long studentId, Long courseId, String reason) {
        requireAdmin();
        // 代选原因必填：随操作日志（@OperationLog saveParam）落库，供后续审计追溯
        BusinessException.throwIf(StrUtil.isBlank(reason) || reason.trim().length() < 2,
            ResultCode.PARAM_ERROR, "请填写代选原因（不少于 2 个字符）");
        BusinessException.throwIf(studentId == null, ResultCode.PARAM_ERROR);
        BusinessException.throwIf(courseId == null, ResultCode.PARAM_ERROR);
        BusinessException.throwIf(studentMapper.selectById(studentId) == null,
            ResultCode.STUDENT_NOT_FOUND);
        // 课程校验：代选虽绕过抽签阶段，但课程本身必须存在、处于「正常」状态且关联学期。
        // 已下架/已结课的课程再产生选课记录会破坏课表与成绩数据的一致性。
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        BusinessException.throwIf(!Constants.COURSE_STATUS_NORMAL.equals(course.getStatus()),
            ResultCode.COURSE_NOT_FOUND, "该课程当前不可选（已下架或已结课）");
        // 学期从课程反查，而非取「当前学期」——代选可能发生在选课期之外，
        // 此时当前学期未必是课程的所属学期，用当前学期会导致校验与落库都错位。
        Long semesterId = course.getSemesterId();
        BusinessException.throwIf(semesterId == null, ResultCode.COURSE_NOT_FOUND, "课程未关联学期，无法代选");

        // 锁定学生行后再复检：学分与时间冲突依赖「该学生已选课程集合」，
        // 该集合可能被并发的代选/退选改变，必须在锁内判定。
        lockStudentRow(studentId);
        checkCreditLimit(studentId, semesterId, course);
        List<ConflictVO> conflicts = findConflicts(studentId, courseId, semesterId);
        if (!conflicts.isEmpty()) {
            throw new BusinessException(ResultCode.COURSE_TIME_CONFLICT, conflicts.get(0).getDescription());
        }

        persistAdminSelection(studentId, courseId, semesterId);
        // 数据库层兜底：若已选人数已达上限则返回 0，说明名额已被占满，此时回滚
        if (courseMapper.increaseSelectedCount(courseId) == 0) {
            throw new BusinessException(ResultCode.COURSE_FULL);
        }

        Integer remaining = remainingCapacity(courseId);
        log.info("[教务代选] 成功 studentId={}, courseId={}, 剩余={}", studentId, courseId, remaining);
        return new SelectionResultVO(true, courseId, course.getCourseName(), remaining, "代选成功");
    }

    /**
     * 代选落库：复用「有记录则更新、无记录则新增」的策略。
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

        // 数据库侧二重防重：以库为准兜底，唯一索引才是最终防线
        BusinessException.throwIf(existing != null && Constants.SELECTION_SELECTED.equals(existing.getStatus()),
            ResultCode.COURSE_ALREADY_SELECTED);

        // 已修完（status = 2）的课程不可再代选：该记录已绑定成绩，
        // 复用成「已选课」会让旧成绩直接挂到新选课上（表现为「刚代选就显示成绩」）。
        // 同一学期同一课程本就不存在第二次修读，重修应发生在新的学期开课实例上。
        BusinessException.throwIf(existing != null && Constants.SELECTION_FINISHED.equals(existing.getStatus()),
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

        // 复用历史记录（仅 status = 0 已退选）：重置为「已选课」，
        // 同时清空上次的退选时间，并标记为管理员代选。
        // 注意：updateById / update(null, wrapper) 默认忽略 null 值，
        // dropTime 必须用 set(SFunction, null) 显式声明才能真正清空该列。
        // 已修完（status = 2）的记录在上面已拦截，不会走到这里。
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
     * <p><b>为什么代退选不校验退选窗口</b>：与代选同理，教务补救不应被抽签阶段卡住。</p>
     *
     * <p>与学生退选一致：<b>已录入成绩的课程不可退选</b>；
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
    /**
     * 教务代退选：管理员手工为学生退掉一门课程。
     *
     * <p>与学生自助退课的区别：<b>不受抽签阶段与退选窗口限制</b>
     * （教务救济场景），但数据正确性的红线一条不少：</p>
     * <ul>
     *   <li>已修完（{@code status=2}）—— 抛 3009，退掉会破坏成绩与学分统计；</li>
     *   <li>已录入成绩（{@code score != null}）—— 抛 3009，成绩记录会失去挂靠的选课记录；</li>
     *   <li>已是「已退选」—— 抛 3004，语义上等同「未选此课」，
     *       提示应区别于「不允许退课」。</li>
     * </ul>
     *
     * <p>退课采用 {@code status=0 + dropTime} 的软删除而非物理删除：
     * 保留选课历史供审计，且学生复选时可复用同一行，不会撞唯一键。</p>
     *
     * <p>原因参数必填并随操作日志落库——代退选直接改变学生的实际课表，
     * 没有原因的处置无法向学生解释。</p>
     *
     * @param studentId 目标学生ID
     * @param courseId  课程ID
     * @param reason    代退选原因（不少于 2 个字符）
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

        // ---------------- 软删除 ----------------
        // 采用 status=0 + dropTime 而非物理删除：保留选课历史，
        // 便于审计与「复选」时复用该记录（见 persistAdminSelection）。
        baseMapper.update(null, Wrappers.<CourseSelection>lambdaUpdate()
            .eq(CourseSelection::getId, selection.getId())
            .set(CourseSelection::getStatus, Constants.SELECTION_DROPPED)
            .set(CourseSelection::getDropTime, LocalDateTime.now()));
        // 同步课程表的已选人数计数，保持与 course_selection 一致
        courseMapper.decreaseSelectedCount(courseId);

        Integer remaining = remainingCapacity(courseId);
        log.info("[教务代退选] 成功 studentId={}, courseId={}, 剩余={}", studentId, courseId, remaining);
        return new SelectionResultVO(true, courseId, course.getCourseName(), remaining, "代退选成功");
    }
}
