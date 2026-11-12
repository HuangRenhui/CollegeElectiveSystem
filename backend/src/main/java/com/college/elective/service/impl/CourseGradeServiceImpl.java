package com.college.elective.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.college.elective.common.*;
import com.college.elective.dto.GradeInputDTO;
import com.college.elective.entity.Course;
import com.college.elective.entity.CourseGrade;
import com.college.elective.entity.CourseSelection;
import com.college.elective.entity.GradeChangeLog;
import com.college.elective.entity.Student;
import com.college.elective.mapper.CourseGradeMapper;
import com.college.elective.mapper.CourseMapper;
import com.college.elective.mapper.CourseSelectionMapper;
import com.college.elective.mapper.GradeChangeLogMapper;
import com.college.elective.mapper.StudentMapper;
import com.college.elective.security.LoginUser;
import com.college.elective.security.SecurityUtils;
import com.college.elective.service.CourseGradeService;
import com.college.elective.service.MailNoticeService;
import com.college.elective.service.MessageNoticeService;
import com.college.elective.service.MessageSubscribeService;
import com.college.elective.vo.GpaTrendVO;
import com.college.elective.vo.GradeChangeLogVO;
import com.college.elective.vo.GradeReportVO;
import cn.hutool.core.util.StrUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 成绩服务实现。
 *
 * <h3>能力范围</h3>
 * <p>本类承担两类职责：</p>
 * <ul>
 *   <li><b>查询类</b>：{@link #pageGrades}（成绩分页）、
 *       {@link #listCourseGradeSheet}（录入单，含教师归属校验）、
 *       {@link #getStudentGradeReport}（成绩单与绩点统计）</li>
 *   <li><b>录入与发布</b>：{@link #inputGrades}（批量录入，草稿）、
 *       {@link #publishGrades}（草稿 → 已发布）、
 *       {@link #revokeGrades}（已发布 → 草稿）</li>
 * </ul>
 *
 * <h3>核心业务规则</h3>
 * <ul>
 *   <li><b>成绩构成</b>：总评 = 平时成绩 × 30% + 期末成绩 × 70%；单边缺失时按已有成绩折算</li>
 *   <li><b>绩点换算</b>：4.0 制分段映射（≥90 为 4.0，&lt;60 为 0，区间内分档）</li>
 *   <li><b>状态流转</b>：草稿(0) → 已发布(1) → 已归档(2)；已发布/已归档不可直接修改</li>
 *   <li><b>发布约束</b>：存在未录入总评成绩的学生时禁止发布</li>
 *   <li><b>数据联动</b>：发布后将 course_selection.status 置为 2，并回写成绩到 selection.score</li>
 *   <li><b>权限校验</b>：教师仅能操作自己授课课程的成绩（管理员除外）</li>
 * </ul>
 *
 * <h3>状态联动的连带影响</h3>
 * <p>成绩与选课记录通过 {@code course_grade.selection_id}（唯一键）一对一关联。
 * <b>草稿阶段不回写</b> {@code course_selection.score}（否则学生会被「已录分不可退课」误锁），
 * 仅在发布时回写；整门课撤回会把 {@code course_selection.status} 退回 1（已选课），
 * 单生更正只清空分数快照、保留 2（已修完）。
 * 而该状态同时是<b>教学评价「参评资格」</b>的判定依据，也是「我的选课」页
 * 「去评价」按钮的显示条件——<b>改动联动逻辑时需一并考虑评价模块</b>。</p>
 *
 * <h3>实现要点</h3>
 * <ul>
 *   <li><b>总评与绩点由后端计算</b>：DTO 不接收总评字段，杜绝前端篡改为不合理高分</li>
 *   <li><b>清空字段须用 {@code LambdaUpdateWrapper.set(..., null)}</b>：
 *       {@code updateById} 默认忽略 null，无法把 {@code publishTime} / {@code dropTime} 置空</li>
 *   <li><b>批量操作</b>：成绩明细逐条处理，联动选课时用 {@code IN} 一次批量更新</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CourseGradeServiceImpl extends ServiceImpl<CourseGradeMapper, CourseGrade>
    implements CourseGradeService {

    /**
     * 课程 Mapper：查询课程详情、校验成绩操作权限
     */
    private final CourseMapper courseMapper;

    /**
     * 选课 Mapper：定位选课记录、联动选课状态
     */
    private final CourseSelectionMapper selectionMapper;

    /**
     * 订阅消息服务：成绩发布后向学生推送提醒（未配置模板时自动跳过）
     */
    private final MessageSubscribeService subscribeService;

    /**
     * 学生 Mapper：把学生表主键转换为 sys_user.id，供站内信定位接收人
     */
    private final StudentMapper studentMapper;

    /**
     * 站内信服务：成绩发布后批量通知学生（站内可见，不依赖微信配置）
     */
    private final MessageNoticeService messageNoticeService;

    /**
     * 邮件通知服务：成绩发布后异步发提醒邮件（未配置 SMTP 时自动跳过）
     */
    private final MailNoticeService mailNoticeService;

    /**
     * 成绩更正留痕 Mapper：单生撤回/重新发布时写入改前改后快照
     */
    private final GradeChangeLogMapper changeLogMapper;

    /**
     * 及格分数线
     */
    private static final BigDecimal PASS_SCORE = new BigDecimal("60");

    /**
     * 教师批量录入成绩（保存为草稿）。
     *
     * <p><b>录入流程</b>：</p>
     * <ol>
     *   <li>校验 {@code courseId} 非空，查询课程并做教师权限校验
     *       （管理员不受限，教师仅能操作自己授课的课程，越权返回 4004）</li>
     *   <li>遍历 {@code dto.getItems()}：
     *     <ul>
     *   <li>校验成绩范围（0-100），越界抛 4003；允许为 {@code null}（该项暂未录入）</li>
     *       <li>定位选课记录：优先 {@code selectionId}，其次 {@code studentId} + 本课程</li>
     *       <li>查询已有成绩（{@code selectionId} 唯一）：已发布/已归档抛 4002；
     *  新增时初始化关联字段并置 {@code status = 0}（草稿）</li>
     *       <li>由<b>后端</b>计算总评与绩点（DTO 不接收总评，杜绝前端篡改）</li>
     *    <li>设置 {@code inputTime}、{@code inputBy} 后保存</li>
     *       <li><b>不回写</b> {@code course_selection.score}：草稿成绩对学生不可见，
     *  回写会误触发「已录分不可退课」的锁定</li>
     *     </ul>
     *   </li>
     * </ol>
     *
     * <p><b>整体事务</b>：任一条明细校验失败即整体回滚，避免出现「部分录入」的中间态。</p>
     *
     * @param dto 成绩录入参数（批量）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void inputGrades(GradeInputDTO dto) {
        Long courseId = dto.getCourseId();
        BusinessException.throwIf(courseId == null, ResultCode.PARAM_ERROR);

        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);

        checkGradeAccess(course);

        Long operatorId = SecurityUtils.getLoginUser().getUserId();
        LocalDateTime now = LocalDateTime.now();
        Long semesterId = course.getSemesterId();

        for (GradeInputDTO.GradeItemDTO item : dto.getItems()) {
            // 1. 取值校验：允许 null（表示该项暂未录入），非 null 时必须在 0-100
            checkScoreRange(item.getUsualScore(), "平时成绩");
            checkScoreRange(item.getExamScore(), "期末成绩");

            // 2. 定位选课记录：优先 selectionId，其次 studentId + 本课程
            CourseSelection selection = locateSelection(item, courseId);
            BusinessException.throwIf(selection == null, ResultCode.DATA_NOT_FOUND, "未找到对应的选课记录");
            // 3. 查询是否已有成绩（selectionId 唯一）
            CourseGrade existing = baseMapper.selectOne(Wrappers.<CourseGrade>lambdaQuery()
                .eq(CourseGrade::getSelectionId, selection.getId()));

            // 已发布/已归档不允许修改，需先撤回
            BusinessException.throwIf(existing != null
                    && !Constants.GRADE_STATUS_DRAFT.equals(existing.getStatus()),
                ResultCode.GRADE_ALREADY_PUBLISHED);
            // 防御历史脏数据：已有成绩的课程归属必须与本次操作课程一致
            BusinessException.throwIf(existing != null
                    && !Objects.equals(existing.getCourseId(), courseId),
                ResultCode.NOT_COURSE_TEACHER);

            CourseGrade grade = existing != null ? existing : new CourseGrade();
            if (existing == null) {
                grade.setCourseId(courseId);
                grade.setSemesterId(semesterId);
                grade.setSelectionId(selection.getId());
                grade.setStatus(Constants.GRADE_STATUS_DRAFT);
                grade.setStudentId(selection.getStudentId());
            }

            // 4. 转换成绩（Double → BigDecimal，保留 1 位小数）
            BigDecimal usual = toScore(item.getUsualScore());
            BigDecimal exam = toScore(item.getExamScore());
            grade.setUsualScore(usual);
            grade.setExamScore(exam);

            // 5. 总评与绩点由后端计算，防止前端篡改
            BigDecimal total = calcTotalScore(usual, exam);
            grade.setTotalScore(total);
            grade.setGradePoint(calcGradePoint(total));
            grade.setIsPass(total != null && total.compareTo(BigDecimal.valueOf(Constants.PASS_SCORE)) >= 0 ? 1 : 0);
            grade.setRemark(item.getRemark());
            grade.setInputBy(operatorId);
            grade.setInputTime(now);

            // 6. 保存
            saveOrUpdate(grade);
            // 7. 这里不回写 course_selection.score：
            //    草稿成绩对学生不可见，也不应因「已录分」提前锁定退课；
            //    总评统一在 publishGrades 发布时回写。
            //    同时清理历史版本遗留的草稿分数，保证「选课分数 = 已发布总评」这一不变量
            if (selection.getScore() != null) {
                selectionMapper.update(null, Wrappers.<CourseSelection>lambdaUpdate()
                    .eq(CourseSelection::getId, selection.getId())
                    .set(CourseSelection::getScore, null));
            }
        }
        log.info("[成绩录入] 成功 courseId={}, 明细数={}, operatorId={}",
            courseId, dto.getItems().size(), operatorId);
    }

    /**
     * 发布课程成绩（草稿 → 已发布）。
     *
     * <p><b>发布流程</b>：</p>
     * <ol>
     *   <li>查询课程并做教师权限校验；</li>
     *   <li>取该课程草稿状态的成绩记录，为空则提示「暂无可发布的成绩记录」；</li>
     *   <li><b>完整性校验</b>：若仍有记录的总评为 {@code null}，抛
     *       「还有 N 名学生未录入成绩，无法发布」——避免学生查到「已发布但没分数」；</li>
     *   <li>批量置为已发布（{@code status = 1}）并写入 {@code publishTime}；</li>
     *   <li><b>数据联动</b>：将对应选课记录 {@code status} 由 1（已选课）改为 2（已修完）。
     *       注意 {@code status = 2} 是教学评价的参评资格依据，也是「我的选课」页
     *       「去评价」按钮的显示条件；</li>
     *   <li>副作用提示：选课记录变为 2 后，课表查询与时间冲突检测（均只查
     *       {@code status = 1}）将不再包含这些课程——这是符合预期的，课程已结束。</li>
     * </ol>
     *
     * @param courseId   课程ID
     * @param studentIds 指定发布的学生ID列表；为空则发布整门课的全部草稿
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publishGrades(Long courseId, List<Long> targetStudentIds) {
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        checkGradeAccess(course);
        boolean scoped = targetStudentIds != null && !targetStudentIds.isEmpty();
        // 1. 取该课程草稿状态的成绩记录（指定学生时只取这些学生）
        List<CourseGrade> drafts = baseMapper.selectList(Wrappers.<CourseGrade>lambdaQuery()
            .eq(CourseGrade::getCourseId, courseId)
            .eq(CourseGrade::getStatus, Constants.GRADE_STATUS_DRAFT)
            .in(scoped, CourseGrade::getStudentId, targetStudentIds));
        BusinessException.throwIf(drafts.isEmpty(), ResultCode.DATA_NOT_FOUND,
            "暂无可发布的成绩记录");

        // 2. 完整性校验（两重，缺一不可）
        // 2.1 草稿记录中仍有总评为 null 的，禁止发布
        long missing = drafts.stream().filter(g -> g.getTotalScore() == null).count();
        BusinessException.throwIf(missing > 0, ResultCode.PARAM_ERROR,
            String.format("还有 %d 名学生未录入成绩，无法发布", missing));

        // 2.2 已选课学生必须都有成绩记录
        //     只校验 2.1 是不够的：若某学生从未被录入过成绩，他根本不会出现在
        //     drafts 中，「草稿内无空 totalScore」这条就形同虚设，发布后会出现
        //     「已选课却查不到成绩」的情况。故需比对「已选课学生 − 已有成绩记录」差集。
        //     注意：这里必须用「全部成绩记录」而不是仅有草稿，否则分批发布时
        //     已发布的记录不在 drafts 里，会被误判成「没有成绩记录」而卡住后续发布。
        List<Long> selectedSelectionIds = selectionMapper.selectList(
                Wrappers.<CourseSelection>lambdaQuery()
                    .eq(CourseSelection::getCourseId, courseId)
                    .in(CourseSelection::getStatus,
                        Constants.SELECTION_SELECTED, Constants.SELECTION_FINISHED)
                    .in(scoped, CourseSelection::getStudentId, targetStudentIds))
            .stream().map(CourseSelection::getId).toList();
        Set<Long> gradedSelectionIds = baseMapper.selectList(
                Wrappers.<CourseGrade>lambdaQuery()
                    .eq(CourseGrade::getCourseId, courseId)
                    .in(scoped, CourseGrade::getStudentId, targetStudentIds))
            .stream()
            .map(CourseGrade::getSelectionId)
            .filter(Objects::nonNull)
            .collect(Collectors.toSet());
        long ungraded = selectedSelectionIds.stream()
            .filter(id -> !gradedSelectionIds.contains(id))
            .count();
        BusinessException.throwIf(ungraded > 0, ResultCode.PARAM_ERROR,
            String.format("还有 %d 名已选课学生没有成绩记录，无法发布", ungraded));

        LocalDateTime now = LocalDateTime.now();

        // 3. 批量置为已发布（指定学生时只更新这些学生）
        baseMapper.update(null, Wrappers.<CourseGrade>lambdaUpdate()
            .eq(CourseGrade::getCourseId, courseId)
            .eq(CourseGrade::getStatus, Constants.GRADE_STATUS_DRAFT)
            .in(scoped, CourseGrade::getStudentId, targetStudentIds)
            .set(CourseGrade::getStatus, Constants.GRADE_STATUS_PUBLISHED)
            .set(CourseGrade::getPublishTime, now));

        // 4. 数据联动：对应选课记录 status 1（已选课）→ 2（已修完）
        //    注意：status = 2 是教学评价「参评资格」的判定依据，
        //    也是「我的选课」页「去评价」按钮的显示条件
        List<Long> selectionIds = drafts.stream().map(CourseGrade::getSelectionId)
            .filter(Objects::nonNull).toList();
        if (!selectionIds.isEmpty()) {
            selectionMapper.update(null, Wrappers.<CourseSelection>lambdaUpdate()
                .in(CourseSelection::getId, selectionIds)
                .set(CourseSelection::getStatus, Constants.SELECTION_FINISHED));
        }

        // 4.1 发布后才回写总评到选课记录：
        //     学生端由此展示成绩，也是「已录分不可退课」的判定依据；
        //     草稿成绩不回写，避免学生提前看到未发布分数、并被误锁退课
        drafts.stream()
            .filter(draft -> draft.getSelectionId() != null && draft.getTotalScore() != null)
            .forEach(draft -> selectionMapper.update(null,
                Wrappers.<CourseSelection>lambdaUpdate()
                    .eq(CourseSelection::getId, draft.getSelectionId())
                    .set(CourseSelection::getScore, draft.getTotalScore())));

        // 5. 补写「更正后重新发布」留痕：只针对上一次变更是「撤回更正」的成绩，
        //    首次发布（无任何更正记录）不会产生多余日志
        recordRepublishLogs(drafts);

        // 6. 事务提交后推送「成绩发布」订阅消息
        List<Long> studentIds = drafts.stream()
            .map(CourseGrade::getStudentId)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
        notifyGradePublished(course, studentIds);

        log.info("[成绩发布] 成功 courseId={}, 发布数={}", courseId, drafts.size());
    }

    /**
     * 成绩发布后推送订阅消息。
     *
     * <p><b>为什么注册在事务提交后</b>：推送涉及外部 HTTP 调用，
     * 若放在事务内，一旦事务回滚就会出现「消息已发、数据未落库」的不一致；
     * 同时外部调用的耗时也会长时间占用数据库连接。</p>
     *
     * <p>单个学生推送失败不影响其余学生，也不影响成绩发布本身。</p>
     *
     * @param course     已发布成绩的课程
     * @param studentIds 接收提醒的学生ID列表
     */
    private void notifyGradePublished(Course course, List<Long> studentIds) {
        if (studentIds.isEmpty()) {
            return;
        }
        // 无活动事务时（如单元测试直接调用）退化为立即执行
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            doPushGradePublished(course, studentIds);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                doPushGradePublished(course, studentIds);
            }
        });
    }

    /**
     * 实际执行推送。
     *
     * <p>模板字段键（thing1 / thing2 等）由微信公众平台申请模板时确定，
     * 若模板变更需同步调整此处。</p>
     */
    private void doPushGradePublished(Course course, List<Long> studentIds) {
        // 批量发站内信：一次事件通知全班，用 sendBatch 避免逐条插入的 N 次 SQL。
        // receiver_id 需要 sys_user.id，而此处 studentIds 是学生表主键，
        // 故先经 studentMapper 批量转换。
        List<Long> userIds = studentIds.stream()
            .map(studentMapper::selectById)
            .filter(s -> s != null && s.getUserId() != null)
            .map(Student::getUserId)
            .toList();
        if (!userIds.isEmpty()) {
            try {
                messageNoticeService.sendBatch(
                    userIds,
                    "GRADE",
                    "成绩已发布",
                    String.format("《%s》的成绩已发布，请前往「我的成绩」查看。", course.getCourseName()),
                    course.getId(),
                    "GRADE");
            } catch (Exception e) {
                log.warn("[成绩发布] 发送站内信失败 courseId={}", course.getId(), e);
            }

            // 邮件通道：异步批量发送，未配置 SMTP 时内部自动跳过。
            // 放在 userIds 非空的判断内，避免无接收人时做无谓查询
            try {
                mailNoticeService.sendBatch(
                    userIds,
                    "成绩已发布",
                    String.format("<p>《<b>%s</b>》的成绩已发布。</p>"
                            + "<p>可登录系统在「我的成绩」中查看，"
                            + "如对成绩有疑问请联系任课教师。</p>",
                        course.getCourseName()));
            } catch (Exception e) {
                log.warn("[成绩发布] 发送邮件失败 courseId={}", course.getId(), e);
            }
        }

        // 微信订阅消息仍按人逐条推送（受「一次授权只能发一条」限制，无法批量）
        for (Long studentId : studentIds) {
            try {
                subscribeService.pushToUser(studentId,
                    MessageSubscribeService.SCENE_GRADE_PUBLISH,
                    Map.of(
                        "thing1", Map.of("value", course.getCourseName()),
                        "thing2", Map.of("value", "成绩已发布")));
            } catch (Exception e) {
                // 推送失败不影响主流程，仅记录
                log.warn("[成绩发布] 推送订阅消息失败 studentId={}", studentId, e);
            }
        }
    }

    /**
     * 撤回成绩发布（已发布 → 草稿）。
     *
     * <p><b>撤回流程</b>：</p>
     * <ol>
     *   <li>查询课程并做教师权限校验；</li>
     *   <li>取该课程已发布状态的成绩记录，为空则提示暂无已发布成绩；</li>
     *   <li>批量改回草稿（{@code status = 0}）并清空 {@code publishTime}——
     *       清空操作必须用 {@code LambdaUpdateWrapper.set(..., null)}，
     *       因为 MyBatis-Plus 的 {@code updateById} 会忽略值为 {@code null} 的字段；</li>
     *   <li>同时将对应选课记录 {@code status} 由 2（已修完）改回 1（已选课），
     *       否则学生会保留「已修完」状态、继续持有教学评价的参评资格，
     *       与成绩尚未发布的事实相矛盾。</li>
     * </ol>
     *
     * @param courseId   课程ID
     * @param studentIds 指定撤回的学生ID列表；为空则撤回整门课
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void revokeGrades(Long courseId, List<Long> studentIds) {
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        checkGradeAccess(course);
        boolean scoped = studentIds != null && !studentIds.isEmpty();

        // 1. 取该课程已发布状态的成绩记录（指定学生时只取这些学生）
        List<CourseGrade> published = baseMapper.selectList(Wrappers.<CourseGrade>lambdaQuery()
            .eq(CourseGrade::getCourseId, courseId)
            .eq(CourseGrade::getStatus, Constants.GRADE_STATUS_PUBLISHED)
            .in(scoped, CourseGrade::getStudentId, studentIds));
        BusinessException.throwIf(published.isEmpty(), ResultCode.DATA_NOT_FOUND,
            "暂无已发布的成绩记录");

        // 2. 改回草稿，并清空 publishTime
        //    注意：updateById 会忽略 null 字段，必须用 LambdaUpdateWrapper.set(..., null)
        baseMapper.update(null, Wrappers.<CourseGrade>lambdaUpdate()
            .eq(CourseGrade::getCourseId, courseId)
            .eq(CourseGrade::getStatus, Constants.GRADE_STATUS_PUBLISHED)
            .in(scoped, CourseGrade::getStudentId, studentIds)
            .set(CourseGrade::getStatus, Constants.GRADE_STATUS_DRAFT)
            .set(CourseGrade::getPublishTime, null));

        // 3. 联动：选课记录 status 2（已修完）→ 1（已选课）
        //    否则学生会保留「已修完」状态、继续持有教学评价参评资格，
        //    与「成绩尚未发布」的事实相矛盾
        List<Long> selectionIds = published.stream()
            .map(CourseGrade::getSelectionId)
            .filter(Objects::nonNull)
            .toList();
        if (!selectionIds.isEmpty()) {
            selectionMapper.update(null, Wrappers.<CourseSelection>lambdaUpdate()
                .in(CourseSelection::getId, selectionIds)
                .set(CourseSelection::getStatus, Constants.SELECTION_SELECTED)
                // 成绩退回草稿后学生端不应再看到分数，同时解除「已录分不可退课」的锁定
                .set(CourseSelection::getScore, null));
        }

        // 4. 留痕：批量撤回同样是一次成绩状态变更，逐条写入更正记录
        //    否则「已发布 → 草稿」在审计里完全无痕，重新发布时 recordRepublishLogs
        //    也找不到上一次的撤回记录，无法生成「更正后重新发布」的闭环记录
        Long operatorId = SecurityUtils.getUserId();
        String operatorName = SecurityUtils.getRealName();
        for (CourseGrade grade : published) {
            GradeChangeLog changeLog = new GradeChangeLog();
            changeLog.setGradeId(grade.getId());
            changeLog.setSelectionId(grade.getSelectionId());
            changeLog.setStudentId(grade.getStudentId());
            changeLog.setCourseId(courseId);
            changeLog.setSemesterId(grade.getSemesterId());
            changeLog.setChangeType(Constants.GRADE_CHANGE_REVOKE);
            changeLog.setBeforeStatus(Constants.GRADE_STATUS_PUBLISHED);
            changeLog.setAfterStatus(Constants.GRADE_STATUS_DRAFT);
            changeLog.setBeforeUsualScore(grade.getUsualScore());
            changeLog.setBeforeExamScore(grade.getExamScore());
            changeLog.setBeforeTotalScore(grade.getTotalScore());
            changeLog.setReason("撤回成绩发布");
            changeLog.setOperatorId(operatorId);
            changeLog.setOperatorName(operatorName);
            changeLogMapper.insert(changeLog);
        }

        log.info("[成绩撤回] 成功 courseId={}, 撤回数={}", courseId, published.size());

    }

    /**
     * 单个学生的成绩更正（已发布 → 草稿，仅影响该生）。
     *
     * <p><b>与整门课撤回的区别</b>：整门课撤回是「这节课的成绩都作废重录」，
     * 而单生更正是「只有这个学生的分数有问题」。若用整门课撤回处理个别改分，
     * 其余学生在撤回窗口期会看到自己的成绩消失，且重新发布时会再次收到
     * 「成绩已发布」通知——这正是必须拆成两个动作的原因。</p>
     *
     * <p><b>刻意不回退 course_selection.status</b>：该生确实已修完课程，
     * 只是分数在更正。回退为「已选课」会让课程重新出现在课表、重新参与
     * 时间冲突检测，并使其失去教学评价参评资格。</p>
     *
     * <p><b>发布状态不变的部分</b>：其余学生仍保持已发布，页面会出现
     * 「部分发布」的混合状态。这是预期结果——教师改完该生分数后点
     * 「发布剩余 N 人」即可闭环，本次发布只会通知这一名学生。</p>
     *
     * @param courseId 课程ID
     * @param gradeId  成绩记录ID
     * @param reason   更正原因（必填，写入留痕）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void revokeStudentGrade(Long courseId, Long gradeId, String reason) {
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        checkGradeAccess(course);

        String trimmedReason = StrUtil.trim(reason);
        BusinessException.throwIf(StrUtil.isBlank(trimmedReason),
            ResultCode.GRADE_CHANGE_REASON_REQUIRED);

        CourseGrade grade = baseMapper.selectById(gradeId);
        // 同时校验课程归属：只凭 gradeId 就能改到他课成绩属于水平越权
        BusinessException.throwIf(grade == null
                || !Objects.equals(grade.getCourseId(), courseId),
            ResultCode.GRADE_NOT_FOUND);
        BusinessException.throwIf(!Constants.GRADE_STATUS_PUBLISHED.equals(grade.getStatus()),
            ResultCode.GRADE_NOT_PUBLISHED);

        // 1. 只把这一条改回草稿；清空 publishTime 必须用 LambdaUpdateWrapper.set(..., null)
        //    where 里再带一次 status：并发下若已被其他操作改走，影响行数为 0，
        //    此时不能继续写留痕，否则日志会记录一次未真正发生的更正
        int updated = baseMapper.update(null, Wrappers.<CourseGrade>lambdaUpdate()
            .eq(CourseGrade::getId, gradeId)
            .eq(CourseGrade::getStatus, Constants.GRADE_STATUS_PUBLISHED)
            .set(CourseGrade::getStatus, Constants.GRADE_STATUS_DRAFT)
            .set(CourseGrade::getPublishTime, null));
        BusinessException.throwIf(updated == 0, ResultCode.DATA_CONFLICT);

        // 1.1 只清空选课上的分数快照，保持「已修完」状态
        //     单生更正的语义是「分数改一改」，该生确实已修完：
        //     回退为「已选课」会让课程重新出现在课表、重新参与冲突检测，
        //     并使其失去教学评价参评资格（见方法注释）。
        if (grade.getSelectionId() != null) {
            selectionMapper.update(null, Wrappers.<CourseSelection>lambdaUpdate()
                .eq(CourseSelection::getId, grade.getSelectionId())
                .set(CourseSelection::getScore, null));
        }

        // 2. 留痕：改前分数取自更新前的快照，改后分数先留空，
        //    待教师改完并重新发布时由 recordRepublishLogs 补写
        GradeChangeLog changeLog = new GradeChangeLog();
        changeLog.setGradeId(grade.getId());
        changeLog.setSelectionId(grade.getSelectionId());
        changeLog.setStudentId(grade.getStudentId());
        changeLog.setCourseId(courseId);
        changeLog.setSemesterId(grade.getSemesterId());
        changeLog.setChangeType(Constants.GRADE_CHANGE_REVOKE);
        changeLog.setBeforeStatus(Constants.GRADE_STATUS_PUBLISHED);
        changeLog.setAfterStatus(Constants.GRADE_STATUS_DRAFT);
        changeLog.setBeforeUsualScore(grade.getUsualScore());
        changeLog.setBeforeExamScore(grade.getExamScore());
        changeLog.setBeforeTotalScore(grade.getTotalScore());
        changeLog.setReason(trimmedReason);
        changeLog.setOperatorId(SecurityUtils.getUserId());
        changeLog.setOperatorName(SecurityUtils.getRealName());
        changeLogMapper.insert(changeLog);

        // 3. 事务提交后通知该生，避免外部调用失败影响成绩状态
        notifyGradeCorrecting(course, grade.getStudentId(), trimmedReason);

        log.info("[成绩更正] 撤回单生成绩 courseId={}, gradeId={}, studentId={}, operator={}",
            courseId, gradeId, grade.getStudentId(), SecurityUtils.getRealName());
    }

    /**
     * 查询某门课的成绩更正记录，按时间倒序。
     *
     * <p>与成绩录入单同一套权限校验：管理员可查任意课程，教师只能查自己的课。</p>
     */
    @Override
    public PageResult<GradeChangeLogVO> listGradeChangeLogs(Long courseId, int pageNum, int pageSize,
                                                           String changeType, String startTime, String endTime) {
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        checkGradeAccess(course);
        IPage<GradeChangeLogVO> page = changeLogMapper.selectPageByCourse(
            new Page<>(pageNum, pageSize), courseId, changeType, startTime, endTime);
        return PageResult.of(page);
    }

    /**
     * 补写「更正后重新发布」的留痕。
     *
     * <p>只处理上一次变更类型为 REVOKE 的成绩：首次发布没有更正记录，
     * 整门课撤回后再发布也不属于「单生更正」，都不应产生 PUBLISH 日志。</p>
     *
     * @param drafts 本次发布的成绩记录（发布前的快照）
     */
    private void recordRepublishLogs(List<CourseGrade> drafts) {
        List<Long> gradeIds = drafts.stream()
            .map(CourseGrade::getId)
            .filter(Objects::nonNull)
            .toList();
        if (gradeIds.isEmpty()) {
            return;
        }
        List<GradeChangeLog> logs = changeLogMapper.selectList(Wrappers.<GradeChangeLog>lambdaQuery()
            .in(GradeChangeLog::getGradeId, gradeIds)
            .orderByAsc(GradeChangeLog::getId));
        if (logs.isEmpty()) {
            return;
        }
        // 升序遍历后按 gradeId 覆盖，留下的就是每条成绩的最后一次变更
        Map<Long, GradeChangeLog> lastByGrade = new LinkedHashMap<>();
        logs.forEach(item -> lastByGrade.put(item.getGradeId(), item));

        Map<Long, CourseGrade> gradeMap = drafts.stream()
            .filter(g -> g.getId() != null)
            .collect(Collectors.toMap(CourseGrade::getId, g -> g, (a, b) -> a));

        Long operatorId = SecurityUtils.getUserId();
        String operatorName = SecurityUtils.getRealName();
        for (Map.Entry<Long, GradeChangeLog> entry : lastByGrade.entrySet()) {
            if (!Constants.GRADE_CHANGE_REVOKE.equals(entry.getValue().getChangeType())) {
                continue;
            }
            CourseGrade grade = gradeMap.get(entry.getKey());
            if (grade == null) {
                continue;
            }
            GradeChangeLog publishLog = new GradeChangeLog();
            publishLog.setGradeId(grade.getId());
            publishLog.setSelectionId(grade.getSelectionId());
            publishLog.setStudentId(grade.getStudentId());
            publishLog.setCourseId(grade.getCourseId());
            publishLog.setSemesterId(grade.getSemesterId());
            publishLog.setChangeType(Constants.GRADE_CHANGE_PUBLISH);
            publishLog.setBeforeStatus(Constants.GRADE_STATUS_DRAFT);
            publishLog.setAfterStatus(Constants.GRADE_STATUS_PUBLISHED);
            publishLog.setBeforeUsualScore(grade.getUsualScore());
            publishLog.setAfterUsualScore(grade.getUsualScore());
            publishLog.setBeforeExamScore(grade.getExamScore());
            publishLog.setAfterExamScore(grade.getExamScore());
            publishLog.setBeforeTotalScore(grade.getTotalScore());
            publishLog.setAfterTotalScore(grade.getTotalScore());
            publishLog.setReason("更正后重新发布");
            publishLog.setOperatorId(operatorId);
            publishLog.setOperatorName(operatorName);
            changeLogMapper.insert(publishLog);
        }
    }

    /**
     * 单生更正后通知该学生。
     *
     * <p>与成绩发布一致，注册在事务提交后执行：站内信是外部依赖，
     * 若在事务内失败并触发回滚，会出现「通知已发、成绩未改」的不一致。</p>
     *
     * @param course    课程
     * @param studentId 学生表主键
     * @param reason    更正原因（告知学生当前状态，减少「我的成绩不见了」的误解）
     */
    private void notifyGradeCorrecting(Course course, Long studentId, String reason) {
        if (studentId == null) {
            return;
        }
        Runnable task = () -> {
            Student student = studentMapper.selectById(studentId);
            if (student == null || student.getUserId() == null) {
                return;
            }
            try {
                messageNoticeService.send(student.getUserId(), "GRADE", "成绩更正中",
                    String.format("《%s》的成绩正在更正（原因：%s），暂时无法查看，"
                        + "教师完成更正并重新发布后即可查看。", course.getCourseName(), reason),
                    course.getId(), "GRADE");
            } catch (Exception e) {
                log.warn("[成绩更正] 发送站内信失败 studentId={}", studentId, e);
            }
        };
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            task.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                task.run();
            }
        });
    }

    /**
     * 定位选课记录：优先用 selectionId，其次用 studentId + 本课程（限 status = 1）。
     *
     * <p>两者都取不到时返回 null，由调用方统一报「未找到对应的选课记录」。</p>
     */
    private CourseSelection locateSelection(GradeInputDTO.GradeItemDTO item, Long courseId) {
        CourseSelection selection;
        if (item.getSelectionId() != null) {
            // ⚠️ selectionId 由前端传入，仅凭它查出的记录可能属于别的课程。
            // 若不做归属校验，教师可用「自己课程的 courseId + 他课的 selectionId」
            // 通过 checkGradeAccess，进而覆盖他课已录入的成绩（水平越权）。
            selection = selectionMapper.selectById(item.getSelectionId());
        } else if (item.getStudentId() != null) {
            selection = selectionMapper.selectOne(Wrappers.<CourseSelection>lambdaQuery()
                .eq(CourseSelection::getStudentId, item.getStudentId())
                .eq(CourseSelection::getCourseId, courseId)
                .eq(CourseSelection::getStatus, Constants.SELECTION_SELECTED));
        } else {
            return null;
        }
        if (selection == null) {
            return null;
        }
        BusinessException.throwIf(!Objects.equals(selection.getCourseId(), courseId),
            ResultCode.NOT_COURSE_TEACHER);
        return selection;
    }

    /**
     * 校验成绩取值范围：允许 {@code null}（表示该项暂未录入），非 null 时须在 0-100。
     */
    private void checkScoreRange(Double score, String fieldName) {
        BusinessException.throwIf(score != null && (score < 0 || score > 100),
            ResultCode.GRADE_SCORE_ILLEGAL,
            String.format("%s %s", fieldName, ResultCode.GRADE_SCORE_ILLEGAL.getMessage()));
    }

    /**
     * Double → BigDecimal，四舍五入保留 1 位小数；入参为 null 时返回 null。
     *
     * <p>必须用 {@code BigDecimal.valueOf(double)} 而不是
     * {@code new BigDecimal(double)}：后者会把 0.1 变成
     * 0.1000000000000000055511151231257827，成绩计算出现尾巴。</p>
     *
     * <p>保留 null 语义：null 表示「该项尚未录入」，与 0 分是两回事——
     * 保留 null 才能让总评在单边缺失时按已有成绩折算，也能让发布前的
     * 完整性校验识别出「还有学生没录」。</p>
     */
    private BigDecimal toScore(Double score) {
        return score == null ? null
            : BigDecimal.valueOf(score).setScale(1, RoundingMode.HALF_UP);
    }

    /**
     * 计算总评成绩。
     *
     * <p>规则：平时 × 0.3 + 期末 × 0.7；单边缺失时按已有成绩折算
     * （仅平时 → 平时成绩；仅期末 → 期末成绩）；两边都缺失 → {@code null}。</p>
     */
    private BigDecimal calcTotalScore(BigDecimal usual, BigDecimal exam) {
        if (usual == null && exam == null) {
            return null;
        }
        if (usual == null) {
            return exam.setScale(1, RoundingMode.HALF_UP);
        }
        if (exam == null) {
            return usual.setScale(1, RoundingMode.HALF_UP);
        }
        return usual.multiply(new BigDecimal("0.3"))
            .add(exam.multiply(new BigDecimal("0.7")))
            .setScale(1, RoundingMode.HALF_UP);
    }

    /**
     * 绩点换算（4.0 制分段）。
     *
     * <p>分段表：90+ → 4.0，85 → 3.7，82 → 3.3，78 → 3.0，75 → 2.7，
     * 72 → 2.3，68 → 2.0，64 → 1.5，60 → 1.0，60 以下 → 0。</p>
     *
     * <p>用 if-else 链而不用 switch：这里是区间判断而非等值匹配，
     * 且顺序即优先级，从高到低依次命中，颠倒顺序会算错。</p>
     *
     * <p>总评为 null（未录完）时返回 null 而不是 0：0 绩点意味着「挂科」，
     * 与「还没算出来」是完全不同的语义，混用会把未完成的成绩统计成不及格。</p>
     *
     * @param total 总评成绩，可为 null
     * @return 绩点，总评为 null 时返回 null
     */
    private BigDecimal calcGradePoint(BigDecimal total) {
        if (total == null) {
            return null;
        }
        double score = total.doubleValue();
        double point;
        if (score >= 90) {
            point = 4.0;
        } else if (score >= 85) {
            point = 3.7;
        } else if (score >= 82) {
            point = 3.3;
        } else if (score >= 78) {
            point = 3.0;
        } else if (score >= 75) {
            point = 2.7;
        } else if (score >= 72) {
            point = 2.3;
        } else if (score >= 68) {
            point = 2.0;
        } else if (score >= 64) {
            point = 1.5;
        } else if (score >= 60) {
            point = 1.0;
        } else {
            point = 0.0;
        }
        return BigDecimal.valueOf(point).setScale(1, RoundingMode.HALF_UP);
    }

    /**
     * 分页查询成绩（管理端 / 教师端）。
     *
     * <p>四个条件全部「有值才生效」，可任意组合。分页参数经 {@code Pages} 归一化，
     * 保证返回体里的 {@code current/size} 是合法值。</p>
     *
     * <p>注意：本方法<b>不按当前登录人过滤</b>，权限需由调用方（Controller 的
     * {@code @PreAuthorize}）保证，仅管理员与教师可访问。</p>
     *
     * @param pageNum    页码
     * @param pageSize   每页条数
     * @param studentId  学生ID，为空不过滤
     * @param courseId   课程ID，为空不过滤
     * @param semesterId 学期ID，为空不过滤
     * @param status     成绩状态（0 草稿 / 1 已发布 / 2 已归档），为空不过滤
     */
    @Override
    public PageResult<CourseGrade> pageGrades(Long pageNum, Long pageSize, Long studentId,
                                              Long courseId, Long semesterId, Integer status) {
        IPage<CourseGrade> page = baseMapper.selectGradePage(
            new Page<>(Pages.pageNum(pageNum), Pages.pageSize(pageSize)), studentId, courseId, semesterId, status);
        return PageResult.of(page);
    }

    /**
     * 生成当前学生的成绩单（含学分与绩点统计）。
     *
     * <p>只统计<b>已发布</b>的成绩：草稿成绩随时可能被老师修改，
     * 让学生看到会造成「分数反复变化」的困惑，也可能被误解为最终结果。</p>
     *
     * <p>平均分按「有总评的课程」算术平均，平均绩点按<b>学分加权</b>：
     * 加权才能反映「高学分课程对 GPA 影响更大」这一事实，
     * 简单算术平均会让 1 学分和 4 学分的课等价。</p>
     *
     * <p>学生身份取自令牌，不接受前端传参，避免导出他人成绩单。</p>
     *
     * @param semesterId 学期ID，为空表示全部学期
     * @return 成绩单数据
     */
    @Override
    public GradeReportVO getStudentGradeReport(Long semesterId) {
        Long studentId = SecurityUtils.requireStudentId();

        // 仅统计已发布的成绩
        List<CourseGrade> grades = baseMapper.selectStudentGrades(studentId, semesterId, true);

        GradeReportVO vo = new GradeReportVO();
        vo.setSemesterName(grades.isEmpty() ? null : grades.get(0).getSemesterName());
        vo.setGrades(grades.stream().map(this::toReportItem).toList());

        BigDecimal totalCredit = BigDecimal.ZERO;
        BigDecimal earnedCredit = BigDecimal.ZERO;
        BigDecimal scoreSum = BigDecimal.ZERO;
        BigDecimal pointWeighted = BigDecimal.ZERO;
        BigDecimal pointCredit = BigDecimal.ZERO;
        int scoreCount = 0;

        for (CourseGrade grade : grades) {
            BigDecimal credit = grade.getCredit() == null ? BigDecimal.ZERO : grade.getCredit();
            totalCredit = totalCredit.add(credit);

            boolean pass = isPassed(grade);
            if (pass) {
                earnedCredit = earnedCredit.add(credit);
            }

            if (grade.getTotalScore() != null) {
                scoreSum = scoreSum.add(grade.getTotalScore());
                scoreCount++;
            }

            // 平均绩点按「绩点 × 学分」的加权方式计算，仅统计已修完且有成绩的课程
            if (grade.getGradePoint() != null) {
                pointWeighted = pointWeighted.add(grade.getGradePoint().multiply(credit));
                pointCredit = pointCredit.add(credit);
            }
        }

        vo.setTotalCredit(totalCredit.setScale(1, RoundingMode.HALF_UP));
        vo.setEarnedCredit(earnedCredit.setScale(1, RoundingMode.HALF_UP));
        vo.setAverageScore(scoreCount == 0
            ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
            : scoreSum.divide(BigDecimal.valueOf(scoreCount), 2, RoundingMode.HALF_UP));
        vo.setAverageGradePoint(pointCredit.compareTo(BigDecimal.ZERO) == 0
            ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
            : pointWeighted.divide(pointCredit, 2, RoundingMode.HALF_UP));

        return vo;
    }

    /**
     * 查询课程成绩录入单（含草稿，不分页）。
     *
     * <p>以选课记录为基准左连成绩：已选课但还没录成绩的学生也会出现在录入单里，
     * 否则这些学生无法被录入、发布时又会被「已选课学生缺少成绩」拦住，形成死结。</p>
     *
     * <p>成绩录入必须能看到全部学生，分页会让老师漏录；
     * 但无限制地查全表又有风险，因此用 {@link #MAX_GRADE_SHEET_SIZE} 封顶 1000 条。
     * 超过 1000 人的超大课程需要分批录入——这是刻意的取舍，
     * 因为一次性加载并渲染上万人同样会让浏览器卡死。</p>
     *
     * <p>教师身份校验在 {@code checkGradeAccess} 中完成，非本人课程直接拒绝。</p>
     *
     * @param courseId 课程ID
     * @return 成绩记录列表
     */
    @Override
    public List<CourseGrade> listCourseGradeSheet(Long courseId) {
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        checkGradeAccess(course);

        // 选课为主表：未录成绩的学生以空成绩、草稿状态返回，供教师补录
        return baseMapper.selectGradeSheetByCourse(courseId, MAX_GRADE_SHEET_SIZE);
    }

    /**
     * {@inheritDoc}
     *
     * <p>实现要点：</p>
     * <ul>
     *   <li>复用 {@code CourseGradeMapper#selectGpaTrend}，SQL 层完成分组聚合，
     *       不在内存里二次遍历（避免把全部成绩加载到 JVM）</li>
     *   <li>「最高绩点学期」在 Java 侧计算：SQL 已按学期升序返回，
     *       一次遍历即可，无需再排一次序</li>
     *   <li>绩点为 null 的学期（如该学期只有 0 学分课程）在比较时跳过</li>
     * </ul>
     */
    @Override
    public GpaTrendVO getGpaTrend() {
        Long studentId = SecurityUtils.requireStudentId();

        GpaTrendVO vo = new GpaTrendVO();
        List<GpaTrendVO.TrendPoint> points = baseMapper.selectGpaTrend(studentId);
        vo.setPoints(points);
        vo.setSemesterCount(points.size());

        // 找最高绩点的学期（并列时取时间上较早的一个，符合「首次达到最好水平」的直觉）
        BigDecimal best = null;
        for (GpaTrendVO.TrendPoint p : points) {
            if (p.getGradePoint() != null
                    && (best == null || p.getGradePoint().compareTo(best) > 0)) {
                best = p.getGradePoint();
                vo.setBestSemester(p.getSemesterName());
                vo.setBestPoint(best);
            }
        }

        log.debug("[GPA趋势] studentId={}, 学期数={}, 最高绩点={}", studentId, points.size(), best);
        return vo;
    }

    /**
     * 成绩录入单一次加载的最大条数
     */
    private static final long MAX_GRADE_SHEET_SIZE = 1000L;

    /**
     * 校验当前用户是否有权操作指定课程的成绩。
     *
     * <p>管理员不受限；教师仅能操作自己授课的课程。</p>
     *
     * @param course 课程实体
     */
    private void checkGradeAccess(Course course) {
        LoginUser loginUser = SecurityUtils.getLoginUser();
        if (loginUser.isAdmin()) {
            return;
        }
        // 用 NOT_COURSE_TEACHER(4004) 而非 ROLE_NOT_ALLOWED(2007)：
        // 4004 的语义正是「您不是该课程的授课教师」，与前端约定一致；
        // 2007 表示「角色本身无权做这类操作」，用于此处会让前端难以区分
        // 「角色不对」与「不是这门课的教师」两种情况。
        // teacherId 为 null 时 Objects.equals(null, null) 会返回 true，
        // 因此必须显式排除未关联教师档案的账号
        BusinessException.throwIf(!loginUser.isTeacher()
                || loginUser.getTeacherId() == null
                || !Objects.equals(course.getTeacherId(), loginUser.getTeacherId()),
            ResultCode.NOT_COURSE_TEACHER);
    }

    /**
     * 将成绩实体转换为成绩单条目。
     *
     * <p>「是否及格」用 {@link #isPassed} 统一判定而不是各处直接比 60 分：
     * 及格线一旦调整（如某些课程 50 分及格），只需要改一处。</p>
     *
     * @param grade 成绩实体
     * @return 成绩单条目
     */
    private GradeReportVO.CourseGrade toReportItem(CourseGrade grade) {
        GradeReportVO.CourseGrade item = new GradeReportVO.CourseGrade();
        item.setCourseCode(grade.getCourseCode());
        item.setCourseName(grade.getCourseName());
        item.setCredit(grade.getCredit());
        item.setUsualScore(grade.getUsualScore());
        item.setExamScore(grade.getExamScore());
        item.setTotalScore(grade.getTotalScore());
        item.setGradePoint(grade.getGradePoint());
        item.setPass(isPassed(grade));
        return item;
    }

    /**
     * 判断成绩是否及格。
     *
     * <p>优先依据 {@code isPass} 字段，缺失时按总评成绩是否达到 60 分推断。</p>
     */
    private boolean isPassed(CourseGrade grade) {
        if (grade.getIsPass() != null) {
            return grade.getIsPass() == 1;
        }
        return grade.getTotalScore() != null
            && grade.getTotalScore().compareTo(PASS_SCORE) >= 0;
    }


}
