package com.college.elective.service;

import com.college.elective.common.Constants;
import com.college.elective.common.RedisKeys;
import com.college.elective.config.ElectiveProperties;
import com.college.elective.entity.Semester;
import com.college.elective.vo.SelectionSwitchVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

/**
 * 选课通道开关服务。
 *
 * <p><b>统一判定口径</b>：学生能否提交选课，等于下面四个条件同时满足——</p>
 * <ol>
 *   <li>Redis 动态开关不是 {@code off}（键不存在按开启处理，避免运维漏配导致选课不可用）；</li>
 *   <li>配置开关 {@code elective.selection.enabled = true}；</li>
 *   <li>当前学期状态为 {@link Constants#SEMESTER_STATUS_SELECTING}；</li>
 *   <li>当前时间处于学期配置的选课时间窗口内。</li>
 * </ol>
 *
 * <p><b>为什么需要自动关闭</b>：Redis 开关是全局状态，不会随学期时间窗口自动失效。
 * 若学生选课结束后管理员忘了关闭，管理端会一直显示「已开启」，而学生端按时间窗口
 * 已经显示「通道关闭」，两边出现矛盾。因此本服务在应用启动时做一次检查，
 * 并在运行期每分钟复查一次：只要当前学期的选课结束时间已过，就把开关置为 {@code off}。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SelectionSwitchService {

    private static final String ON = "on";
    private static final String OFF = "off";

    private final StringRedisTemplate stringRedisTemplate;
    private final SemesterService semesterService;
    private final ElectiveProperties properties;

    /**
     * Redis 动态开关是否开启。
     *
     * <p>只有显式的 {@code off} 才算关闭，键不存在按开启处理——与历史行为保持一致，
     * 避免 Redis 被清空或首次部署时学生无法选课。</p>
     */
    public boolean isSwitchOn() {
        String state = stringRedisTemplate.opsForValue().get(RedisKeys.SELECTION_SWITCH);
        return !OFF.equalsIgnoreCase(state);
    }

    /**
     * 写入 Redis 动态开关。
     */
    public void switchTo(boolean on) {
        stringRedisTemplate.opsForValue().set(RedisKeys.SELECTION_SWITCH, on ? ON : OFF);
    }

    /**
     * 综合状态：把四个条件与实际能否选课一并返回，供管理端展示。
     */
    public SelectionSwitchVO getStatus() {
        boolean switchOn = isSwitchOn();
        boolean configEnabled = properties.getSelection().isEnabled();
        Semester semester = semesterService.getCurrentSemester();
        boolean selecting = semester != null
                && Constants.SEMESTER_STATUS_SELECTING.equals(semester.getStatus());
        boolean inPeriod = semester != null && semester.inSelectionPeriod();

        boolean open = switchOn && configEnabled && selecting && inPeriod;

        SelectionSwitchVO vo = new SelectionSwitchVO();
        vo.setSwitchOn(switchOn);
        vo.setConfigEnabled(configEnabled);
        vo.setSemesterName(semester == null ? null : semester.getSemesterName());
        vo.setSemesterStatus(semester == null ? null : semester.getStatus());
        vo.setInPeriod(inPeriod);
        vo.setOpen(open);
        vo.setCloseReason(open ? null
                : resolveReason(switchOn, configEnabled, semester, selecting, inPeriod));
        return vo;
    }

    /**
     * 关闭开关并返回是否发生了变更（幂等）。
     *
     * @return true 表示本次调用把开关从开启改成了关闭
     */
    public boolean closeIfPeriodEnded(String trigger) {
        try {
            Semester semester = semesterService.getCurrentSemester();
            if (semester == null || semester.getSelectEndTime() == null) {
                return false;
            }
            if (LocalDateTime.now().isBefore(semester.getSelectEndTime())) {
                return false;
            }
            if (!isSwitchOn()) {
                return false;
            }
            switchTo(false);
            log.info("[选课开关] {}：当前学期「{}」选课结束时间 {} 已过，已自动关闭抢课通道",
                    trigger, semester.getSemesterName(), semester.getSelectEndTime());
            return true;
        } catch (Exception e) {
            // 定时任务与启动钩子都不能因为一次读库/Redis 异常而影响主流程
            log.warn("[选课开关] {}执行失败，本轮跳过", trigger, e);
            return false;
        }
    }

    /**
     * 启动检查：应用就绪后立即对齐一次开关状态，
     * 避免服务停机期间选课窗口结束、重启后开关仍停在「开启」。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void checkOnStartup() {
        closeIfPeriodEnded("启动检查");
    }

    /**
     * 运行期复查：每分钟一次，选课结束时间一到即关闭开关，无需管理员手工操作。
     */
    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT30S")
    public void checkPeriodically() {
        closeIfPeriodEnded("定时检查");
    }

    /**
     * 生成不可选课的原因文案，顺序与校验顺序一致，便于管理员逐项排查。
     */
    private String resolveReason(boolean switchOn, boolean configEnabled, Semester semester,
                                 boolean selecting, boolean inPeriod) {
        if (!configEnabled) {
            return "服务端配置已禁用选课（elective.selection.enabled=false）";
        }
        if (semester == null) {
            return "尚未设置当前学期";
        }
        if (!switchOn) {
            return "抢课通道已关闭";
        }
        if (!selecting) {
            return "当前学期状态不是「选课中」";
        }
        if (!inPeriod) {
            if (semester.getSelectStartTime() == null || semester.getSelectEndTime() == null) {
                return "当前学期未配置选课时间";
            }
            return LocalDateTime.now().isBefore(semester.getSelectStartTime())
                    ? "选课尚未开始"
                    : "选课已结束";
        }
        return "当前不可选课";
    }
}
