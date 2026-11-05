package com.college.elective.task;

import com.college.elective.event.SemesterLotteryEvent;
import com.college.elective.service.LotteryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.concurrent.ScheduledFuture;

/**
 * 抽签自动推进调度器。
 *
 * <p>不做轮询：只在<b>启动</b>与<b>填报时间线变更</b>（开启/重新开放填报、切换执行方式、
 * 回滚）时计算下一次截止时刻，为它排一个一次性任务；任务跑完自动排下一个截止点，
 * 没有待办就彻底取消排期。</p>
 *
 * <p>学生端查询只读，不触发抽签；管理端查询仅作兜底。多实例部署时同一学期
 * 由 Redis 锁保证只执行一次。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LotteryAutoAdvanceJob {

    private final LotteryService lotteryService;
    private final TaskScheduler taskScheduler;

    /** 当前已排期的一次性任务；重排时直接替换，保证同一时刻只有一个 */
    private ScheduledFuture<?> scheduled;

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        refresh();
    }

    /**
     * 事务提交后再重排：开启填报的 update 未提交前读到的还是旧截止时间。
     * {@code fallbackExecution = true} 兼顾非事务调用场景。
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onTimelineChanged(SemesterLotteryEvent event) {
        refresh();
    }

    /**
     * 按最近的下一次截止时刻重排；无待办则停止排期，不做空转。
     */
    public synchronized void refresh() {
        if (scheduled != null) {
            scheduled.cancel(false);
            scheduled = null;
        }
        LocalDateTime next = lotteryService.nextAutoAdvanceTime();
        if (next == null) {
            log.info("[抽签] 暂无待推进的填报轮次，自动推进不排期");
            return;
        }
        // 多等 1 秒：避免「到期时刻 == 当前时刻」的边界判断失败
        LocalDateTime fireAt = next.plusSeconds(1);
        Instant at = fireAt.atZone(ZoneId.systemDefault()).toInstant();
        scheduled = taskScheduler.schedule(this::fire, at);
        log.info("[抽签] 下一次自动推进已排期：{}", fireAt);
    }

    private void fire() {
        try {
            int advanced = lotteryService.autoAdvanceByScheduler();
            if (advanced > 0) {
                log.info("[抽签] 定时自动推进完成，本次推进 {} 个学期", advanced);
            }
        } catch (Exception ex) {
            log.warn("[抽签] 定时自动推进任务异常", ex);
        } finally {
            // 跑完立刻计算下一个截止点；没有待办就停表
            refresh();
        }
    }
}
