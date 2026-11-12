import request from '@/utils/request'

// ============================ 课程管理 ============================

export function pageCourses(params) {
  return request({ url: '/admin/courses', method: 'get', params })
}

export function getCourseDetail(id) {
  return request({ url: `/admin/courses/${id}`, method: 'get' })
}

export function createCourse(data) {
  return request({ url: '/admin/courses', method: 'post', data })
}

export function updateCourse(data) {
  return request({ url: '/admin/courses', method: 'put', data })
}

export function deleteCourse(id) {
  return request({ url: `/admin/courses/${id}`, method: 'delete' })
}

export function updateCourseStatus(id, status) {
  return request({ url: `/admin/courses/${id}/status/${status}`, method: 'put' })
}

export function preloadCourseCache(semesterId) {
  return request({ url: '/admin/courses/cache/preload', method: 'post', params: { semesterId } })
}

export function syncSelectionCount() {
  return request({ url: '/admin/courses/selection/sync', method: 'post' })
}

export function getStatistics(params) {
  return request({ url: '/admin/courses/statistics', method: 'get', params })
}

// ============================ 学生管理 ============================

export function pageStudents(params) {
  return request({ url: '/admin/students', method: 'get', params })
}

export function getStudentDetail(id) {
  return request({ url: `/admin/students/${id}`, method: 'get' })
}

export function createStudent(data) {
  return request({ url: '/admin/students', method: 'post', data })
}

export function updateStudent(data) {
  return request({ url: '/admin/students', method: 'put', data })
}

export function deleteStudent(id) {
  return request({ url: `/admin/students/${id}`, method: 'delete' })
}

export function updateStudentStatus(id, status) {
  return request({ url: `/admin/students/${id}/status/${status}`, method: 'put' })
}

// ============================ 教师管理 ============================

export function pageTeachers(params) {
  return request({ url: '/admin/teachers', method: 'get', params })
}

export function listTeacherOptions(params) {
  return request({ url: '/admin/teachers/options', method: 'get', params })
}

export function getTeacherDetail(id) {
  return request({ url: `/admin/teachers/${id}`, method: 'get' })
}

export function createTeacher(data) {
  return request({ url: '/admin/teachers', method: 'post', data })
}

export function updateTeacher(data) {
  return request({ url: '/admin/teachers', method: 'put', data })
}

export function deleteTeacher(id) {
  return request({ url: `/admin/teachers/${id}`, method: 'delete' })
}

export function updateTeacherStatus(id, status) {
  return request({ url: `/admin/teachers/${id}/status/${status}`, method: 'put' })
}

// ============================ 院系 / 专业 / 教室 ============================

export function listDepartments(params) {
  return request({ url: '/admin/departments', method: 'get', params })
}

export function saveDepartment(data) {
  return request({ url: '/admin/departments', method: 'post', data })
}

export function deleteDepartment(id) {
  return request({ url: `/admin/departments/${id}`, method: 'delete' })
}

export function listMajors(params) {
  return request({ url: '/admin/majors', method: 'get', params })
}

export function saveMajor(data) {
  return request({ url: '/admin/majors', method: 'post', data })
}

export function deleteMajor(id) {
  return request({ url: `/admin/majors/${id}`, method: 'delete' })
}

export function listClassrooms(params) {
  return request({ url: '/admin/classrooms', method: 'get', params })
}

export function saveClassroom(data) {
  return request({ url: '/admin/classrooms', method: 'post', data })
}

export function deleteClassroom(id) {
  return request({ url: `/admin/classrooms/${id}`, method: 'delete' })
}

// ============================ 学期管理 ============================

export function pageSemesters(params) {
  return request({ url: '/admin/semesters', method: 'get', params })
}

export function listSemesterOptions() {
  return request({ url: '/admin/semesters/options', method: 'get' })
}

export function getCurrentSemester() {
  return request({ url: '/admin/semesters/current', method: 'get' })
}

export function saveSemester(data) {
  return request({ url: '/admin/semesters', method: 'post', data })
}

export function setCurrentSemester(id) {
  return request({ url: `/admin/semesters/${id}/current`, method: 'put' })
}

export function deleteSemester(id) {
  return request({ url: `/admin/semesters/${id}`, method: 'delete' })
}

// ============================ 公告管理 ============================

export function pageNotices(params) {
  return request({ url: '/admin/notices', method: 'get', params })
}

export function saveNotice(data) {
  return request({ url: '/admin/notices', method: 'post', data })
}

export function updateNoticeStatus(id, status) {
  return request({ url: `/admin/notices/${id}/status/${status}`, method: 'put' })
}

/** 置顶/取消置顶：1-置顶 0-取消；同一角色可见的置顶只保留一条 */
export function updateNoticeTop(id, topFlag) {
  return request({ url: `/admin/notices/${id}/top/${topFlag}`, method: 'put' })
}

export function deleteNotice(id) {
  return request({ url: `/admin/notices/${id}`, method: 'delete' })
}

// ============================ 系统管理 ============================

export function pageLogs(params) {
  return request({ url: '/admin/system/logs', method: 'get', params })
}

export function cleanLogs(days = 90) {
  return request({ url: '/admin/system/logs', method: 'delete', params: { days } })
}

/** 操作日志中出现过的业务模块（筛选下拉用） */
export function listLogModules() {
  return request({ url: '/admin/system/logs/modules', method: 'get' })
}

export function resetUserPassword(userId, newPassword = '123456') {
  return request({ url: `/admin/system/users/${userId}/password`, method: 'put', params: { newPassword } })
}

// ============================ 教务代选（管理员） ============================

/** 查询指定学生的选课记录（供代选弹窗展示与退选操作） */
export function listStudentSelections(studentId, params) {
  return request({ url: `/admin/students/${studentId}/selections`, method: 'get', params })
}

/** 查询指定学生的可选课程（后端已排除该生本学期已修课程），供代选弹窗列表 */
export function listAvailableCoursesForStudent(studentId, params) {
  return request({ url: `/admin/students/${studentId}/available-courses`, method: 'get', params })
}

/** 教务代选：为学生添加课程（selectType = 2） */
export function addSelectionForStudent(studentId, courseId, reason) {
  return request({
    url: `/admin/students/${studentId}/selections`,
    method: 'post',
    params: { courseId, reason }
  })
}

/** 教务代退选：撤销学生的选课记录（已录入成绩的不可退） */
export function removeSelectionForStudent(studentId, courseId, reason) {
  return request({
    url: `/admin/students/${studentId}/selections/${courseId}`,
    method: 'delete',
    params: { reason }
  })
}

// ============================ 评价管理（管理员） ============================

/** 分页查询课程评价（支持学期 / 课程 / 状态筛选） */
export function pageReviews(params) {
  return request({ url: '/admin/reviews', method: 'get', params })
}

/** 变更评价公开状态（1-已公开 3-已隐藏） */
export function updateReviewStatus(id, status, reason) {
  return request({
    url: `/admin/reviews/${id}/status/${status}`,
    method: 'put',
    params: { reason }
  })
}

/** 删除违规评价 */
export function deleteReview(id, reason) {
  return request({ url: `/admin/reviews/${id}`, method: 'delete', params: { reason } })
}

/** 全校课程评价统计（平均分排行、参评率、状态分布） */
export function getReviewStatistics(params) {
  return request({ url: '/admin/reviews/statistics', method: 'get', params })
}

export function switchSelection(state) {
  return request({ url: `/admin/system/selection-switch/${state}`, method: 'put' })
}

export function getSelectionSwitch() {
  return request({ url: '/admin/system/selection-switch', method: 'get' })
}

/**
 * 选课通道综合状态：Redis 开关 + 配置开关 + 当前学期状态 + 选课时间窗口。
 * 返回 { switchOn, configEnabled, semesterName, semesterStatus, inPeriod, open, closeReason }，
 * 用于与管理端、学生端的实际可选状态保持一致。
 */
export function getSelectionSwitchStatus() {
  return request({ url: '/admin/system/selection-switch/status', method: 'get' })
}

// ============================ 批量操作 ============================

/** 批量变更课程状态：0-下架 1-正常 2-已结课 */
export function batchCourseStatus(ids, status) {
  return request({ url: '/admin/courses/batch/status', method: 'post', data: ids, params: { status } })
}

export function batchDeleteCourses(ids) {
  return request({ url: '/admin/courses/batch/delete', method: 'post', data: ids })
}

export function batchStudentStatus(ids, status) {
  return request({ url: '/admin/students/batch/status', method: 'post', data: ids, params: { status } })
}

export function batchResetStudentPassword(ids) {
  return request({ url: '/admin/students/batch/reset-password', method: 'post', data: ids })
}

export function batchDeleteStudents(ids) {
  return request({ url: '/admin/students/batch/delete', method: 'post', data: ids })
}

export function batchTeacherStatus(ids, status) {
  return request({ url: '/admin/teachers/batch/status', method: 'post', data: ids, params: { status } })
}

export function batchResetTeacherPassword(ids) {
  return request({ url: '/admin/teachers/batch/reset-password', method: 'post', data: ids })
}

export function batchDeleteTeachers(ids) {
  return request({ url: '/admin/teachers/batch/delete', method: 'post', data: ids })
}

export function batchDeleteDepartments(ids) {
  return request({ url: '/admin/departments/batch/delete', method: 'post', data: ids })
}

export function batchDeleteMajors(ids) {
  return request({ url: '/admin/majors/batch/delete', method: 'post', data: ids })
}

export function batchDeleteClassrooms(ids) {
  return request({ url: '/admin/classrooms/batch/delete', method: 'post', data: ids })
}

/** 批量变更公告状态：0-草稿 1-发布 2-下架 */
export function batchNoticeStatus(ids, status) {
  return request({ url: '/admin/notices/batch/status', method: 'post', data: ids, params: { status } })
}

export function batchDeleteNotices(ids) {
  return request({ url: '/admin/notices/batch/delete', method: 'post', data: ids })
}

/** 批量变更评价状态：2-公开 3-隐藏；reason 必填 */
export function batchReviewStatus(ids, status, reason) {
  return request({ url: '/admin/reviews/batch/status', method: 'post', data: ids, params: { status, reason } })
}

export function batchDeleteReviews(ids, reason) {
  return request({ url: '/admin/reviews/batch/delete', method: 'post', data: ids, params: { reason } })
}

/** 一键公开：指定学期内所有未公开评价（含已隐藏）置为已公开；semesterId 为空表示全部学期 */
export function publishAllReviews(semesterId, reason) {
  return request({ url: '/admin/reviews/publish-all', method: 'post', params: { semesterId, reason } })
}

export function batchDeleteSemesters(ids) {
  return request({ url: '/admin/semesters/batch/delete', method: 'post', data: ids })
}

// ============================ Excel 导入 ============================

/** 下载导入模板（blob，配合 utils/download.js 使用） */
export function downloadImportTemplate(module) {
  return request({ url: `/admin/excel/template/${module}`, method: 'get', responseType: 'blob' })
}

/** 批量导入：module 为 course/student/teacher/department/major/classroom */
export function importExcel(module, file) {
  const formData = new FormData()
  formData.append('file', file)
  // 不手动设置 Content-Type：axios 检测到 FormData 时会交给浏览器补 boundary
  return request({ url: `/admin/excel/import/${module}`, method: 'post', data: formData, timeout: 60000 })
}

/**
 * 按模块导出数据。
 *
 * <p><b>范围优先级</b>：{@code ids} 非空时只导出这些记录；
 * 否则带上 {@code filters}（当前筛选条件），后端按条件导出；
 * 两者都为空才是全量导出。</p>
 *
 * <p>空值（空串 / null / undefined）一律不发送：后端把空串当作「无条件」，
 * 但显式传一个空的 {@code deptId=} 会让 Swagger 与日志都难以判断意图。</p>
 *
 * <p>数组拼成逗号串而不是让 axios 序列化成 {@code ids[]=1&ids[]=2}：
 * Spring 的 {@code @RequestParam List<Long>} 只认 {@code ids=1,2,3} 这种形式。</p>
 */
export function exportExcel(module, ids, filters = {}) {
  const params = {}
  Object.entries(filters || {}).forEach(([key, value]) => {
    if (value === null || value === undefined || String(value).trim() === '') return
    params[key] = value
  })
  if (ids && ids.length) {
    params.ids = ids.join(',')
  }
  return request({
    url: `/admin/excel/export/${module}`,
    method: 'get',
    params,
    responseType: 'blob',
    timeout: 120000
  })
}

// ============================ 登录失败锁定 ============================

/** 查询登录失败锁定清单（Redis 计数，含是否已达阈值） */
export function listLoginLocks() {
  return request({ url: '/admin/system/login-locks', method: 'get' })
}

/** 按账号解锁（清除该账号在所有来源 IP 下的失败计数） */
export function unlockLoginAccount(username) {
  return request({
    url: `/admin/system/login-locks/account/${encodeURIComponent(username)}`,
    method: 'delete'
  })
}

/** 按来源 IP 解锁 */
export function unlockLoginIp(ip) {
  return request({
    url: `/admin/system/login-locks/ip/${encodeURIComponent(ip)}`,
    method: 'delete'
  })
}

/** 清除全部登录失败计数 */
export function unlockAllLoginLocks() {
  return request({ url: '/admin/system/login-locks', method: 'delete' })
}
