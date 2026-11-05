package com.college.elective.task;

import com.college.elective.config.ElectiveProperties;
import com.college.elective.mapper.LotteryResultMapper;
import com.college.elective.mapper.LotterySnapshotMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 抽签数据保留期清理。
 *
 * <p>生产环境不能无限保留每次抽签的逐志愿明细：一次两万人规模的抽签约产生
 * 十几万行 {@code lottery_result}，多轮多次重跑后会拖慢备份与查询。</p>
 *
 * <p>清理边界：</p>
 * <ul>
 *   <li><b>批次汇总</b>（seed、统计、状态、作废原因）<b>永久保留</b>，是审计主线；</li>
 *   <li><b>输入快照</b>按 {@code snapshot-retention-days} 保留，明显长于明细；</li>
 *   <li><b>结果明细</b>按 {@code result-retention-days} 清理，释放热表空间。</li>
 * </ul>
 *
 * <p>天数 {@code <= 0} 表示永久保留。任务默认每天 03:30 执行，
 * 避开选课与抽签高峰，可用 {@code elective.lottery.retention-cron} 调整。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LotteryRetentionJob {

    private final ElectiveProperties properties;
    private final LotteryResultMapper resultMapper;
    private final LotterySnapshotMapper snapshotMapper;

    @Scheduled(cron = "${elective.lottery.retention-cron:0 30 3 * * ?}")
    public void cleanExpiredData() {
        cleanResultDetails();
        cleanSnapshots();
    }

    private void cleanResultDetails() {
        int days = properties.getLottery().getResultRetentionDays();
        if (days <= 0) {
            log.debug("[抽签留档] 结果明细保留期为永久，跳过清理");
            return;
        }
        try {
            LocalDateTime before = LocalDateTime.now().minusDays(days);
            int deleted = resultMapper.deleteDetailsBefore(before);
            if (deleted > 0) {
                log.info("[抽签留档] 已清理 {} 天前的结果明细 {} 行（批次汇总仍保留）",
                    days, deleted);
            }
        } catch (Exception ex) {
            // 清理失败不影响主流程，下次任务继续重试
            log.warn("[抽签留档] 结果明细清理失败", ex);
        }
    }

    private void cleanSnapshots() {
        int days = properties.getLottery().getSnapshotRetentionDays();
        if (days <= 0) {
            log.debug("[抽签留档] 输入快照保留期为永久，跳过清理");
            return;
        }
        try {
            LocalDateTime before = LocalDateTime.now().minusDays(days);
            int deleted = snapshotMapper.deleteBefore(before);
            if (deleted > 0) {
                log.info("[抽签留档] 已清理 {} 天前的输入快照 {} 份", days, deleted);
            }
        } catch (Exception ex) {
            log.warn("[抽签留档] 输入快照清理失败", ex);
        }
    }
}
