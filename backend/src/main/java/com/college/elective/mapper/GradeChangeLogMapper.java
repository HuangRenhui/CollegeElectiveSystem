package com.college.elective.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.college.elective.entity.GradeChangeLog;
import com.college.elective.vo.GradeChangeLogVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/**
 * 成绩更正记录 Mapper。
 */
@Mapper
public interface GradeChangeLogMapper extends BaseMapper<GradeChangeLog> {

    /**
     * 分页查询某门课的更正记录（含学号、姓名），按时间倒序。
     *
     * <p>在 SQL 里关联学生与用户表，避免 Service 层对每条记录再查一次；
     * 学生档案被逻辑删除时仍要能显示历史记录，故用 LEFT JOIN。</p>
     *
     * @param page       分页参数
     * @param courseId   课程ID
     * @param changeType 变更类型（REVOKE / PUBLISH），为空不过滤
     * @param startTime  起始时间（含），为空不过滤
     * @param endTime    结束时间（含），为空不过滤
     * @return 分页的更正记录
     */
    IPage<GradeChangeLogVO> selectPageByCourse(IPage<GradeChangeLogVO> page,
                                               @Param("courseId") Long courseId,
                                               @Param("changeType") String changeType,
                                               @Param("startTime") String startTime,
                                               @Param("endTime") String endTime);
}
