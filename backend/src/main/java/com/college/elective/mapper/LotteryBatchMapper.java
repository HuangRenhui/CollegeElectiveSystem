package com.college.elective.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.college.elective.entity.LotteryBatch;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 抽签批次 Mapper。
 *
 * <p>批次<b>不再物理删除</b>：每次重跑/回滚只改 {@code status}，
 * 历史批次连同 {@code lottery_result} 明细永久留档，供事后复核与复算。</p>
 */
@Mapper
public interface LotteryBatchMapper extends BaseMapper<LotteryBatch> {

    /**
     * 取某学期某轮已存在的最大抽签次数。
     *
     * <p>调用方处于抽签单写者锁内，可直接 {@code +1} 作为本次批次号；
     * 唯一键 {@code (semester_id, round_no, attempt_no)} 负责兜底防重。</p>
     *
     * @return 最大次数，无批次时返回 0
     */
    @Select("SELECT COALESCE(MAX(attempt_no), 0) FROM lottery_batch "
        + "WHERE semester_id = #{semesterId} AND round_no = #{roundNo}")
    int selectMaxAttemptNo(@Param("semesterId") Long semesterId,
                           @Param("roundNo") Integer roundNo);
}
