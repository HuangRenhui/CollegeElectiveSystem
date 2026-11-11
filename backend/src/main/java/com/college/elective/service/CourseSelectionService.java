package com.college.elective.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.college.elective.common.PageResult;
import com.college.elective.dto.CourseQueryDTO;
import com.college.elective.entity.Course;
import com.college.elective.entity.CourseSelection;
import com.college.elective.vo.SelectionResultVO;

/**
 * 选课结果服务。
 *
 * <p>本接口负责名额分配<b>之后</b>的两件事：</p>
 * <ul>
 *   <li><b>结果维护</b>：退选（含抽签结果的禁退与窗口校验）、教务代选、代退选；</li>
 *   <li><b>结果查询</b>：我的选课、课程名单、可选课程浏览、已选人数重算。</li>
 * </ul>
 *
 * <p>名额分配由 {@code LotteryService} 完成，落库后同样写 {@code course_selection}；
 * 余量统一以数据库口径 {@code max_capacity - selected_count} 计算。</p>
 */
public interface CourseSelectionService extends IService<CourseSelection> {

    /**
     * 学生退选（抽签结果退选同样走这里）。
     *
     * <p>需校验：课程是否允许退选（{@code course.selectable}）、是否已选、是否已录入成绩，
     * 抽签记录还需通过「阶段 + 禁退 + R1 退选截止」三道闸门。
     * 退选不删除记录，而是将 {@code status} 置为 0（已退选）并记录 {@code drop_time}。</p>
     *
     * @param courseId 课程ID
     * @return 退选结果，包含最新剩余容量
     */
    SelectionResultVO dropCourse(Long courseId);

    /**
     * 查询当前学生的选课列表。
     *
     * @param pageNum    页码
     * @param pageSize   每页条数
     * @param semesterId 学期ID（可选）
     * @param status     选课状态（可选）：0-已退选 1-已选课 2-已修完
     * @param courseType 课程类型（可选）：REQUIRED/ELECTIVE/PUBLIC
     * @param teacherName 授课教师姓名（可选，模糊匹配）
     * @param action     操作筛选（可选）：DROP-可退课 PENDING_REVIEW-待评价 REVIEWED-已评价
     * @return 分页选课记录
     */
    PageResult<CourseSelection> pageMySelections(Long pageNum, Long pageSize,
                                                 Long semesterId, Integer status,
                                                 String courseType, String teacherName,
                                                 String action);

    /**
     * 查询指定课程的选课名单（教师/管理员）。
     *
     * @param courseId 课程ID
     * @param pageNum  页码
     * @param pageSize 每页条数
     * @param keyword  姓名或学号模糊搜索（可选）
     * @param status   选课状态（可选）：0-已退选 1-已选课 2-已修完
     * @param scoreEntered 成绩是否已录入（可选），true 只看已录入，false 只看未录入
     * @return 分页选课记录
     */
    PageResult<CourseSelection> pageCourseStudents(Long courseId, Long pageNum,
                                                   Long pageSize, String keyword,
                                                   Integer status, Boolean scoreEntered);

    /**
     * 重算课程已选人数（运维兜底）。
     *
     * <p>以 {@code course_selection} 中 {@code status = 1} 的记录数为准，
     * 校正 {@code course.selected_count} 的偏差。定时任务与管理员手动触发共用。</p>
     */
    void syncSelectionCount();

    /**
     * 查询可选课程列表（学生视角，含余量与已选状态）。
     *
     * <p>仅供浏览课程信息使用，<b>不提供直接选课</b>；
     * 名额通过志愿填报 + 抽签产生。</p>
     *
     * @param query     查询条件
     * @param studentId 学生ID，用于标记 {@code selected} 字段
     * @return 分页课程列表
     */
    PageResult<Course> pageAvailableCourses(CourseQueryDTO query, Long studentId);

    /**
     * 查询指定学生的选课记录（管理员视角）。
     *
     * <p>与学生侧的 {@link #pageMySelections} 不同，学生ID 由调用方显式传入，
     * 因此实现时必须校验调用者角色，防止越权查询他人选课数据。</p>
     *
     * @param studentId  目标学生ID
     * @param pageNum    页码
     * @param pageSize   每页条数
     * @param semesterId 学期ID（可选，不传则查询全部学期）
     * @param status     选课状态（可选）：0-已退选 1-已选课 2-已修完
     * @param selectType 选课方式（可选）：1-正常选课 2-管理员代选 3-抽签中签 4-调剂中签
     * @param keyword    课程名称或课程编号模糊搜索（可选）
     * @return 分页选课记录
     */
    PageResult<CourseSelection> pageStudentSelections(Long studentId, Long pageNum,
                                                      Long pageSize, Long semesterId, Integer status,
                                                      Integer selectType, String keyword);

    /**
     * 教务代选：为学生手工添加一门课程。
     *
     * <p>代选用于抽签结束后的补救场景（漏填志愿、退选误操作），
     * 因此<b>不校验抽签阶段</b>，但保留课程状态、学分上限、时间冲突、
     * 容量与重复选课等全部数据正确性校验。</p>
     *
     * <p>写入的记录 {@code select_type = 2}，与抽签中签（3）、调剂中签（4）区分，便于审计追溯。</p>
     *
     * @param studentId 目标学生ID
     * @param courseId  课程ID
     * @param reason    代选原因（不少于 2 个字符），随操作日志落库供审计
     * @return 代选结果，包含最新剩余容量
     */
    SelectionResultVO adminAddSelection(Long studentId, Long courseId, String reason);

    /**
     * 教务代退选：为学生手工退掉一门课程。
     *
     * <p>采用软删除（{@code status} 置为 0 并记录 {@code drop_time}）保留审计痕迹；
     * 已录入成绩的课程不可退选。</p>
     *
     * @param studentId 目标学生ID
     * @param courseId  课程ID
     * @param reason    代退选原因（不少于 2 个字符），随操作日志落库供审计
     * @return 代退选结果，包含最新剩余容量
     */
    SelectionResultVO adminRemoveSelection(Long studentId, Long courseId, String reason);
}
