package com.college.elective.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.college.elective.entity.CourseWish;
import com.college.elective.vo.CourseWishCountVO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;

/**
 * 选课志愿 Mapper。
 */
@Mapper
public interface CourseWishMapper extends BaseMapper<CourseWish> {

    /**
     * 查询志愿明细（联表课程与教师），用于学生端志愿列表与抽签快照。
     *
     * @param semesterId 学期ID
     * @param roundNo    轮次
     * @param studentId  学生ID，为 {@code null} 时查询全量（抽签快照使用）
     */
    List<CourseWish> selectWishDetails(@Param("semesterId") Long semesterId,
                                       @Param("roundNo") Integer roundNo,
                                       @Param("studentId") Long studentId);

    /**
     * 按课程统计填报人数（热度与最低开课人数过滤）。
     *
     * <p>数据源刻意选数据库而非 Redis Set：学生删志愿时若漏了 {@code SREM}，
     * Redis 会把候选人数算高，显式误导学生换志愿。十万级数据 + 索引下 GROUP BY 是毫秒级。</p>
     *
     * @param semesterId 学期ID
     * @param roundNo    轮次
     * @param courseIds  课程ID集合，为 {@code null} 或空时统计全量
     */
    List<CourseWishCountVO> countByCourse(@Param("semesterId") Long semesterId,
                                          @Param("roundNo") Integer roundNo,
                                          @Param("courseIds") Collection<Long> courseIds);

    /**
     * 物理删除一个志愿。
     *
     * <p><b>为什么不用逻辑删除</b>：唯一键
     * {@code (student_id, course_id, semester_id, round_no)} 不含 {@code deleted}，
     * 逻辑删除的旧行仍会占用索引，导致学生「删掉再填回同一门课」时插入直接抛
     * Duplicate entry。志愿在填报期只是草稿，中签后的意愿快照已由
     * {@code lottery_result} 承担，因此这里物理删除是安全的。</p>
     */
    int deletePhysically(@Param("studentId") Long studentId,
                         @Param("semesterId") Long semesterId,
                         @Param("roundNo") Integer roundNo,
                         @Param("courseId") Long courseId);
}
