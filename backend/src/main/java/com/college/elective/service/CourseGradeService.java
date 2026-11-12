package com.college.elective.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.college.elective.common.PageResult;
import com.college.elective.dto.GradeInputDTO;
import com.college.elective.entity.CourseGrade;
import com.college.elective.vo.GpaTrendVO;
import com.college.elective.vo.GradeChangeLogVO;
import com.college.elective.vo.GradeReportVO;

import java.util.List;

/**
 * 成绩服务。
 *
 * <p>本接口定义成绩管理的能力契约，关键业务规则如下：</p>
 *
 * <ul>
 *   <li><b>成绩构成</b>：总评成绩 = 平时成绩 × 30% + 期末成绩 × 70%；
 *       单边成绩缺失时按已有成绩折算。</li>
 *   <li><b>绩点换算</b>：4.0 制分段映射（90+ 为 4.0，60 以下为 0，区间内分档折算）。</li>
 *   <li><b>状态流转</b>：草稿(0) → 已发布(1) → 已归档(2)；已发布/已归档的成绩不可直接修改，
 *       需先撤回发布。</li>
 *   <li><b>发布约束</b>：存在未录入总评成绩的学生时禁止发布。</li>
 *   <li><b>数据联动</b>：发布后将 {@code course_selection.status} 置为 2（已修完），
 *       并回写成绩到 {@code course_selection.score}；整门课撤回时还原为 1（已选课）
 *       并清空分数，单生更正只清空分数、保留「已修完」。草稿阶段<b>不写</b> selection.score。</li>
 *   <li><b>权限校验</b>：教师仅能操作自己授课课程的成绩（管理员除外）。</li>
 * </ul>
 *
 * <p><b>注意</b>：发布联动 {@code course_selection.status = 2} 会同时影响
 * 教学评价的「参评资格」判定，修改联动逻辑时需一并考虑评价模块。</p>
 */
public interface CourseGradeService extends IService<CourseGrade> {

    /**
     * 教师批量录入成绩（保存为草稿）。
     *
     * <p>逐条校验成绩取值范围（0-100）；已发布或已归档的记录需拒绝修改。
     * 草稿阶段<b>不回写</b> {@code course_selection.score}，发布时才写入。</p>
     *
     * @param dto 成绩录入参数
     */
    void inputGrades(GradeInputDTO dto);

    /**
     * 发布课程成绩。
     *
     * <p>发布前需校验是否仍有学生未录入总评成绩；发布后同步更新选课记录状态。</p>
     *
     * @param courseId   课程ID
     * @param studentIds 指定发布的学生ID列表；为空则发布整门课的全部草稿
     */
    void publishGrades(Long courseId, List<Long> studentIds);

    /**
     * 撤回成绩发布（改回草稿状态）。
     *
     * <p><b>面向整门课</b>：用于「发布后发现有误，整门课退回重录」。
     * 若只想修改个别学生，请用 {@link #revokeStudentGrade(Long, Long, String)}，
     * 避免全班成绩在撤回窗口期集体消失。</p>
     *
     * @param courseId   课程ID
     * @param studentIds 指定撤回的学生ID列表；为空则撤回整门课
     */
    void revokeGrades(Long courseId, List<Long> studentIds);

    /**
     * 单个学生的成绩更正（已发布 → 草稿，仅影响该生）。
     *
     * <p><b>为什么不回退选课状态</b>：学生确实已修完这门课，只是成绩在更正。
     * 若把 {@code course_selection.status} 退回 1（已选课），该课程会重新出现在
     * 课表与时间冲突检测中，学生也会失去教学评价参评资格——为一个改分动作
     * 引发这些连锁并不合理。</p>
     *
     * <p>每次更正都会写入 {@code grade_change_log}，记录改前/改后分数与原因；
     * 教师修改完成后点「发布剩余」重新发布，同样会补一条 PUBLISH 记录。</p>
     *
     * @param courseId 课程ID
     * @param gradeId  成绩记录ID
     * @param reason   更正原因（必填，记入留痕）
     */
    void revokeStudentGrade(Long courseId, Long gradeId, String reason);

    /**
     * 分页查询某门课的成绩更正记录（按时间倒序），支持类型与时间范围筛选。
     *
     * @param courseId   课程ID
     * @param pageNum    页码
     * @param pageSize   每页条数
     * @param changeType 变更类型（REVOKE / PUBLISH），为空不过滤
     * @param startTime  起始时间（含），格式 yyyy-MM-dd HH:mm:ss，为空不过滤
     * @param endTime    结束时间（含），格式 yyyy-MM-dd HH:mm:ss，为空不过滤
     * @return 分页结果（含学号、姓名），无记录时返回空页
     */
    PageResult<GradeChangeLogVO> listGradeChangeLogs(Long courseId, int pageNum, int pageSize,
                                                     String changeType, String startTime, String endTime);

    /**
     * 分页查询成绩。
     *
     * @param pageNum    页码
     * @param pageSize   每页条数
     * @param studentId  学生ID（可选）
     * @param courseId   课程ID（可选）
     * @param semesterId 学期ID（可选）
     * @param status     成绩状态（可选）：0-草稿 1-已发布 2-已归档
     * @return 分页成绩记录
     */
    PageResult<CourseGrade> pageGrades(Long pageNum, Long pageSize, Long studentId,
                                       Long courseId, Long semesterId, Integer status);

    /**
     * 查询学生成绩单（含学分与绩点统计）。
     *
     * <p>统计项包括：总学分、已获学分、平均成绩、平均绩点（按学分加权）。</p>
     *
     * @param semesterId 学期ID（可选，为空则统计全部已发布成绩）
     * @return 成绩单
     */
    GradeReportVO getStudentGradeReport(Long semesterId);

    /**
     * 查询某门课程的待录入名单（选课学生 + 已有成绩）。
     *
     * @param courseId 课程ID
     * @return 成绩录入单明细
     */
    List<CourseGrade> listCourseGradeSheet(Long courseId);

    /**
     * 查询当前登录学生的 GPA 趋势（按学期聚合，时间升序）。
     *
     * <p>与 {@link #getStudentGradeReport(Long)} 的口径区别：</p>
     * <ul>
     *   <li>成绩单是<b>单学期或全部</b>的明细列表，用于展示每门课；</li>
     *   <li>GPA 趋势是<b>逐学期</b>的聚合序列，用于折线图展示学业走势。</li>
     * </ul>
     *
     * <p>二者都只统计已发布成绩（{@code status = 1}），且都按学分加权。</p>
     *
     * @return GPA 趋势（含各学期绩点、平均分、已得学分），无数据时 points 为空列表
     */
    GpaTrendVO getGpaTrend();
}
