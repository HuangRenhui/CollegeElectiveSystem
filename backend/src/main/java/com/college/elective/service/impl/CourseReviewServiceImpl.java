package com.college.elective.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.college.elective.common.BusinessException;
import com.college.elective.common.Constants;
import com.college.elective.common.PageResult;
import com.college.elective.common.ResultCode;
import com.college.elective.dto.CourseReviewDTO;
import com.college.elective.dto.CourseReviewQueryDTO;
import com.college.elective.entity.Course;
import com.college.elective.entity.CourseReview;
import com.college.elective.entity.CourseSelection;
import com.college.elective.entity.Semester;
import com.college.elective.mapper.CourseMapper;
import com.college.elective.mapper.CourseReviewMapper;
import com.college.elective.mapper.CourseSelectionMapper;
import com.college.elective.mapper.SemesterMapper;
import com.college.elective.security.LoginUser;
import com.college.elective.security.SecurityUtils;
import com.college.elective.service.CourseReviewService;
import com.college.elective.service.MessageSubscribeService;
import com.college.elective.service.SemesterService;
import com.college.elective.vo.CourseReviewDetailVO;
import com.college.elective.vo.CourseReviewSummaryVO;
import com.college.elective.vo.CourseReviewVO;
import com.college.elective.vo.PendingReviewVO;
import com.college.elective.vo.ReviewStatisticsVO;
import com.college.elective.vo.ReviewTrendVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 教学评价服务实现。
 *
 * <h3>实现要点</h3>
 * <ol>
 *   <li><b>参评资格</b>：以 {@code course_selection} 中 {@code status = 2}（已修完）
 *       的记录作为评价准入凭据，评价与选课记录一对一绑定。</li>
 *   <li><b>匿名脱敏</b>：所有对外返回均经 {@link #toVO} 转换，
 *       匿名评价统一显示「匿名同学」并清空学号，避免实体直出泄露身份。</li>
 *   <li><b>越权防护</b>：学生仅能操作本人评价；教师仅能查看本人授课课程的评价。</li>
 *   <li><b>统计口径</b>：课程平均分仅统计非隐藏评价；参评率分母为该课程已修完人数。</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CourseReviewServiceImpl extends ServiceImpl<CourseReviewMapper, CourseReview>
        implements CourseReviewService {

    /** 课程 Mapper：查询课程详情与授课教师 */
    private final CourseMapper courseMapper;

    /** 选课 Mapper：校验参评资格、取选课记录 */
    private final CourseSelectionMapper selectionMapper;

    /** 学期 Mapper：校验评价开放窗口 */
    private final SemesterMapper semesterMapper;

    /** 学期服务：取当前学期（用于评价开放提醒） */
    private final SemesterService semesterService;

    /** 订阅消息服务：评价开放时定向提醒未评价的学生（未配置模板时自动跳过） */
    private final MessageSubscribeService subscribeService;

    /** 匿名评价的展示名称 */
    private static final String ANONYMOUS_NAME = "匿名同学";

    // ============================ 学生端 ============================

    /**
     * 查询当前学生「待评价」的课程列表。
     *
     * <p>「待评价」的口径是：存在 {@code course_selection.status=2}（已修完）的选课记录，
     * 但还没有对应的评价记录。<b>未修完的课程不出现</b>——
     * 中途退课的学生不该评价这门课。</p>
     *
     * <p>学生身份取自令牌，不接受前端传 {@code studentId}。</p>
     *
     * @param semesterId 学期ID，为空表示不限学期
     * @return 待评价课程列表
     */
    @Override
    public List<PendingReviewVO> listPendingReviews(Long semesterId) {
        Long studentId = SecurityUtils.requireStudentId();
        return baseMapper.selectPendingReviews(studentId, semesterId);
    }

    /**
     * 查询当前学生的评价提交趋势（按月统计）。
     *
     * <p>用于学生端「我提交了多少条评价」的图表；数据量按学生维度聚合，
     * 不会随全校评价总量增长。</p>
     *
     * @return 趋势数据，按时间升序
     */
    @Override
    public List<ReviewTrendVO> getMyReviewTrend() {
        Long studentId = SecurityUtils.requireStudentId();
        return baseMapper.selectStudentReviewTrend(studentId);
    }

    /**
     * 评价开放提醒：给「已修完但尚未评价」的学生定向推送。
     *
     * <p>只发给待评价学生，而不是全量群发：已完成评价的同学收到提醒属于打扰，
     * 也会显著放大推送成本。</p>
     *
     * <p>学期ID 为空时回退到当前学期；连当前学期都没设置则直接返回 0，
     * 不做任何推送——这种情况下推送出去的内容无法说明是哪个学期。</p>
     *
     * <p>推送失败不中断循环：单个学生订阅失效（未授权模板消息）是常态，
     * 若因此抛异常，后面的学生就都收不到了。返回值只统计成功数。</p>
     *
     * @param semesterId 目标学期，为空则取当前学期
     * @return 推送成功的学生数
     */
    @Override
    public int notifyReviewOpen(Long semesterId) {
        // 学期ID 为空则取当前学期，避免调用方必须显式传参
        Long targetSemester = semesterId;
        if (targetSemester == null) {
            Semester current = semesterService.getCurrentSemester();
            if (current == null) {
                log.warn("[评价提醒] 未设置当前学期，跳过推送");
                return 0;
            }
            targetSemester = current.getId();
        }

        // 定向推送：仅「已修完但尚未评价」的学生，避免打扰已完成评价的同学
        List<Long> studentIds = baseMapper.selectStudentsWithPendingReviews(targetSemester);
        if (studentIds.isEmpty()) {
            log.info("[评价提醒] 无待评价学生 semesterId={}", targetSemester);
            return 0;
        }

        Semester semester = semesterMapper.selectById(targetSemester);
        String semesterName = semester == null ? "本学期" : semester.getSemesterName();

        int success = 0;
        for (Long studentId : studentIds) {
            try {
                boolean sent = subscribeService.pushToUser(studentId,
                        MessageSubscribeService.SCENE_REVIEW_OPEN,
                        Map.of("thing1", Map.of("value", semesterName),
                                "thing2", Map.of("value", "评价通道已开放，请及时完成评教")));
                if (sent) {
                    success++;
                }
            } catch (Exception e) {
                // 单个学生失败不影响其余学生
                log.warn("[评价提醒] 推送失败 studentId={}", studentId, e);
            }
        }

        log.info("[评价提醒] 推送完成 semesterId={}, 目标={}, 成功={}",
                targetSemester, studentIds.size(), success);
        return success;
    }

    /**
     * 提交课程评价（新增或修改，由 {@code dto.id} 是否为空区分）。
     *
     * <p>三道前置校验，顺序不可调换：</p>
     * <ol>
     *   <li><b>课程存在</b>——后续要给课程/教师/学期字段赋值，课程不存在则无从谈起；</li>
     *   <li><b>评价窗口开放</b>——未配置时间时 {@code inReviewPeriod()} 返回 true，
     *       保持与改造前一致（不配置即不限制）；</li>
     *   <li><b>参评资格</b>——必须存在该课程的「已修完」选课记录。</li>
     * </ol>
     *
     * <p>先校验窗口再校验资格：窗口关闭是全局状态，若放在后面，
     * 无资格的学生会先收到「无参评资格」，掩盖了真正的原因。</p>
     *
     * @param dto 评价内容，{@code id} 为空表示新增
     * @return 评价记录ID
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long submitReview(CourseReviewDTO dto) {
        Long studentId = SecurityUtils.requireStudentId();
        Course course = courseMapper.selectCourseDetail(dto.getCourseId());
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);

        // 评价窗口校验：与「已修完」校验并列，同属提交前置条件。
        // 时间未配置时 Semester#inReviewPeriod 返回 true，保持与改造前一致的行为
        Semester semester = semesterMapper.selectById(course.getSemesterId());
        if (semester != null && !semester.inReviewPeriod()) {
            throw new BusinessException(ResultCode.REVIEW_WINDOW_CLOSED);
        }

        // 参评资格：必须存在已修完的选课记录
        CourseSelection selection = findFinishedSelection(studentId, dto.getCourseId());
        BusinessException.throwIf(selection == null, ResultCode.REVIEW_NOT_ALLOWED);

        BigDecimal average = calculateAverage(dto);

        if (dto.getId() == null) {
            return createReview(dto, selection, course, average);
        }
        return updateReview(dto, selection, average);
    }

    /**
     * 新增评价。
     *
     * <p>先用 {@code selection_id} 唯一性做业务校验，最终由数据库唯一索引兜底，
     * 避免并发下重复插入。</p>
     */
    private Long createReview(CourseReviewDTO dto, CourseSelection selection,
                              Course course, BigDecimal average) {
        Long exists = baseMapper.countBySelectionId(selection.getId());
        BusinessException.throwIf(exists != null && exists > 0, ResultCode.REVIEW_ALREADY_EXISTS);

        CourseReview review = new CourseReview();
        review.setSelectionId(selection.getId());
        review.setStudentId(selection.getStudentId());
        review.setCourseId(course.getId());
        review.setTeacherId(course.getTeacherId());
        review.setSemesterId(selection.getSemesterId());
        applyScores(review, dto, average);
        review.setStatus(Constants.REVIEW_STATUS_SUBMITTED);
        review.setSubmitTime(LocalDateTime.now());

        save(review);
        log.info("学生提交课程评价: studentId={}, courseId={}, reviewId={}",
                selection.getStudentId(), course.getId(), review.getId());
        return review.getId();
    }

    /**
     * 修改已提交的评价。
     *
     * <p>三条硬约束：评价必须属于当前学生、必须对应本人已修完的选课记录、
     * 未被管理员隐藏。</p>
     */
    private Long updateReview(CourseReviewDTO dto, CourseSelection selection, BigDecimal average) {
        CourseReview exist = getById(dto.getId());
        BusinessException.throwIf(exist == null, ResultCode.REVIEW_NOT_FOUND);
        BusinessException.throwIf(!Objects.equals(exist.getStudentId(), selection.getStudentId()),
                ResultCode.FORBIDDEN, "无权修改他人的评价");
        BusinessException.throwIf(!Objects.equals(exist.getSelectionId(), selection.getId()),
                ResultCode.REVIEW_NOT_ALLOWED);
        BusinessException.throwIf(Constants.REVIEW_STATUS_HIDDEN.equals(exist.getStatus()),
                ResultCode.REVIEW_HIDDEN);

        CourseReview update = new CourseReview();
        update.setId(exist.getId());
        applyScores(update, dto, average);
        // 修改后重新提交，状态回到「已提交」，需管理员重新公开
        update.setStatus(Constants.REVIEW_STATUS_SUBMITTED);
        update.setSubmitTime(LocalDateTime.now());
        updateById(update);

        log.info("学生修改课程评价: reviewId={}, courseId={}", exist.getId(), exist.getCourseId());
        return exist.getId();
    }

    /**
     * 查询「我」提交过的评价。
     *
     * <p>与众不同的是这里<b>不做匿名脱敏</b>（{@code keepOwn=true}）：
     * 本人需要确认自己填了什么、打了几分，脱敏反而妨碍核对。</p>
     *
     * @param semesterId 学期ID，为空表示全部学期
     * @return 本人评价列表
     */
    @Override
    public List<CourseReviewVO> listMyReviews(Long semesterId) {
        Long studentId = SecurityUtils.requireStudentId();
        List<CourseReview> reviews = baseMapper.selectStudentReviews(studentId, semesterId);
        // 本人评价无需匿名处理，保持原样展示，便于确认自己填了什么
        return reviews.stream().map(review -> toVO(review, true)).toList();
    }

    /**
     * 查询「我」对某门课的评价。
     *
     * <p>未评价时返回 {@code null} 而不是抛异常：前端用「有无数据」决定
     * 展示「去评价」还是「查看/修改」，返回 404 会让前端必须区分错误类型。</p>
     *
     * @param courseId 课程ID
     * @return 本人评价，未提交时返回 {@code null}
     */
    @Override
    public CourseReviewVO getMyReview(Long courseId) {
        Long studentId = SecurityUtils.requireStudentId();
        CourseReview review = getOne(Wrappers.<CourseReview>lambdaQuery()
                .eq(CourseReview::getStudentId, studentId)
                .eq(CourseReview::getCourseId, courseId)
                .last("LIMIT 1"));
        return review == null ? null : toVO(review, true);
    }

    /**
     * 学生撤回自己提交的评价。
     *
     * <p>限制：只能撤回自己的、且未被管理员隐藏的评价。
     * 已隐藏的评价不允许再改动，否则学生可以「撤回—重填」来绕过管理员的处理结果。</p>
     *
     * <p><b>这里是物理删除</b>：{@code CourseReview} 未继承 {@code BaseEntity}
     * （没有 {@code deleted} 字段），因此 {@code removeById} 执行真实 DELETE，
     * {@code selection_id} 唯一索引随之释放，学生才能重新提交该课程的评价。
     * 若改成逻辑删除，唯一索引仍被占用，重新提交会撞唯一键。</p>
     *
     * @param id 评价ID
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteMyReview(Long id) {
        Long studentId = SecurityUtils.requireStudentId();
        CourseReview review = getById(id);
        BusinessException.throwIf(review == null, ResultCode.REVIEW_NOT_FOUND);
        BusinessException.throwIf(!Objects.equals(review.getStudentId(), studentId),
                ResultCode.FORBIDDEN, "无权撤回他人的评价");
        BusinessException.throwIf(Constants.REVIEW_STATUS_HIDDEN.equals(review.getStatus()),
                ResultCode.REVIEW_HIDDEN);

        // 物理删除：CourseReview 未继承 BaseEntity（无 @TableLogic 的 deleted 字段），
        // 因此 removeById 执行真实 DELETE，selection_id 唯一索引随之释放，
        // 学生撤回后可重新提交该课程的评价
        removeById(id);
        log.info("学生撤回课程评价: studentId={}, reviewId={}, courseId={}",
                studentId, id, review.getCourseId());
    }

    // ============================ 课程维度查询 ============================

    /**
     * 查询课程的评教汇总（平均分、参评率、各维度均分）。
     *
     * <p>统计口径见类注释：均分只统计非隐藏评价；参评率分母为该课程「已修完」人数。</p>
     *
     * @param courseId 课程ID
     * @return 汇总数据
     */
    @Override
    public CourseReviewSummaryVO getCourseReviewSummary(Long courseId) {
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        return baseMapper.selectCourseReviewSummary(courseId);
    }

    /**
     * 分页查询某课程的公开评价（学生/教师可见）。
     *
     * <p>只返回 {@code status=PUBLISHED} 的评价：已提交但未被管理员公开的评价
     * 对外不可见，避免未审核内容直接展示。</p>
     *
     * <p>排序为「评分高的在前 → 提交时间新的在前」，让有价值的长评更容易被看到。
     * 此处一律匿名（{@code keepOwn=false}），即使是学生本人查看列表也不例外，
     * 与他人看到的完全一致。</p>
     *
     * @param courseId 课程ID
     * @param pageNum  页码
     * @param pageSize 每页条数，上限由分页插件收敛
     */
    @Override
    public PageResult<CourseReviewVO> listCourseReviews(Long courseId, Long pageNum, Long pageSize) {
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);

        IPage<CourseReview> page = page(new Page<>(pageNum, pageSize),
                Wrappers.<CourseReview>lambdaQuery()
                        .eq(CourseReview::getCourseId, courseId)
                        .eq(CourseReview::getStatus, Constants.REVIEW_STATUS_PUBLISHED)
                        .orderByDesc(CourseReview::getAverageScore)
                        .orderByDesc(CourseReview::getSubmitTime));
        // 公开列表对所有人匿名，即使学生本人查看他人评价也不例外
        return PageResult.of(page, review -> toVO(review, false));
    }

    // ============================ 教师端（只读） ============================

    /**
     * 查询「我教的」课程的评教汇总（教师端）。
     *
     * <p>只返回当前教师本人授课课程的汇总，教师身份取自令牌，
     * 不存在「传别人 teacherId 看别人评教」的入口。</p>
     *
     * @param semesterId 学期ID，为空表示全部学期
     * @return 按课程聚合的汇总列表
     */
    @Override
    public List<CourseReviewSummaryVO> listMyReviewSummary(Long semesterId) {
        Long teacherId = SecurityUtils.requireTeacherId();
        return baseMapper.selectTeacherReviewSummary(teacherId, semesterId);
    }

    /**
     * 查询某课程的评教明细（教师端）。
     *
     * <p>先 {@code checkCourseOwner} 校验归属：教师只能看自己授的课，
     * 否则任何人都能拿 courseId 遍历全校评教。</p>
     *
     * <p>只返回<b>已公开</b>评价且一律匿名：教师能看到具体内容，
     * 但不该知道是谁写的——这是评教制度成立的前提。</p>
     *
     * @param courseId 课程ID
     * @return 汇总 + 评价明细
     */
    @Override
    public CourseReviewDetailVO getCourseReviews(Long courseId) {
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        checkCourseOwner(course, "无权查看该课程的评价");

        CourseReviewDetailVO vo = new CourseReviewDetailVO();
        vo.setSummary(baseMapper.selectCourseReviewSummary(courseId));
        // 教师端仅可见已公开评价，且一律匿名脱敏
        List<CourseReview> reviews = baseMapper.selectCoursePublishedReviews(courseId);
        vo.setReviews(reviews.stream().map(review -> toVO(review, false)).toList());
        return vo;
    }

    // ============================ 管理员端 ============================

    /**
     * 分页查询评价（管理端）。
     *
     * <p>与管理端其它列表不同，这里 {@code keepIdentity=true}：管理员需要看到
     * 真实学生信息以处理投诉与审计，但 {@code anonymous} 标记仍保留，
     * 前端据此决定是否展示「匿名」标签。</p>
     *
     * <p>这意味着<b>该接口的返回体包含学生身份</b>，必须由
     * {@code @PreAuthorize} 限定为管理员，不可开放给其它角色。</p>
     *
     * @param query 查询条件（课程、教师、学期、状态、关键字、分页）
     */
    @Override
    public PageResult<CourseReviewVO> pageReviews(CourseReviewQueryDTO query) {
        IPage<CourseReview> page = baseMapper.selectReviewPage(
                new Page<>(query.getPageNum(), query.getPageSize()), query);
        // 管理员保留完整身份信息用于审计，但仍区分匿名标记供前端展示
        return PageResult.of(page, review -> toVO(review, false, true));
    }

    /**
     * 校验操作原因是否合法（供 Controller 预校验使用）。
     *
     * <p>暴露为接口方法是为了让前端能在提交前拿到具体错误提示，
     * 而不是提交后才失败；真正的校验仍会在具体操作里再执行一次。</p>
     *
     * @param reason 操作原因
     */
    @Override
    public void validateOperationReason(String reason) {
        validateReason(reason);
    }

    /**
     * 变更单条评价的公开状态（公开 / 隐藏）。
     *
     * <p>只接受「已公开」与「已隐藏」两种目标状态：评价的初始状态是「已提交」，
     * 由系统写入，不允许管理员手工回退到它，否则会被误判为「未审核」。</p>
     *
     * <p>隐藏操作必须带原因，用于审计追责——隐藏评价属于对学生的负面处置，
     * 没有原因的处置无法解释。</p>
     *
     * @param id     评价ID
     * @param status 目标状态（PUBLISHED / HIDDEN）
     * @param reason 操作原因
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateReviewStatus(Long id, Integer status, String reason) {
        CourseReview review = getById(id);
        BusinessException.throwIf(review == null, ResultCode.REVIEW_NOT_FOUND);
        BusinessException.throwIf(!Constants.REVIEW_STATUS_PUBLISHED.equals(status)
                        && !Constants.REVIEW_STATUS_HIDDEN.equals(status),
                ResultCode.PARAM_ERROR, "仅支持变更为『已公开』或『已隐藏』");
        validateReason(reason);

        CourseReview update = new CourseReview();
        update.setId(id);
        update.setStatus(status);
        updateById(update);

        log.info("管理员变更评价状态: reviewId={}, status={}, reason={}", id, status, reason);
    }

    /**
     * 一键公开某学期全部未公开的评价。
     *
     * <p>用一条 {@code UPDATE ... WHERE status <> PUBLISHED} 完成，
     * 不逐条循环更新：评价量大时逐条会产生上千次往返并长时间持有大量行锁。</p>
     *
     * <p>条件里排除已公开的记录，一是让返回值「公开了 N 条」的口径准确
     * （而不是把已公开的也计入影响行数），二是避免无谓地改写这些行。</p>
     *
     * @param semesterId 学期ID，为空表示全部学期
     * @param reason     操作原因，必填
     * @return 本次实际公开的条数
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int publishAllReviews(Long semesterId, String reason) {
        validateReason(reason);

        // 只处理未公开的评价：已提交(1) 与 已隐藏(3) 一并公开；
        // 已公开(2) 不重复处理，避免影响行数虚高、也让「公开 X 条」的口径准确
        int updated = baseMapper.update(null, Wrappers.<CourseReview>lambdaUpdate()
                .ne(CourseReview::getStatus, Constants.REVIEW_STATUS_PUBLISHED)
                .eq(semesterId != null, CourseReview::getSemesterId, semesterId)
                .set(CourseReview::getStatus, Constants.REVIEW_STATUS_PUBLISHED));

        log.info("管理员一键公开评价: semesterId={}, count={}, reason={}", semesterId, updated, reason);
        return updated;
    }

    /**
     * 管理员删除评价。
     *
     * <p>与学生撤回同为<b>物理删除</b>，理由相同：释放 {@code selection_id} 唯一索引，
     * 让学生可以重新提交。这也意味着删除不可恢复，因此强制要求填写原因并入日志。</p>
     *
     * @param id     评价ID
     * @param reason 删除原因，必填
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteReview(Long id, String reason) {
        CourseReview review = getById(id);
        BusinessException.throwIf(review == null, ResultCode.REVIEW_NOT_FOUND);
        validateReason(reason);

        // 同样为物理删除，保证学生可重新提交该课程评价
        removeById(id);
        log.info("管理员删除评价: reviewId={}, courseId={}, reason={}",
                id, review.getCourseId(), reason);
    }

    /**
     * 查询评教总体统计（管理端）。
     *
     * <p>{@code selectStatistics} 在无数据时返回 {@code null}（聚合查询无匹配行时
     * 部分数据库返回空结果），此处显式兜底为全 0，避免前端拿到 null 后崩在渲染层。</p>
     *
     * <p>参评率单独计算而不在 SQL 内联：分母是「已修完人数」，
     * 与分子「评价数」来自不同表，拆开算便于分别排查。</p>
     *
     * @param semesterId 学期ID，为空表示全部学期
     * @return 统计数据，参评率为百分比整数
     */
    @Override
    public ReviewStatisticsVO getReviewStatistics(Long semesterId) {
        ReviewStatisticsVO vo = baseMapper.selectStatistics(semesterId);
        if (vo == null) {
            vo = new ReviewStatisticsVO();
            vo.setReviewCount(0L);
            vo.setPublishedCount(0L);
            vo.setHiddenCount(0L);
            vo.setAverageScore(BigDecimal.ZERO);
            vo.setCourseCount(0L);
        }
        vo.setParticipateRate(calculateParticipateRate(semesterId));
        return vo;
    }

    /**
     * 计算参评率：已评价记录数 / 已修完人次。
     *
     * <p>分母取「已修完人次」而非「已选人次」，否则未修完的学生会稀释参评率，
     * 使指标失去参考意义。</p>
     */
    private Integer calculateParticipateRate(Long semesterId) {
        Long finished = selectionMapper.selectCount(Wrappers.<CourseSelection>lambdaQuery()
                .eq(CourseSelection::getStatus, Constants.SELECTION_FINISHED)
                .eq(semesterId != null, CourseSelection::getSemesterId, semesterId));
        if (finished == null || finished == 0) {
            return 0;
        }
        Long reviewed = baseMapper.selectCount(Wrappers.<CourseReview>lambdaQuery()
                .eq(semesterId != null, CourseReview::getSemesterId, semesterId));
        long count = reviewed == null ? 0L : reviewed;
        return (int) Math.round(count * 100.0 / finished);
    }

    // ============================ 内部方法 ============================

    /**
     * 查询学生某门课程「已修完」的选课记录。
     *
     * @return 选课记录；不存在或未修完时返回 {@code null}
     */
    private CourseSelection findFinishedSelection(Long studentId, Long courseId) {
        return selectionMapper.selectOne(Wrappers.<CourseSelection>lambdaQuery()
                .eq(CourseSelection::getStudentId, studentId)
                .eq(CourseSelection::getCourseId, courseId)
                .eq(CourseSelection::getStatus, Constants.SELECTION_FINISHED)
                .last("LIMIT 1"));
    }

    /**
     * 校验当前用户是否有权查看指定课程的评价。
     *
     * <p>管理员不受限；教师仅能查看自己授课的课程。</p>
     */
    private void checkCourseOwner(Course course, String message) {
        LoginUser loginUser = SecurityUtils.getLoginUser();
        if (loginUser.isAdmin()) {
            return;
        }
        BusinessException.throwIf(!loginUser.isTeacher()
                        || !Objects.equals(course.getTeacherId(), loginUser.getTeacherId()),
                ResultCode.ROLE_NOT_ALLOWED, message);
    }

    /**
     * 校验分数取值与文字长度。
     *
     * <p>{@code @DecimalMin/@DecimalMax} 已在 DTO 层拦截常规越界，
     * 此处兜底防御绕过校验的调用（如内部服务调用）。</p>
     */
    private void applyScores(CourseReview review, CourseReviewDTO dto, BigDecimal average) {
        review.setScoreContent(validateScore(dto.getScoreContent(), "教学内容"));
        review.setScoreTeaching(validateScore(dto.getScoreTeaching(), "教学方法"));
        review.setScoreAttitude(validateScore(dto.getScoreAttitude(), "教学态度"));
        review.setScoreGain(validateScore(dto.getScoreGain(), "学习收获"));
        review.setAverageScore(average);

        String content = StrUtil.trim(dto.getContent());
        if (StrUtil.isNotBlank(content)) {
            BusinessException.throwIf(content.length() < Constants.REVIEW_MIN_CONTENT_LENGTH
                            || content.length() > Constants.REVIEW_MAX_CONTENT_LENGTH,
                    ResultCode.REVIEW_CONTENT_ILLEGAL);
        }
        review.setContent(content);
        review.setAnonymous(dto.getAnonymous() == null
                ? Constants.REVIEW_ANONYMOUS_YES : dto.getAnonymous());
    }

    /**
     * 校验单个评价维度得分是否落在 1-5 区间。
     */
    private BigDecimal validateScore(BigDecimal score, String dimension) {
        BusinessException.throwIf(score == null, ResultCode.REVIEW_CONTENT_ILLEGAL,
                "请为" + dimension + "打分");
        BusinessException.throwIf(
                score.compareTo(BigDecimal.valueOf(Constants.REVIEW_MIN_SCORE)) < 0
                        || score.compareTo(BigDecimal.valueOf(Constants.REVIEW_MAX_SCORE)) > 0,
                ResultCode.REVIEW_CONTENT_ILLEGAL,
                dimension + "评分需在 " + Constants.REVIEW_MIN_SCORE
                        + "-" + Constants.REVIEW_MAX_SCORE + " 分之间");
        return score.setScale(1, RoundingMode.HALF_UP);
    }

    /**
     * 计算综合评分：四个维度的算术平均，保留 1 位小数。
     *
     * <p>综合分由后端计算而非接收前端入参，避免被篡改为不合理的高分。</p>
     */
    private BigDecimal calculateAverage(CourseReviewDTO dto) {
        BigDecimal sum = dto.getScoreContent()
                .add(dto.getScoreTeaching())
                .add(dto.getScoreAttitude())
                .add(dto.getScoreGain());
        return sum.divide(BigDecimal.valueOf(Constants.REVIEW_DIMENSION_COUNT),
                1, RoundingMode.HALF_UP);
    }

    /**
     * 校验管理员操作原因。
     */
    /**
     * 校验管理员操作原因。
     *
     * <p>要求最小长度而非仅要求非空：一个字的「无」没有审计价值，
     * 处置类操作（隐藏/删除）需要能解释「为什么」。</p>
     */
    private void validateReason(String reason) {
        BusinessException.throwIf(StrUtil.isBlank(reason)
                        || StrUtil.trim(reason).length() < Constants.REVIEW_REASON_MIN_LENGTH,
                ResultCode.PARAM_ERROR,
                "请填写操作原因（不少于 " + Constants.REVIEW_REASON_MIN_LENGTH + " 个字）");
    }

    /**
     * 实体转展示对象。
     *
     * @param review  评价实体
     * @param keepOwn 是否保留本人身份（学生查看自己的评价时为 true）
     */
    private CourseReviewVO toVO(CourseReview review, boolean keepOwn) {
        return toVO(review, keepOwn, false);
    }

    /**
     * 实体转展示对象（脱敏总入口）。
     *
     * <p><b>所有对外返回都必须经过这里</b>，不允许实体直出。原因：</p>
     * <ul>
     *   <li>匿名评价若直出，{@code studentName}/{@code stuNo} 会泄露身份，评教即刻失去可信度；</li>
     *   <li>三个参数控制三种可见性，散落在各处的 if 判断迟早会漏一处；</li>
     *   <li>集中处理后，新增接口只要走本方法就默认是安全的。</li>
     * </ul>
     *
     * <p>可见性矩阵：</p>
     * <table border="1">
     *   <tr><th>场景</th><th>keepOwn</th><th>keepIdentity</th><th>姓名</th><th>学号</th></tr>
     *   <tr><td>学生看自己的</td><td>true</td><td>false</td><td>真实</td><td>不下发</td></tr>
     *   <tr><td>公开列表 / 教师端</td><td>false</td><td>false</td><td>匿名则「匿名同学」</td><td>不下发</td></tr>
     *   <tr><td>管理员审计</td><td>false</td><td>true</td><td>真实</td><td>下发</td></tr>
     * </table>
     *
     * @param review       评价实体
     * @param keepOwn      是否保留本人身份（学生查看自己的评价时为 true）
     * @param keepIdentity 是否保留完整身份（仅管理员审计时为 true，学号下发）
     */
    private CourseReviewVO toVO(CourseReview review, boolean keepOwn, boolean keepIdentity) {
        if (review == null) {
            return null;
        }
        CourseReviewVO vo = new CourseReviewVO();
        vo.setId(review.getId());
        vo.setCourseId(review.getCourseId());
        vo.setCourseCode(review.getCourseCode());
        vo.setCourseName(review.getCourseName());
        vo.setTeacherName(review.getTeacherName());
        vo.setSemesterName(review.getSemesterName());
        vo.setScoreContent(review.getScoreContent());
        vo.setScoreTeaching(review.getScoreTeaching());
        vo.setScoreAttitude(review.getScoreAttitude());
        vo.setScoreGain(review.getScoreGain());
        vo.setAverageScore(review.getAverageScore());
        vo.setContent(review.getContent());
        vo.setAnonymous(review.getAnonymous());
        vo.setStatus(review.getStatus());
        vo.setSubmitTime(review.getSubmitTime());

        boolean anonymous = Constants.REVIEW_ANONYMOUS_YES.equals(review.getAnonymous());
        if (keepOwn || keepIdentity) {
            vo.setStudentName(review.getStudentName());
            // 匿名评价对教师与同学隐藏学号，仅管理员审计时保留
            vo.setStuNo(keepIdentity ? review.getStuNo() : null);
        } else {
            vo.setStudentName(anonymous
                    ? ANONYMOUS_NAME : StrUtil.blankToDefault(review.getStudentName(), ANONYMOUS_NAME));
            // 非本人、非管理员场景一律不下发学号
            vo.setStuNo(null);
        }
        return vo;
    }
}
