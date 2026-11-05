package com.college.elective.event;

/**
 * 学期抽签时间线变更事件。
 *
 * <p>开启 / 重新开放填报、切换执行方式、回滚轮次后发布，
 * 通知调度器按新的截止时间重新排期；在事务提交后消费，
 * 避免读到尚未提交的旧时间。</p>
 *
 * @param semesterId 学期ID
 * @param reason     变更来源，仅用于日志定位
 */
public record SemesterLotteryEvent(Long semesterId, String reason) {
}
