package com.college.elective.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.college.elective.entity.CourseSelection;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;

/**
 * 选课记录 Mapper。
 */
@Mapper
public interface CourseSelectionMapper extends BaseMapper<CourseSelection> {

    /**
     * 分页查询学生选课记录（含课程、教师、排课信息）。
     *
     * <p>默认排序：可退课的记录在前，其后按课程类型（必修 → 公选 → 选修），
     * 同类型内按选课时间倒序。排序在 SQL 中完成，保证翻页后顺序稳定。</p>
     *
     * @param action 操作筛选：DROP-可退课 / PENDING_REVIEW-待评价 / REVIEWED-已评价，为空不过滤
     */
    IPage<CourseSelection> selectStudentSelections(IPage<CourseSelection> page,
                                                  @Param("studentId") Long studentId,
                                                  @Param("semesterId") Long semesterId,
                                                  @Param("status") Integer status,
                                                  @Param("selectType") Integer selectType,
                                                  @Param("keyword") String keyword,
                                                  @Param("courseType") String courseType,
                                                  @Param("teacherName") String teacherName,
                                                  @Param("action") String action);

    /**
     * 查询教师的课程选课名单。
     */
    IPage<CourseSelection> selectCourseStudents(IPage<CourseSelection> page,
                                                @Param("courseId") Long courseId,
                                                @Param("keyword") String keyword,
                                                @Param("scoreEntered") Boolean scoreEntered);

    /**
     * 查询课程的全部有效选课学生（联表，含学号/姓名/班级），供导出使用。
     *
     * <p>导出不能走分页接口：分页插件会把 pageSize 收敛到上限，
     * 名单会被静默截断；而纯单表查询又取不到 non-table 字段，
     * 导出文件里学号、姓名、班级会全为空。</p>
     *
     * @param courseId 课程ID
     * @return 选课记录，按学号升序
     */
    List<CourseSelection> selectCourseStudentList(@Param("courseId") Long courseId);

    /**
     * 查询指定学期学生已选课程的排课所需课程ID列表。
     */
    List<Long> selectSelectedCourseIds(@Param("studentId") Long studentId,
                                       @Param("semesterId") Long semesterId);

    /**
     * 统计学生已选学分合计。
     */
    BigDecimal sumSelectedCredit(@Param("studentId") Long studentId,
                                 @Param("semesterId") Long semesterId);

    /**
     * 查询某学期选课记录总数。
     */
    Long countBySemester(@Param("semesterId") Long semesterId);

    /**
     * 批量查询所选课程的有效选课学生（一次查出，供缓存预热使用）。
     *
     * <p>入参为空集合时由调用方保证不触发查询，避免生成 {@code IN ()} 非法 SQL。</p>
     *
     * @param courseIds 课程ID集合
     * @return 扁平的「课程ID + 学生ID」记录，由调用方在内存中按课程分组
     */
    List<CourseSelection> selectValidSelectionsByCourseIds(
        @Param("courseIds") Collection<Long> courseIds);

    /**
     * 按课程批量查询该生本学期的有效选课记录（status 1-已选课 2-已修完）。
     *
     * <p>用于「可选课程」列表给已选课程回填退选闸门，
     * 批量查出后在内存中按课程匹配，避免逐门课回表。</p>
     *
     * @param studentId  学生ID
     * @param semesterId 学期ID
     * @param courseIds  课程ID集合（调用方保证非空）
     * @return 选课记录（仅含闸门判定所需字段）
     */
    List<CourseSelection> selectStudentSelectionsByCourseIds(
        @Param("studentId") Long studentId,
        @Param("semesterId") Long semesterId,
        @Param("courseIds") Collection<Long> courseIds);

    /**
     * 用已发布成绩回填选课记录的总评（仅补空值）。
     *
     * <p><b>为什么需要</b>：{@code course_selection.score} 是「已修学分」与退课闸门的唯一依据。
     * 历史数据中存在「成绩已发布、selection.score 仍为空」的记录（早期发布只改 status、
     * 演示数据也直接写库），这些课永远不会被计入已修学分。此处按
     * {@code selection_id} 一对一补齐，仅填充空值，不覆盖已有成绩。</p>
     *
     * @return 回填行数
     */
    int backfillSelectionScoreFromGrades();
}
