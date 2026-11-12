package com.college.elective.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.college.elective.entity.Student;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 学生 Mapper。
 */
@Mapper
public interface StudentMapper extends BaseMapper<Student> {

    /**
     * 分页查询学生（联表用户、院系、专业）。
     */
    IPage<Student> selectStudentPage(IPage<Student> page,
                                     @Param("keyword") String keyword,
                                     @Param("deptId") Long deptId,
                                     @Param("majorId") Long majorId,
                                     @Param("gradeYear") Integer gradeYear);

    /**
     * 导出用查询：联表取姓名/性别/手机/邮箱（这些字段不在 student 表，仅在 sys_user）。
     *
     * <p>参数全为空时按上限导出全量；传 ids 时只导出指定记录。
     * 用独立的查询方法而不是 {@code selectBatchIds}，因为后者只映射本表字段，
     * 导出结果会出现「页面有值、Excel 为空」。</p>
     */
    List<Student> selectForExport(@Param("ids") List<Long> ids,
                                  @Param("keyword") String keyword,
                                  @Param("deptId") Long deptId,
                                  @Param("majorId") Long majorId,
                                  @Param("gradeYear") Integer gradeYear,
                                  @Param("limit") int limit);

    /**
     * 查询学生详情（含用户、院系、专业信息）。
     */
    Student selectStudentDetail(@Param("id") Long id);

    /**
     * 重算学生的已获总学分（已修完且及格）。
     *
     * <p>{@code student.total_credit} 的<b>唯一写入口</b>。由成绩发布 / 撤回链路调用，
     * 保证与 {@code course_selection} 的口径一致：{@code status = 2} 且 {@code score >= 60}。</p>
     *
     * <p>单条 SQL 批量重算，按 {@code student_id} 分组聚合，避免逐人回表。</p>
     *
     * @param studentIds 学生ID集合；传 {@code null} 表示全量重算（存量数据校正）
     * @return 影响行数
     */
    int refreshTotalCredit(@Param("studentIds") List<Long> studentIds);
}
