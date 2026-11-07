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
}
