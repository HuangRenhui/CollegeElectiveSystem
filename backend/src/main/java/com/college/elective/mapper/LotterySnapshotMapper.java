package com.college.elective.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.college.elective.entity.LotterySnapshot;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;

/**
 * 抽签输入快照 Mapper。
 */
@Mapper
public interface LotterySnapshotMapper extends BaseMapper<LotterySnapshot> {

    /**
     * 按保留期清理快照。
     *
     * <p>快照是复算证据，保留期应明显长于结果明细；具体天数由
     * {@code elective.lottery.snapshot-retention-days} 控制。</p>
     */
    @Delete("DELETE FROM lottery_batch_snapshot WHERE create_time < #{before}")
    int deleteBefore(@Param("before") LocalDateTime before);
}
