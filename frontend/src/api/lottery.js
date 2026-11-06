import request from '@/utils/request'

// ============================ 学生端：志愿填报 + 抽签 ============================

/** 志愿填报课程列表（含名额、填报人数、热度分档、结构化排课与硬/软约束） */
export function listLotteryCourses(params) {
  return request({ url: '/student/lottery/courses', method: 'get', params, silent: true })
}

/** 我的志愿列表（含结构化排课，供本地判冲突） */
export function listMyWishes(params) {
  return request({ url: '/student/lottery/wishes', method: 'get', params, silent: true })
}

/** 批量提交志愿（整批覆盖 + 幂等 upsert） */
export function submitMyWishes(data) {
  return request({ url: '/student/lottery/wishes', method: 'post', data })
}

/** 删除单个志愿 */
export function deleteMyWish(courseId) {
  return request({ url: `/student/lottery/wishes/${courseId}`, method: 'delete' })
}

/**
 * 当前抽签阶段、截止时间与点数额度。
 *
 * <p>silent：学期未进入填报阶段时返回 3014，这属于「探测」而不是错误，
 * 不能让全局拦截器在每个页面弹一次提示。</p>
 */
export function getLotteryStatus() {
  return request({ url: '/student/lottery/status', method: 'get', silent: true })
}

/**
 * 我的抽签结果（同上，非抽签学期静默失败由页面自行兜底）。
 *
 * <p>semesterId 为空取当前学期；传 semesterId / roundNo 可回看往期志愿结果。</p>
 */
export function getMyLotteryResult(params) {
  return request({ url: '/student/lottery/result', method: 'get', params, silent: true })
}

/** 提交前批量资格复核 */
export function precheckWishes(data) {
  return request({ url: '/student/lottery/precheck', method: 'post', data })
}

/**
 * 填报热度。
 *
 * <p>courseIds 用逗号拼接：Spring 的 @RequestParam List<Long> 可以直接接收逗号分隔值，
 * 而 axios 默认的数组序列化（courseIds[]=1&courseIds[]=2）无法绑定到 List。</p>
 */
export function getLotteryHot(params = {}) {
  const { courseIds, ...rest } = params
  const query = { ...rest }
  if (Array.isArray(courseIds) && courseIds.length) {
    query.courseIds = courseIds.join(',')
  }
  return request({ url: '/student/lottery/hot', method: 'get', params: query, silent: true })
}

/** 抽签结果退选（R1 窗口内可用，R2 禁退） */
export function dropLotteryCourse(courseId) {
  return request({ url: `/student/lottery/drop/${courseId}`, method: 'post' })
}

// ============================ 管理端：抽签控制台 ============================

/** 开启 R1 志愿填报 */
export function openLotteryR1(semesterId, params) {
  return request({ url: `/admin/semesters/${semesterId}/lottery/open-r1`, method: 'put', params })
}

/** 切换执行方式：AUTO-填报截止后自动出结果（默认） MANUAL-管理员手动执行 */
export function updateLotteryDrawMode(semesterId, mode) {
  return request({ url: `/admin/semesters/${semesterId}/lottery/mode`, method: 'put', params: { mode } })
}

/** 管理端抽签状态（AUTO 模式下这次查询会触发「截止 → 抽签 → 公布」） */
export function getAdminLotteryStatus(semesterId) {
  return request({ url: `/admin/lottery/${semesterId}/status`, method: 'get', silent: true })
}

/** 截止填报 */
export function lockLottery(semesterId) {
  return request({ url: `/admin/semesters/${semesterId}/lottery/lock`, method: 'put' })
}

/**
 * 重新开放本轮填报（R1_LOCKED / R2_LOCKED → 对应 COLLECTING）。
 * 用于本轮零志愿，或截止后仍需补填/修改志愿；已抽签的轮次必须先回滚。
 */
export function reopenLottery(semesterId, params) {
  return request({ url: `/admin/semesters/${semesterId}/lottery/reopen`, method: 'put', params })
}

/**
 * 调整本轮填报截止时间（仅 R*_COLLECTING 可用，不改变阶段）。
 * 自动模式下后端会按新时间重新排期。
 */
export function updateLotteryWishEnd(semesterId, params) {
  return request({ url: `/admin/semesters/${semesterId}/lottery/wish-end`, method: 'put', params })
}

/** 执行抽签 */
export function drawLottery(semesterId) {
  return request({ url: `/admin/lottery/${semesterId}/draw`, method: 'post' })
}

/** 公布结果 */
export function publishLottery(semesterId) {
  return request({ url: `/admin/lottery/${semesterId}/publish`, method: 'post' })
}

/** 开启 R2 填报（同时关闭 R1 退选窗口） */
export function openLotteryR2(semesterId, params) {
  return request({ url: `/admin/semesters/${semesterId}/lottery/r2-open`, method: 'put', params })
}

/** 回滚本轮未公布的结果（必须填写原因，写入批次留档） */
export function revertLottery(semesterId, reason) {
  return request({ url: `/admin/lottery/${semesterId}/revert`, method: 'post', params: { reason } })
}

/** 结束本轮选课（R*_PUBLISHED → CLOSED，学期状态置为已结束） */
export function closeLottery(semesterId) {
  return request({ url: `/admin/lottery/${semesterId}/close`, method: 'post' })
}

/**
 * 恢复 R2 流程（CLOSED → R2_COLLECTING）。
 *
 * <p>用于 R1 公布后误点「结束本轮选课」的补救：R2 还没执行时，
 * 重新开启第二轮机填报。后端会校验最后一次执行的批次是否为 R1。</p>
 */
export function resumeLotteryR2(semesterId, params) {
  return request({ url: `/admin/lottery/${semesterId}/resume-r2`, method: 'post', params })
}

/**
 * 批次列表。
 *
 * <p>默认只返回当前有效批次；审计追溯时传 includeHistory=true。</p>
 */
export function listLotteryBatches(semesterId, params) {
  return request({ url: `/admin/lottery/${semesterId}/batches`, method: 'get', params })
}

/** 批次报告 */
export function getLotteryReport(batchId) {
  return request({ url: `/admin/lottery/batch/${batchId}/report`, method: 'get' })
}

/** 下载批次输入快照（抽签时冻结的课程/学生/志愿 JSON） */
export function getLotterySnapshot(batchId) {
  return request({
    url: `/admin/lottery/batch/${batchId}/snapshot`,
    method: 'get',
    responseType: 'blob'
  })
}
