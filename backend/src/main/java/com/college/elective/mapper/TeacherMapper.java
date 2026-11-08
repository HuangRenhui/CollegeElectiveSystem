package com.college.elective.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.college.elective.entity.Teacher;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 教师 Mapper。
 */
@Mapper
public interface TeacherMapper extends BaseMapper<Teacher> {

    /**
     * 分页查询教师（联表用户、院系）。
     */
    IPage<Teacher> selectTeacherPage(IPage<Teacher> page,
                                     @Param("keyword") String keyword,
                                     @Param("deptId") Long deptId,
                                     @Param("title") String title);

    /**
     * 导出用查询：联表取姓名/性别/手机/邮箱（这些字段不在 teacher 表，仅在 sys_user）。
     *
     * <p>与 {@code selectBatchIds} 的区别同 StudentMapper：后者导出的用户字段恒为空。</p>
     */
    List<Teacher> selectForExport(@Param("ids") List<Long> ids,
                                  @Param("keyword") String keyword,
                                  @Param("deptId") Long deptId,
                                  @Param("title") String title,
                                  @Param("limit") int limit);

    /**
     * 查询教师详情。
     */
    Teacher selectTeacherDetail(@Param("id") Long id);
}
