package com.college.elective.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.college.elective.entity.GradeChangeLog;
import com.college.elective.vo.GradeChangeLogVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * 成绩更正记录 Mapper。
 */
@Mapper
public interface GradeChangeLogMapper extends BaseMapper<GradeChangeLog> {

    /**
     * 按课程查询更正记录（含学号、姓名），按时间倒序。
     *
     * <p>在 SQL 里关联学生与用户表，避免 Service 层对每条记录再查一次
     * （一页 200 条就是 400 次额外查询）。</p>
     *
     * @param courseId 课程ID
     * @param limit    返回条数上限
     * @return 更正记录列表
     */
    List<GradeChangeLogVO> selectByCourse(@Param("courseId") Long courseId,
                                          @Param("limit") int limit);
}
