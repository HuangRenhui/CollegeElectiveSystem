<template>
  <div class="page-container">
    <div class="search-bar">
      <el-select v-model="query.semesterId" placeholder="选择学期" clearable style="width: 220px" @change="handleFilterChange">
        <el-option v-for="s in semesters" :key="s.id" :label="s.semesterName" :value="s.id" />
      </el-select>
      <el-select v-model="query.status" placeholder="选课状态" clearable style="width: 150px" @change="handleFilterChange">
        <el-option v-for="item in SELECTION_STATUS_OPTIONS" :key="item.value" v-bind="item" />
      </el-select>
      <el-select v-model="query.courseType" placeholder="课程类型" clearable style="width: 140px" @change="handleFilterChange">
        <el-option v-for="item in COURSE_TYPE_OPTIONS" :key="item.value" v-bind="item" />
      </el-select>
      <el-input
        v-model="query.teacherName"
        placeholder="授课教师"
        clearable
        style="width: 140px"
        @input="handleTeacherInput"
        @keyup.enter="handleFilterChange"
        @clear="handleFilterChange"
      />
      <el-select v-model="query.action" placeholder="操作" clearable style="width: 130px" @change="handleFilterChange">
        <el-option label="可退课" value="DROP" />
        <el-option label="待评价" value="PENDING_REVIEW" />
        <el-option label="已评价" value="REVIEWED" />
      </el-select>
      <el-button @click="resetQuery">重置</el-button>
      <div class="search-bar__spacer"></div>
      <el-statistic title="当前筛选学分合计" :value="totalCredit" :precision="1" />
    </div>

    <el-card shadow="never">
      <el-table
        v-loading="loading"
        :data="list"
        stripe
        border
        scrollbar-always-on
        height="calc(100vh - 272px)"
      >
        <el-table-column type="index" label="#" width="56" />
        <el-table-column prop="courseCode" label="课程编号" width="110" />
        <el-table-column prop="courseName" label="课程名称" min-width="160" show-overflow-tooltip />
        <el-table-column label="学期" min-width="190" show-overflow-tooltip>
          <template #default="{ row }">{{ semesterText(row.semesterId) }}</template>
        </el-table-column>
        <el-table-column label="类型" width="90">
          <template #default="{ row }">
            <el-tag :type="courseTypeTag(row.courseType)" size="small">{{ courseTypeText(row.courseType) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="teacherName" label="授课教师" width="100" />
        <el-table-column prop="credit" label="学分" width="80" />
        <el-table-column prop="scheduleText" label="上课时间" min-width="180" show-overflow-tooltip />
        <el-table-column prop="selectTime" label="选课时间" width="165" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="selectionStatusTag(row.status)" size="small">
              {{ selectionStatusText(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="成绩" width="90">
          <template #default="{ row }">
            <span v-if="row.score !== null && row.score !== undefined" :style="{ color: scoreColor(row.score), fontWeight: 600 }">
              {{ row.score }}
            </span>
            <span v-else class="text-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="250" fixed="right">
          <template #default="{ row }">
            <!-- 可退选与否由后端按 dropCourse 的闸门计算（dropAllowed / dropBlockReason），
                 前端不再自行拼「status===1 就能退」的条件，避免与接口判定不一致 -->
            <el-tooltip
              v-if="row.status === 1 && row.dropAllowed === false"
              :content="row.dropBlockReason || '当前不可退课'"
              placement="top"
            >
              <span>
                <el-button link type="danger" disabled>退课</el-button>
              </span>
            </el-tooltip>
            <el-button
              v-else-if="row.status === 1"
              link
              type="danger"
              :loading="droppingId === row.courseId"
              @click="handleDrop(row)"
            >
              退课
            </el-button>
            <el-button
              v-if="row.status === 2 && !row.reviewed"
              link
              type="primary"
              @click="$router.push('/student/reviews')"
            >
              去评价
            </el-button>
            <el-button v-if="row.status === 2" link type="primary" @click="openReviews(row)">
              {{ row.reviewed ? '查看评价（已评价）' : '查看评价' }}
            </el-button>
            <span v-if="row.status === 0" class="text-muted">-</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="pagination-wrapper">
        <el-pagination
          v-model:current-page="query.pageNum"
          v-model:page-size="query.pageSize"
          :page-sizes="[10, 20, 50]"
          :total="total"
          layout="total, sizes, prev, pager, next, jumper"
          @size-change="loadData"
          @current-change="loadData"
        />
      </div>
    </el-card>

    <!--
      课程评价面板：与小程序段口径一致
      1) 汇总评分始终可见；
      2) 明细仅「已公开 + 该课程评教已结束」时可见；
      3) 所有评价姓名由后端统一置为「匿名同学」，前端不做二次脱敏。
    -->
    <el-dialog v-model="reviewDialog.visible" :title="reviewDialog.title" width="720px">
      <div v-loading="reviewDialog.loading" class="review-panel">
        <div v-if="reviewDialog.summary" class="review-summary">
          <div class="review-summary__main">
            <div class="review-summary__score">{{ formatScore(reviewDialog.summary.averageScore) }}</div>
            <div class="review-summary__meta">
              <div>{{ reviewDialog.summary.reviewCount || 0 }} 人评价</div>
              <div v-if="reviewDialog.summary.semesterName" class="text-muted">
                {{ reviewDialog.summary.semesterName }}
              </div>
            </div>
          </div>
          <div class="review-summary__dims">
            <span>教学内容 {{ formatScore(reviewDialog.summary.scoreContent) }}</span>
            <span>教学方法 {{ formatScore(reviewDialog.summary.scoreTeaching) }}</span>
            <span>教学态度 {{ formatScore(reviewDialog.summary.scoreAttitude) }}</span>
            <span>学习收获 {{ formatScore(reviewDialog.summary.scoreGain) }}</span>
          </div>
        </div>

        <el-alert
          v-if="reviewDialog.locked || reviewDialog.needReview"
          type="info"
          :closable="false"
          show-icon
          :title="reviewDialog.needReview
            ? '提交本课程的评价后，才能查看其他同学的评价'
            : '评教尚未结束，评价明细暂不可见，当前只展示汇总评分'"
        />
        <template v-else>
          <el-empty
            v-if="!reviewDialog.list.length && !reviewDialog.loading"
            description="暂无已公开的评价"
          />
          <div v-for="item in reviewDialog.list" :key="item.id" class="review-item">
            <div class="review-item__head">
              <span class="review-item__name">{{ item.studentName }}</span>
              <span class="review-item__score">{{ formatScore(item.averageScore) }} 分</span>
              <span class="review-item__time">{{ formatTime(item.submitTime) }}</span>
            </div>
            <div class="review-item__content">{{ item.content || '（未填写文字评价）' }}</div>
          </div>
          <div v-if="reviewDialog.total > reviewDialog.pageSize" class="review-pagination">
            <el-pagination
              v-model:current-page="reviewDialog.pageNum"
              :page-size="reviewDialog.pageSize"
              :total="reviewDialog.total"
              layout="prev, pager, next"
              @current-change="loadReviews"
            />
          </div>
        </template>
      </div>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listMySelections, dropCourse, getCourseReviewSummary, listCourseReviews } from '@/api/student'
import { listSemesterOptions } from '@/api/common'
import {
  COURSE_TYPE_OPTIONS, SELECTION_STATUS_OPTIONS, courseTypeText, courseTypeTag,
  selectionStatusText, selectionStatusTag, scoreColor
} from '@/utils/dict'

defineOptions({ name: 'StudentSelections' })

const loading = ref(false)
const droppingId = ref(null)
const list = ref([])
const total = ref(0)
const semesters = ref([])

const query = reactive({
  pageNum: 1,
  pageSize: 10,
  semesterId: null,
  status: null,
  courseType: '',
  teacherName: '',
  /** 操作筛选：DROP-可退课 PENDING_REVIEW-待评价 REVIEWED-已评价 */
  action: null
})

/** 教师输入框防抖：连续输入时只发一次请求 */
let teacherTimer = null
function handleTeacherInput() {
  clearTimeout(teacherTimer)
  teacherTimer = setTimeout(handleFilterChange, 400)
}

/** 重置全部筛选条件并回到第一页 */
function resetQuery() {
  clearTimeout(teacherTimer)
  query.semesterId = null
  query.status = null
  query.courseType = ''
  query.teacherName = ''
  query.action = null
  handleFilterChange()
}

/** 切换筛选条件：回到第一页再查，避免停留在越界页码导致空白列表 */
function handleFilterChange() {
  query.pageNum = 1
  loadData()
}

const totalCredit = computed(() =>
  list.value
    .filter((item) => item.status === 1 || item.status === 2)
    .reduce((sum, item) => sum + Number(item.credit || 0), 0)
)

/**
 * semesterId → 学期名称。
 *
 * 选课记录接口只返回 semesterId，不带学期名；
 * 这里复用页面已经加载的学期下拉数据做映射，避免为了一列去改后端接口。
 */
const semesterNameMap = computed(() => {
  const map = {}
  semesters.value.forEach((item) => {
    map[item.id] = item.semesterName
  })
  return map
})

function semesterText(semesterId) {
  if (semesterId === null || semesterId === undefined) return '-'
  return semesterNameMap.value[semesterId] || `学期 #${semesterId}`
}

onMounted(async () => {
  try {
    const { data } = await listSemesterOptions()
    semesters.value = data || []
  } catch {
    semesters.value = []
  }
  loadData()
})

async function loadData() {
  loading.value = true
  try {
    const { data } = await listMySelections(query)
    list.value = data.records || []
    total.value = Number(data.total || 0)
  } catch {
    list.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

async function handleDrop(row) {
  await ElMessageBox.confirm(
    `确定要退选《${row.courseName}》吗？退课后学分将不再计入。`,
    '退课确认',
    { type: 'warning', confirmButtonText: '确定退课' }
  )
  droppingId.value = row.courseId
  try {
    await dropCourse(row.courseId)
    ElMessage.success('退课成功')
    await loadData()
  } finally {
    droppingId.value = null
  }
}

// ---------------------------- 课程评价 ----------------------------

const reviewDialog = reactive({
  visible: false,
  loading: false,
  /** 评教未结束时明细不可见，只展示汇总 */
  locked: false,
  /** 本人未评价该课程时明细不可见（先评后看） */
  needReview: false,
  courseId: null,
  title: '',
  summary: null,
  list: [],
  total: 0,
  pageNum: 1,
  pageSize: 5
})

function formatScore(value) {
  return value === null || value === undefined ? '-' : Number(value).toFixed(1)
}

function formatTime(value) {
  return value ? String(value).replace('T', ' ') : ''
}

async function openReviews(row) {
  reviewDialog.visible = true
  reviewDialog.courseId = row.courseId
  reviewDialog.title = `${row.courseName} · 课程评价`
  reviewDialog.summary = null
  reviewDialog.list = []
  reviewDialog.total = 0
  reviewDialog.pageNum = 1
  reviewDialog.locked = false
  reviewDialog.needReview = false
  await Promise.all([loadSummary(), loadReviews()])
}

async function loadSummary() {
  try {
    const { data } = await getCourseReviewSummary(reviewDialog.courseId)
    reviewDialog.summary = data || null
  } catch {
    reviewDialog.summary = null
  }
}

/** 翻页只刷新明细，不重复拉汇总 */
async function loadReviews() {
  reviewDialog.loading = true
  try {
    const { data } = await listCourseReviews(
      reviewDialog.courseId,
      { pageNum: reviewDialog.pageNum, pageSize: reviewDialog.pageSize }
    )
    reviewDialog.list = data.records || []
    reviewDialog.total = Number(data.total || 0)
    reviewDialog.locked = false
    reviewDialog.needReview = false
  } catch (err) {
    reviewDialog.list = []
    reviewDialog.total = 0
    const message = err?.message || ''
    // 评教进行中：「评价结束后才可查看本课程的评价」；未评价：「提交本课程的评价后可查看其他同学的评价」
    reviewDialog.locked = message.includes('评价结束')
    reviewDialog.needReview = message.includes('提交本课程的评价')
  } finally {
    reviewDialog.loading = false
  }
}
</script>

<style lang="scss" scoped>
/* 列表数据统一居中，避免各列左右错落 */
:deep(.el-table .cell) {
  text-align: center;
}

.search-bar__spacer {
  flex: 1;
}

.review-summary {
  display: flex;
  align-items: center;
  gap: 32px;
  padding: 12px 16px;
  margin-bottom: 16px;
  background: var(--el-fill-color-lighter);
  border-radius: 8px;
}

.review-summary__main {
  display: flex;
  align-items: center;
  gap: 12px;
}

.review-summary__score {
  font-size: 32px;
  font-weight: 600;
  line-height: 1;
  color: var(--el-color-primary);
}

.review-summary__meta {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.review-summary__dims {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 20px;
  font-size: 13px;
  color: var(--el-text-color-regular);
}

.review-item {
  padding: 12px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);

  &:last-child {
    border-bottom: none;
  }
}

.review-item__head {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 6px;
}

.review-item__name {
  font-size: 14px;
  font-weight: 500;
}

.review-item__score {
  font-size: 13px;
  color: var(--el-color-warning);
}

.review-item__time {
  margin-left: auto;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.review-item__content {
  font-size: 14px;
  line-height: 1.6;
  color: var(--el-text-color-regular);
  white-space: pre-wrap;
  word-break: break-word;
}

.review-pagination {
  display: flex;
  justify-content: center;
  margin-top: 12px;
}
</style>
