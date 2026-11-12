<template>
  <div class="page-container">
    <!-- 统计概览整块可收起；筛选条件常驻 -->
    <div v-show="!overviewCollapsed" class="overview-block">
      <div class="overview-head">
        <el-button link type="primary" @click="overviewCollapsed = true">收起</el-button>
      </div>

      <el-row v-loading="statLoading" :gutter="16" class="stat-row">
        <el-col v-for="item in statCards" :key="item.label" :xs="12" :sm="8" :md="4">
          <el-card shadow="hover" class="stat-card">
            <el-icon :size="30" :color="item.color"><component :is="item.icon" /></el-icon>
            <div class="stat-card__body">
              <div class="stat-card__value">{{ item.value }}</div>
              <div class="stat-card__label">{{ item.label }}</div>
            </div>
          </el-card>
        </el-col>
      </el-row>
    </div>

    <div class="search-bar mt-16">
      <el-input v-model="query.keyword" placeholder="课程名称 / 编号 / 教师" clearable style="width: 210px" @keyup.enter="handleSearch" />
      <el-select v-model="query.semesterId" placeholder="学期" clearable style="width: 210px" @change="handleSearch">
        <el-option v-for="s in semesters" :key="s.id" :label="s.semesterName" :value="s.id" />
      </el-select>
      <el-select v-model="query.status" placeholder="状态" clearable style="width: 130px" @change="handleSearch">
        <el-option v-for="item in REVIEW_STATUS_OPTIONS" :key="item.value" v-bind="item" />
      </el-select>
      <el-select v-model="query.scoreLevel" placeholder="综合评分" clearable style="width: 150px" @change="handleSearch">
        <el-option v-for="item in SCORE_LEVEL_OPTIONS" :key="item.value" v-bind="item" />
      </el-select>
      <el-button type="primary" @click="handleSearch">查询</el-button>
      <el-button @click="handleReset">重置</el-button>
      <el-button
        v-if="overviewCollapsed"
        link
        type="primary"
        style="margin-left: auto"
        @click="overviewCollapsed = false"
      >
        展开概览
      </el-button>
    </div>

    <el-card shadow="never">
      <div class="table-toolbar">
        <div class="toolbar-left">
          <el-button type="success" plain :disabled="!selection.length" @click="handleBatchStatus(2)">
            批量公开
          </el-button>
          <el-button :disabled="!selection.length" @click="handleBatchStatus(3)">批量隐藏</el-button>
          <el-button type="danger" plain :disabled="!selection.length" @click="handleBatchDelete">
            批量删除
          </el-button>
          <el-button type="primary" :loading="publishAllLoading" @click="handlePublishAll">
            一键公开（全部公开）
          </el-button>
          <span v-if="selection.length" class="text-muted">已选 {{ selection.length }} 项</span>
        </div>
      </div>

      <el-table
        v-loading="loading"
        :data="list"
        stripe
        border
        scrollbar-always-on
        :height="tableHeight"
        @selection-change="handleSelectionChange"
      >
        <el-table-column type="selection" width="45" fixed="left" align="center" />
        <el-table-column prop="courseCode" label="课程编号" width="80" align="center" />
        <el-table-column prop="courseName" label="课程名称" min-width="90" align="center" show-overflow-tooltip />
        <el-table-column label="评价人" width="85" align="center" show-overflow-tooltip>
          <template #default="{ row }">
            <span v-if="row.anonymous === 1">匿名同学</span>
            <span v-else>{{ row.studentName }}（{{ row.stuNo }}）</span>
          </template>
        </el-table-column>
        <el-table-column prop="content" label="评价内容" min-width="90" align="center" show-overflow-tooltip>
          <template #default="{ row }">{{ row.content || '（未填写文字评价）' }}</template>
        </el-table-column>
        <el-table-column label="综合评分" width="120" align="center">
          <template #default="{ row }">
            <div class="score-cell">
              <el-rate :model-value="averageScore(row)" disabled allow-half size="small" />
              <span class="score-text">{{ averageScore(row) }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="teacherName" label="授课教师" width="80" align="center" />
        <el-table-column label="状态" width="82" align="center">
          <template #default="{ row }">
            <el-tag :type="reviewStatusTag(row.status)" size="small">{{ reviewStatusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="提交时间" width="105" align="center">
          <template #default="{ row }">{{ (row.submitTime || '').slice(5, 16).replace('T', ' ') }}</template>
        </el-table-column>
        <el-table-column label="操作" width="163" fixed="right" align="center">
          <template #default="{ row }">
            <el-button link type="primary" @click="openDetail(row)">详情</el-button>
            <el-button
              link
              :type="row.status === 2 ? 'warning' : 'success'"
              @click="toggleStatus(row)"
            >
              {{ row.status === 2 ? '隐藏' : '公开' }}
            </el-button>
            <el-button link type="danger" @click="handleDelete(row)">删除</el-button>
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

    <!-- 评价详情 -->
    <el-dialog v-model="detailVisible" title="评价详情" width="620px">
      <el-descriptions :column="2" border size="small">
        <el-descriptions-item label="课程">{{ detail.courseCode }} {{ detail.courseName }}</el-descriptions-item>
        <el-descriptions-item label="授课教师">{{ detail.teacherName || '待定' }}</el-descriptions-item>
        <el-descriptions-item label="评价人">
          {{ detail.anonymous === 1 ? '匿名同学' : `${detail.studentName}（${detail.stuNo}）` }}
        </el-descriptions-item>
        <el-descriptions-item label="状态">
          <el-tag :type="reviewStatusTag(detail.status)" size="small">{{ reviewStatusText(detail.status) }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item v-for="dim in REVIEW_DIMENSIONS" :key="dim.key" :label="dim.label">
          {{ detail[dim.key] ?? '-' }} 分
        </el-descriptions-item>
        <el-descriptions-item label="综合评分" :span="2">
          {{ averageScore(detail) }} 分
        </el-descriptions-item>
        <el-descriptions-item label="评价内容" :span="2">
          <div style="white-space: pre-wrap; line-height: 1.7">{{ detail.content || '（未填写文字评价）' }}</div>
        </el-descriptions-item>
        <el-descriptions-item label="提交时间" :span="2">{{ detail.submitTime }}</el-descriptions-item>
      </el-descriptions>

      <template #footer>
        <el-button @click="detailVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  pageReviews, updateReviewStatus, deleteReview, getReviewStatistics,
  batchReviewStatus, batchDeleteReviews, publishAllReviews
} from '@/api/admin'
import { notifyBatchResult } from '@/utils/batch'
import { listSemesterOptions } from '@/api/common'
import {
  REVIEW_STATUS_OPTIONS, REVIEW_DIMENSIONS,
  reviewStatusText, reviewStatusTag, averageScore
} from '@/utils/dict'

defineOptions({ name: 'AdminReviews' })

const SCORE_LEVEL_OPTIONS = [
  { value: 'high', label: '高分（≥4.5）' },
  { value: 'good', label: '良好（3.5-4.4）' },
  { value: 'normal', label: '一般（2.5-3.4）' },
  { value: 'low', label: '偏低（<2.5）' }
]

const loading = ref(false)
const statLoading = ref(false)
const publishAllLoading = ref(false)
const selection = ref([])
const list = ref([])
const total = ref(0)
const semesters = ref([])
const statistics = reactive({})

// 100vh 含顶部导航栏（$header-height: 56px），而 page-container 高度从内容区算起，
// 所以固定项里必须补上这 56px，否则表格会超出视口、出现页面纵向滚动条。
// 固定项 = 导航栏 56 + 页面/卡片内边距 72 + 搜索栏 80 + 工具栏 44 + 分页条 52 ≈ 304；
// 展开时再加标题行 32 + 统计卡片 82 ≈ 114。收起只隐藏概览块，筛选条件常驻。
const overviewCollapsed = ref(false)
const tableHeight = computed(() => (
  overviewCollapsed.value ? 'calc(100vh - 330px)' : 'calc(100vh - 440px)'
))

const query = reactive({
  pageNum: 1,
  pageSize: 10,
  keyword: '',
  semesterId: null,
  status: null,
  scoreLevel: null
})

const detailVisible = ref(false)
const detail = ref({})

const statCards = computed(() => [
  { label: '评价总数', value: statistics.reviewCount ?? 0, icon: 'ChatDotSquare', color: '#409eff' },
  { label: '已公开', value: statistics.publishedCount ?? 0, icon: 'View', color: '#67c23a' },
  { label: '已隐藏', value: statistics.hiddenCount ?? 0, icon: 'Hide', color: '#f56c6c' },
  { label: '平均分', value: statistics.averageScore ?? 0, icon: 'Star', color: '#e6a23c' },
  { label: '参评率', value: `${statistics.participateRate ?? 0}%`, icon: 'DataLine', color: '#8e44ad' },
  { label: '覆盖课程', value: statistics.courseCount ?? 0, icon: 'Notebook', color: '#909399' }
])

onMounted(async () => {
  try {
    const { data } = await listSemesterOptions()
    semesters.value = data || []
    const current = (data || []).find((item) => item.isCurrent === 1)
    if (current) {
      query.semesterId = current.id
    }
  } catch {
    semesters.value = []
  }
  loadAll()
})

function loadAll() {
  loadData()
  loadStatistics()
}

async function loadData() {
  loading.value = true
  try {
    const { data } = await pageReviews(query)
    list.value = data.records || []
    total.value = Number(data.total || 0)
  } catch {
    list.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

async function loadStatistics() {
  statLoading.value = true
  try {
    const { data } = await getReviewStatistics({ semesterId: query.semesterId })
    Object.assign(statistics, data || {})
  } catch {
    Object.assign(statistics, {})
  } finally {
    statLoading.value = false
  }
}

function handleSearch() {
  query.pageNum = 1
  loadData()
}

function handleReset() {
  Object.assign(query, { pageNum: 1, keyword: '', semesterId: null, status: null, scoreLevel: null })
  loadAll()
}

function openDetail(row) {
  detail.value = row
  detailVisible.value = true
}

async function toggleStatus(row) {
  const next = row.status === 2 ? 3 : 2
  const { value } = await ElMessageBox.prompt(
    next === 3
      ? `隐藏后学生端与教师端将不再展示该评价，并记录操作原因。请填写隐藏原因：`
      : '公开后该评价将在教师评价页对学生与教师可见。请填写公开原因：',
    next === 3 ? '隐藏评价' : '公开评价',
    {
      inputPlaceholder: '不少于 2 个字符',
      inputValidator: (val) => (val && val.trim().length >= 2 ? true : '原因不少于 2 个字符'),
      type: 'warning'
    }
  )
  await updateReviewStatus(row.id, next, value.trim())
  ElMessage.success(next === 3 ? '评价已隐藏' : '评价已公开')
  loadAll()
}

async function handleDelete(row) {
  const { value } = await ElMessageBox.prompt(
    `删除后学生需重新填写《${row.courseName}》的评价，且不可恢复。请填写删除原因：`,
    '删除评价',
    {
      inputPlaceholder: '不少于 2 个字符',
      inputValidator: (val) => (val && val.trim().length >= 2 ? true : '原因不少于 2 个字符'),
      type: 'warning',
      confirmButtonText: '确定删除'
    }
  )
  await deleteReview(row.id, value.trim())
  ElMessage.success('评价已删除')
  loadAll()
}

// ---------------- 批量操作 ----------------

function handleSelectionChange(rows) {
  selection.value = rows || []
}

/**
 * 批量隐藏/删除同样要求填写原因，口径与单条操作保持一致：
 * 审计日志里必须能查到「谁、因为什么」批量处理了哪些评价。
 */
async function promptReason(title, message, confirmText = '确定') {
  const { value } = await ElMessageBox.prompt(message, title, {
    inputPlaceholder: '不少于 2 个字符',
    inputValidator: (val) => (val && val.trim().length >= 2 ? true : '原因不少于 2 个字符'),
    type: 'warning',
    confirmButtonText: confirmText
  })
  return value.trim()
}

async function handleBatchStatus(status) {
  const ids = selection.value.map((row) => row.id)
  const action = status === 2 ? '公开' : '隐藏'
  let reason
  try {
    reason = await promptReason(
      `批量${action}评价`,
      `将对选中的 ${ids.length} 条评价执行「${action}」，操作原因会记入审计日志。请填写原因：`
    )
  } catch {
    return
  }
  const { data, message } = await batchReviewStatus(ids, status, reason)
  notifyBatchResult(data, message)
  loadAll()
}

async function handleBatchDelete() {
  const ids = selection.value.map((row) => row.id)
  let reason
  try {
    reason = await promptReason(
      '批量删除评价',
      `将删除选中的 ${ids.length} 条评价，学生需重新填写且不可恢复。请填写删除原因：`,
      '确定删除'
    )
  } catch {
    return
  }
  const { data, message } = await batchDeleteReviews(ids, reason)
  notifyBatchResult(data, message)
  loadAll()
}

/**
 * 一键公开：不依赖勾选，按「当前所选学期」整体处理。
 * 未选学期时覆盖全部学期，因此确认框里必须把作用范围写清楚，
 * 避免管理员在筛选状态下误以为只公开当前页。
 */
async function handlePublishAll() {
  const semesterName = query.semesterId
    ? semesters.value.find((item) => item.id === query.semesterId)?.semesterName || '所选学期'
    : '全部学期'
  let reason
  try {
    reason = await promptReason(
      '一键公开全部评价',
      `将把「${semesterName}」内所有未公开的评价（含已隐藏）一次性公开，操作原因会记入审计日志。请填写原因：`,
      '确定全部公开'
    )
  } catch {
    return
  }
  publishAllLoading.value = true
  try {
    const { data } = await publishAllReviews(query.semesterId, reason)
    const count = Number(data || 0)
    if (count > 0) {
      ElMessage.success(`已公开 ${count} 条评价`)
    } else {
      ElMessage.info('当前范围内没有需要公开的评价')
    }
    loadAll()
  } finally {
    publishAllLoading.value = false
  }
}
</script>

<style lang="scss" scoped>
/* 概览块和筛选栏保持自身高度，避免被下方表格卡片的 flex 挤压到看不见 */
.page-container > .overview-block,
.page-container > .search-bar {
  flex: 0 0 auto;
}

.overview-head {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  height: 24px;
  margin-bottom: 8px;
}

.stat-row {
  margin-bottom: 0;
}

.stat-card {
  display: flex;
  align-items: center;

  :deep(.el-card__body) {
    display: flex;
    align-items: center;
    gap: 12px;
    width: 100%;
  }

  &__value {
    font-size: 21px;
    font-weight: 700;
    line-height: 1.2;
    color: #1f2d3d;
  }

  &__label {
    font-size: 12.5px;
    color: #909399;
  }
}

/* 星级与分值同一行展示，避免窄列下分值被挤到第二行 */
.score-cell {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  white-space: nowrap;

  /* 窄列下缩小星级图标，保证「5 颗星 + 分值」在同一行内 */
  :deep(.el-rate__icon) {
    font-size: 14px;
    margin-right: 1px;
  }
}

.score-text {
  font-weight: 600;
  color: #e6a23c;
}

.mt-16 {
  margin-top: 16px;
}
</style>
