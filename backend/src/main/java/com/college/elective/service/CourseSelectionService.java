package com.college.elective.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.college.elective.common.PageResult;
import com.college.elective.dto.CourseQueryDTO;
import com.college.elective.entity.Course;
import com.college.elective.entity.CourseSelection;
import com.college.elective.vo.ConflictVO;
import com.college.elective.vo.QueueStatusVO;
import com.college.elective.vo.SelectionQuotaVO;
import com.college.elective.vo.SelectionResultVO;

import java.util.List;

/**
 * 选课服务。
 *
 * <p>本接口定义选课核心业务的能力契约，关键设计要点如下：</p>
 *
 * <ul>
 *   <li><b>并发控制</b>：通过 Redis + Lua 脚本原子化完成「查重 → 余量校验 → 扣减 → 写入已选集合」，
 *       防止高并发场景下超选。脚本位于 {@code resources/lua/select_course.lua} 与
 *       {@code resources/lua/drop_course.lua}，已在 {@code RedisConfig} 中注册为 Bean。</li>
 *   <li><b>时间冲突</b>：基于「星期 + 节次区间 + 周次区间 + 单双周」四维判定，
 *       排课数据通过 {@code CourseScheduleMapper} 获取。</li>
 *   <li><b>数据一致性</b>：Redis 为余量主数据，数据库 {@code course.selected_count} 为兜底；
 *落库失败需回滚 Redis 预占；定时任务 {@code SelectionSyncTask} 周期校正。</li>
 *   <li><b>幂等性</b>：Redis Set 去重 + {@code course_selection} 唯一索引双重保障。</li>
 *   <li><b>学生选课 vs 教务代选</b>：两者数据正确性校验一致，差异仅在于代选
 *       <b>跳过</b>选课开关与时间窗口（详见 {@code docs/架构设计.md} 5.2 节）。</li>
 * </ul>
 */
public interface CourseSelectionService extends IService<CourseSelection> {

    /**
     * 学生选课。
     *
     * <p>完整流程：校验选课开关与时间窗口 → 校验课程状态 → 校验学分上限 →
     * 时间冲突预检 → Redis 原子预占 → 落库 → 同步已选人数；任一步失败需回滚 Redis 预占。</p>
     *
     * @param courseId 课程ID
     * @return 选课结果，包含最新剩余容量
     */
    SelectionResultVO selectCourse(Long courseId);

    /**
     * 学生退课。
     *
     * <p>需校验：课程是否允许退选（{@code course.selectable}）、是否已选、是否已录入成绩。
     * 退课不删除记录，而是将 {@code status} 置为 0（已退选）并记录 {@code drop_time}，
     * 同时归还 Redis 余量。</p>
     *
     * @param courseId 课程ID
     * @return 退课结果，包含最新剩余容量
     */
    SelectionResultVO dropCourse(Long courseId);

    /**
     * 查询当前学生的选课列表。
     *
     * @param pageNum    页码
     * @param pageSize   每页条数
     * @param semesterId 学期ID（可选）
     * @param status     选课状态（可选）：0-已退选 1-已选课 2-已修完
     * @param courseType  课程类型（可选）：REQUIRED-必修 PUBLIC-公选 ELECTIVE-选修
     * @param teacherName 授课教师姓名（可选，模糊匹配）
     * @param action      操作筛选（可选）：DROP-可退课 PENDING_REVIEW-待评价 REVIEWED-已评价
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
     * @param keyword      姓名或学号模糊搜索（可选）
     * @param scoreEntered 成绩是否已录入（可选），true 只看已录入，false 只看未录入
     * @return 分页选课记录（仅当前在册学生，已退选不展示）
     */
    PageResult<CourseSelection> pageCourseStudents(Long courseId, Long pageNum,
                                                   Long pageSize, String keyword,
                                                   Boolean scoreEntered);

    /**
     * 查询课程全部有效选课学生（含学号/姓名/班级），供导出使用。
     *
     * <p>与 {@link #pageCourseStudents} 的区别：不分页。导出若走分页，
     * pageSize 会被统一收敛到上限，名单会被静默截断。</p>
     *
     * @param courseId 课程ID
     * @return 选课记录，按学号升序
     */
    List<CourseSelection> listCourseStudentsForExport(Long courseId);

    /**
     * 选课前的冲突预检，返回冲突明细，不产生任何副作用。
     *
     * @param courseId 课程ID
     * @return 冲突列表，无冲突时返回空集合
     */
    List<ConflictVO> checkConflict(Long courseId);

    /**
     * 预热课程缓存：将课程余量与已选学生集合写入 Redis。
     *
     * <p>建议在开放选课前由管理员手动触发，可显著降低首个请求的回源开销。</p>
     *
     * @param semesterId 学期ID（可选，为空则预热全部正常状态课程）
     */
    void preloadCourseCache(Long semesterId);

    /**
     * 将 Redis 中的选课结果同步为数据库真实值（定时兜底任务）。
     *
     * <p>用于校正 {@code course.selected_count} 与 Redis 余量的偏差。</p>
     */
    void syncSelectionCount();

    /**
     * 查询可选课程列表（学生视角，含实时余量与选课状态）。
     *
     * @param query     查询条件
     * @param studentId 学生ID，用于标记 {@code selected} 字段
     * @return 分页课程列表
     */
    PageResult<Course> pageAvailableCourses(CourseQueryDTO query, Long studentId);

    /**
     * 查询指定学生「尚未选修」的课程（管理端代选弹窗）。
     *
     * <p>与 {@link #pageAvailableCourses} 的差异只有一点：额外排除该生本学期已选课程，
     * 避免弹窗里列出必然撞「重复选课」校验的课。</p>
     *
     * @param query     查询条件
     * @param studentId 目标学生ID
     * @return 分页课程列表
     */
    PageResult<Course> pageStudentAvailableCourses(CourseQueryDTO query, Long studentId);

    /**
     * 选课排队取号（高峰期削峰）。
     *
     * <p>排队解决的是「峰值请求同时穿透到数据库」，
     * 与 Lua 脚本防超选是<b>两个不同层次的保护</b>，不可相互替代。</p>
     *
     * @param courseId 课程ID
     * @return 排队状态（排队号、当前叫号进度、预计等待秒数）
     */
    QueueStatusVO requestQueue(Long courseId);

    /**
     * 查询排队进度（供前端轮询）。
     *
     * <p>前端应以此接口返回的 {@code tokenValid} 与排队号关系
     * 为准决定何时发起选课，不要自行按等待时间猜测。</p>
     *
     * @param courseId 课程ID
     * @return 排队状态
     */
    QueueStatusVO queryQueueStatus(Long courseId);

    /**
     * 放弃排队（主动退出或选课成功后清理占位）。
     *
     * @param courseId 课程ID
     */
    void cancelQueue(Long courseId);

    /**
     * 用已发布成绩回填选课记录的总评（仅补空值）。
     *
     * <p>用于校正「成绩已发布、{@code course_selection.score} 为空」的历史数据，
     * 否则这些课程永远不会被计入已修学分。</p>
     *
     * @return 回填行数
     */
    int backfillSelectionScoreFromGrades();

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
     * @param selectType 选课方式（可选）：1-学生自选 2-教务代选
     * @param keyword    课程名称/编号关键字（可选）
     * @return 分页选课记录
     */
    PageResult<CourseSelection> pageStudentSelections(Long studentId, Long pageNum,
                                                      Long pageSize, Long semesterId, Integer status,
                                                      Integer selectType, String keyword);

    /**
     * 教务代选：为学生手工添加一门课程。
     *
     * <p>与 {@link #selectCourse} 的核心差异：代选绕过选课开关、学期状态与选课时间窗口
     * （这些约束面向学生自主选课），但保留课程状态、学分上限、时间冲突、
     * 容量与重复选课等全部数据正确性校验。</p>
     *
     * <p>写入的记录 {@code select_type = 2}，与正常选课区分，便于审计追溯。</p>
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

    /**
     * 查询当前登录学生本学期的选课学分额度。
     *
     * <p>返回「已选学分 + 生效上限」，供选课页展示剩余额度；
     * 上限优先取学生个人设置，未设置时取系统默认。</p>
     *
     * @return 学分额度信息
     */
    SelectionQuotaVO getMyQuota();
}
