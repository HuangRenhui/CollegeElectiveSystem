import request from '@/utils/request'

/** 我的授课课程 */
export function listMyCourses(params) {
  return request({ url: '/teacher/courses', method: 'get', params })
}

/** 课程学生名单（分页） */
export function listCourseStudents(courseId, params) {
  return request({ url: `/teacher/courses/${courseId}/students`, method: 'get', params })
}

/** 课程选课记录列表 */
export function listCourseSelections(courseId) {
  return request({ url: `/teacher/courses/${courseId}/selections`, method: 'get' })
}

/** 成绩录入单（返回该课程全部学生的当前成绩状态） */
export function getGradeSheet(courseId) {
  return request({ url: `/teacher/courses/${courseId}/grade-sheet`, method: 'get' })
}

/**
 * 课程详情（教师端）。
 *
 * <p>成绩录入页的标题、课程编号与学分取自此接口；不能用学生端
 * {@code /student/courses/{id}}，教师角色会被拦成 403「没有操作权限」。</p>
 */
export function getTeacherCourse(courseId) {
  return request({ url: `/teacher/courses/${courseId}`, method: 'get' })
}

/** 导入成绩（解析导出的成绩单，只返回预览行，不落库） */
export function importCourseGrades(courseId, file) {
  const formData = new FormData()
  formData.append('file', file)
  // 不手动设置 Content-Type：axios 检测到 FormData 时会交给浏览器补 boundary
  return request({
    url: `/teacher/courses/${courseId}/grades/import`,
    method: 'post',
    data: formData,
    timeout: 60000
  })
}

/** 批量录入成绩 */
export function inputGrades(data) {
  return request({ url: '/teacher/grades/input', method: 'post', data })
}

/**
 * 发布课程成绩
 * @param {Array<number>} [studentIds] 指定学生；不传则发布整门课的全部草稿
 */
export function publishGrades(courseId, studentIds) {
  return request({
    url: `/teacher/courses/${courseId}/grades/publish`,
    method: 'post',
    params: studentIds?.length ? { studentIds: studentIds.join(',') } : undefined
  })
}

/** 撤回成绩发布，支持指定学生；不传则撤回整门课 */
export function revokeGrades(courseId, studentIds) {
  return request({
    url: `/teacher/courses/${courseId}/grades/revoke`,
    method: 'post',
    params: studentIds?.length ? { studentIds: studentIds.join(',') } : undefined
  })
}

/**
 * 单生成绩更正：只把指定学生的成绩撤回为草稿。
 *
 * <p>与整门课撤回的区别：其余学生的发布状态不变，改完只需重新发布该生。</p>
 */
export function revokeStudentGrade(courseId, gradeId, data) {
  return request({
    url: `/teacher/courses/${courseId}/grades/${gradeId}/revoke`,
    method: 'post',
    data
  })
}

/** 成绩更正记录（按时间倒序） */
export function listGradeChangeLogs(courseId, params) {
  return request({ url: `/teacher/courses/${courseId}/grade-change-logs`, method: 'get', params })
}

/** 教师课表 */
export function getMyTimetable(params) {
  return request({ url: '/teacher/timetable', method: 'get', params })
}

// ============================ Excel 导出 ============================

/** 导出课程成绩单（Excel，含草稿）。responseType 必须为 blob，否则文件损坏。 */
export function exportCourseGradeSheet(courseId, studentIds) {
  return request({
    url: `/teacher/courses/${courseId}/grade-sheet/export`,
    method: 'get',
    params: studentIds?.length ? { studentIds: studentIds.join(',') } : undefined,
    responseType: 'blob'
  })
}

/** 导出选课名单（Excel） */
export function exportCourseSelections(courseId) {
  return request({
    url: `/teacher/courses/${courseId}/selections/export`,
    method: 'get',
    responseType: 'blob'
  })
}

// ============================ 评价查看（只读） ============================

/** 本人授课课程的评价汇总列表 */
export function listMyReviewSummary(params) {
  return request({ url: '/teacher/reviews/summary', method: 'get', params })
}

/** 指定课程的评价汇总与公开评价明细 */
export function getCourseReviews(courseId) {
  return request({ url: `/teacher/courses/${courseId}/reviews`, method: 'get' })
}
