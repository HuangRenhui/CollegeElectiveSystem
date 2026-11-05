package com.college.elective.service;

import com.college.elective.common.PageResult;
import com.college.elective.dto.CourseQueryDTO;
import com.college.elective.dto.LotteryPrecheckDTO;
import com.college.elective.dto.LotteryWishSubmitDTO;
import com.college.elective.entity.CourseWish;
import com.college.elective.entity.LotteryBatch;
import com.college.elective.entity.Semester;
import com.college.elective.vo.LotteryCourseVO;
import com.college.elective.vo.LotteryHotVO;
import com.college.elective.vo.LotteryPrecheckVO;
import com.college.elective.vo.LotteryResultVO;
import com.college.elective.vo.LotteryStatusVO;
import com.college.elective.vo.SelectionResultVO;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 志愿填报 + 抽签服务。
 *
 * <p>职责边界：</p>
 * <ul>
 *   <li><b>填报期</b>：只做幂等 upsert、热度统计与资格预校验，<b>无竞争写、无锁</b>；</li>
 *   <li><b>抽签</b>：离线批处理，读数据库快照 → 纯内存算法 → 事务内落库；</li>
 *   <li><b>结果</b>：中签结果写入现有 {@code course_selection}，
 *       课表/成绩/评价/教师名单因此零改造。</li>
 * </ul>
 *
 * <p>选课流程为「填报志愿 → 截止 → 抽签 → 公布」，状态全部由 {@code lottery_phase} 决定。</p>
 *
 * <p><b>执行方式</b>由 {@code semester.draw_mode} 控制：
 * {@code AUTO}（默认）在填报截止时刻后由<b>定时任务</b>完成「截止 → 抽签 → 公布」，
 * {@code MANUAL} 则全部由管理员手动点击。学生端查询只读，不触发任何推进；
 * 管理端查询仅作兜底。</p>
 */
public interface LotteryService {

    // ==================== 学生端 ====================

    /**
     * 志愿填报页的课程列表：静态名额 + 填报人数 + 硬/软约束。
     */
    PageResult<LotteryCourseVO> pageCourses(CourseQueryDTO query, Long studentId);

    /**
     * 我的志愿列表。
     *
     * @param roundNo 轮次，为 {@code null} 时取当前阶段轮次
     */
    List<CourseWish> listWishes(Long studentId, Integer roundNo);

    /**
     * 批量提交（整批覆盖 + 幂等 upsert），返回提交后的志愿列表。
     */
    List<CourseWish> submitWishes(LotteryWishSubmitDTO dto, Long studentId);

    /**
     * 删除单个志愿。
     */
    void deleteWish(Long courseId, Long studentId);

    /**
     * 当前阶段、截止时间与点数额度。
     */
    LotteryStatusVO status(Long studentId);

    /**
     * 我的抽签结果（含每个志愿的未中原因）。
     *
     * @param semesterId 学期ID，为空取当前学期；传入可回看往期
     * @param roundNo    轮次，为空时优先取学生有结果的最新一轮
     */
    LotteryResultVO myResult(Long studentId, Long semesterId, Integer roundNo);

    /**
     * 提交前批量资格复核。
     */
    LotteryPrecheckVO precheck(LotteryPrecheckDTO dto, Long studentId);

    /**
     * 填报热度（行内 + 聚合公告）。
     *
     * @param courseIds 只返回这些课程的明细，为空则只返回聚合统计
     */
    LotteryHotVO hot(Integer roundNo, List<Long> courseIds);

    /**
     * 抽签结果退选（R1 开放窗口内可用，R2 禁退）。
     */
    SelectionResultVO drop(Long courseId);

    // ==================== 管理端 ====================

    /**
     * 开启 R1 填报（切 R1_COLLECTING）。
     *
     * <p>若该学期已有生效批次（重新开启一轮），必须提供 {@code reason}，
     * 旧批次会被标记为 {@code SUPERSEDED} 并记录作废原因，不再静默覆盖。</p>
     */
    Semester openR1(Long semesterId, LocalDateTime wishStart, LocalDateTime wishEnd, String reason);

    /** 截止填报（切 R*_LOCKED） */
    Semester lock(Long semesterId);

    /**
     * 重新开放本轮填报（切回 R*_COLLECTING）。
     *
     * <p>用于两种场景：截止后发现本轮零志愿、以及截止后仍需补填或修改志愿。
     * 只允许从 {@code R1_LOCKED} / {@code R2_LOCKED} 回退——已抽签的轮次必须先回滚。</p>
     *
     * @param wishEnd 新的填报截止时间，为空时默认「当前 + 1 天」；不能早于当前时间
     */
    Semester reopen(Long semesterId, LocalDateTime wishEnd);

    /**
     * 调整本轮填报截止时间（不改变阶段）。
     *
     * <p>与 {@link #reopen} 的区别：reopen 是把「已截止待抽签」拉回填报中，
     * 本方法只针对正在填报中的轮次顺延/提前截止时间，开始时间保持不变。</p>
     *
     * @param wishEnd 新的截止时间，必须晚于当前时间与开始时间
     */
    Semester updateWishEnd(Long semesterId, LocalDateTime wishEnd);

    /** 执行抽签（切 R*_DRAWING 并落库） */
    LotteryBatch draw(Long semesterId);

    /** 公布结果（切 R*_PUBLISHED） */
    Semester publish(Long semesterId);

    /** 关闭 R1 退选窗口并开启 R2 填报（切 R2_COLLECTING） */
    Semester openR2(Long semesterId, LocalDateTime wishEnd);

    /**
     * 恢复 R2 流程（{@code CLOSED} → {@code R2_COLLECTING}）。
     *
     * <p>用于「R1 公布后误点结束本轮选课」的补救：此时 R2 还没执行，
     * 允许重新开启 R2 填报并继续抽签、公布。</p>
     *
     * <p>只有最后一次执行的批次是 R1 才能恢复；若最新批次已是 R2，
     * 说明两轮都已完成，应使用回滚而不是恢复，否则会覆盖已生效的最终结果。</p>
     */
    Semester resumeR2(Long semesterId, LocalDateTime wishEnd);

    /**
     * 回滚本轮未公布的结果。
     *
     * @param reason 回滚原因，必填且不少于 2 个字符，写入批次留档与操作日志
     */
    void revert(Long semesterId, String reason);

    /**
     * 结束本轮选课（切 {@code CLOSED}）。
     *
     * <p>只允许在结果已公布（{@code R*_PUBLISHED}）之后调用：R1 公布后结束表示「不办 R2」，
     * R2 公布后结束表示「本轮全部流程完成」。同时把学期 {@code status} 置为已结束。</p>
     */
    Semester close(Long semesterId);

    /**
     * 切换抽签执行方式。
     *
     * @param mode {@code AUTO} 或 {@code MANUAL}，其它值按 {@code AUTO} 处理
     */
    Semester updateDrawMode(Long semesterId, String mode);

    /**
     * 指定学期的抽签状态（管理端视角，无学生私有额度）。
     *
     * <p>查询时会顺带检查自动推进条件，因此管理端打开控制台即可看到最新阶段。</p>
     */
    LotteryStatusVO statusOfSemester(Long semesterId);

    /**
     * 定时任务入口：扫描所有 {@code AUTO} 模式的学期，
     * 把已到填报截止时间或停留在待开奖阶段的推进到公布。
     *
     * <p>学生端任何查询都不会调用本方法；管理端查询可作为兜底。
     * 多实例部署时同一学期由 Redis 锁保证只执行一次。</p>
     *
     * @return 本次实际发生阶段变化的学期数
     */
    int autoAdvanceByScheduler();

    /**
     * 计算下一次需要自动推进的时刻，供调度器精确排期。
     *
     * <p>没有待办时返回 {@code null}，调用方应停止排期而不是轮询：
     * 填报中的学期取 {@code wish_end_time}；已截止待开奖的学期立即执行。</p>
     *
     * @return 下一次执行时刻；无待办返回 null
     */
    LocalDateTime nextAutoAdvanceTime();

    /**
     * 学期下的批次列表（按执行时间倒序）。
     *
     * @param includeHistory {@code false} 时只返回当前有效批次；
     *                       {@code true} 时连同被覆盖/已回滚的历史批次一起返回
     */
    List<LotteryBatch> listBatches(Long semesterId, boolean includeHistory);

    /**
     * 读取某批次的抽签输入快照（解压后的 JSON）。
     *
     * @throws com.college.elective.common.BusinessException 批次或快照不存在时
     */
    byte[] snapshot(Long batchId);

    /** 批次报告 */
    com.college.elective.vo.LotteryReportVO report(Long batchId);
}
