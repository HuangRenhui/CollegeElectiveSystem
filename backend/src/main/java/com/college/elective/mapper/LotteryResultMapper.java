package com.college.elective.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.college.elective.entity.LotteryResult;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 抽签结果明细 Mapper。
 */
@Mapper
public interface LotteryResultMapper extends BaseMapper<LotteryResult> {

    /**
     * 查询某批次下的结果明细（联表课程基础信息）。
     *
     * @param batchId   批次ID
     * @param studentId 学生ID，为 {@code null} 时查询整批
     */
    List<LotteryResult> selectDetails(@Param("batchId") Long batchId,
                                      @Param("studentId") Long studentId);

    /**
     * 查询学生某学期「有结果记录且已公布」的轮次。
     *
     * <p>结果页的轮次筛选只应列出真正能看的内容：某轮批次虽然跑过，
     * 但学生没填志愿时结果明细为空，列出来只会得到一个空表。</p>
     *
     * @param semesterId 学期ID
     * @param studentId  学生ID
     * @return 轮次升序
     */
    List<Integer> selectPublishedRounds(@Param("semesterId") Long semesterId,
                                        @Param("studentId") Long studentId);

    /**
     * 批量写入结果明细。
     *
     * <p>一条一条 insert 在 60 万志愿规模下会产生 60 万次往返，
     * 是抽签接口超时的头号原因；这里按 500 条一批合并写入。</p>
     */
    int insertBatch(@Param("list") List<LotteryResult> list);

    /**
     * 按批次结束时间清理过期结果明细（批次汇总与快照仍保留）。
     *
     * <p>不做逻辑删除：明细表没有 {@code deleted} 列，直接物理清理才能释放空间；
     * 保留期由 {@code elective.lottery.result-retention-days} 控制。</p>
     */
    @Delete("DELETE r FROM lottery_result r "
        + "JOIN lottery_batch b ON r.batch_id = b.id "
        + "WHERE b.end_time < #{before}")
    int deleteDetailsBefore(@Param("before") LocalDateTime before);
}
