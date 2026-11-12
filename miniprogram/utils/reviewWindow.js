/**
 * 评价窗口判断：与 Web 端 student/reviews.vue 的 isReviewOpen 保持一致。
 *
 * 未配置评价起止时间视为不限制（对应后端 Semester#inReviewPeriod）；
 * 后端在提交/修改时仍会二次校验，此处仅用于提前禁用入口。
 */

/** 该学期当前是否处于评价开放时间内 */
function isReviewOpen(semester) {
  if (!semester || !semester.reviewStartTime || !semester.reviewEndTime) return true
  // iOS 对 "YYYY-MM-DD HH:mm:ss" 解析不稳定，统一替换为斜杠格式
  const toTime = (value) => new Date(String(value).replace(/-/g, '/')).getTime()
  const now = Date.now()
  return now >= toTime(semester.reviewStartTime) && now <= toTime(semester.reviewEndTime)
}

/** 按学期名称反查评价窗口（评价接口只返回学期名称） */
function isReviewOpenByName(semesters, semesterName) {
  const semester = (semesters || []).find((item) => item.semesterName === semesterName)
  return isReviewOpen(semester)
}

module.exports = { isReviewOpen, isReviewOpenByName }
