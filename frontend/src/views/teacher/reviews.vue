<template>
  <div class="page-container">
    <div class="search-bar">
      <el-select v-model="query.semesterId" placeholder="选择学期" clearable style="width: 230px" @change="loadSummary">
        <el-option v-for="s in semesters" :key="s.id" :label="s.semesterName" :value="s.id" />
      </el-select>
      <el-button type="primary" @click="loadSummary">查询</el-button>
      <!-- 说明文案改为图标提示：悬停才展开，不再单独占用一行横幅 -->
      <el-tooltip
        effect="dark"
        placement="top"
        popper-class="reviews-hint-popper"
        content="此处仅展示学生已公开的评价（匿名）。评价结果用于教学改进，不参与任何考核排序。"
      >
        <el-icon class="search-bar__hint"><InfoFilled /></el-icon>
      </el-tooltip>
      <div class="search-bar__spacer"></div>
      <el-tag type="info" effect="plain">共 {{ summaryList.length }} 门课程</el-tag>
    </div>

    <el-row v-loading="loading" :gutter="16">
      <el-col
        v-for="item in summaryList"
        :key="item.courseId"
        :xs="24"
        :sm="12"
        :lg="8"
        style="margin-bottom: 16px"
      >
        <el-card shadow="hover" class="summary-card">
          <div class="summary-card__header">
            <span class="summary-card__title" :title="item.courseName">{{ item.courseName }}</span>
            <el-tag :type="scoreTagType(item.averageScore)" size="small" effect="dark">
              {{ item.averageScore || 0 }} 分
            </el-tag>
          </div>
          <div class="summary-card__meta text-muted">
            {{ item.courseCode }} · {{ item.semesterName }}
          </div>

          <div class="summary-card__body">
            <div class="summary-card__row" v-for="dim in REVIEW_DIMENSIONS" :key="dim.key">
              <span>{{ dim.label }}</span>
              <el-rate :model-value="Number(item[dim.key]) || 0" disabled allow-half size="small" />
              <span class="summary-card__value">{{ item[dim.key] ?? '-' }}</span>
            </div>
          </div>

          <div class="summary-card__footer">
            <span class="text-muted">
              参评 {{ item.reviewCount || 0 }} / {{ item.studentCount || 0 }} 人
            </span>
            <el-button link type="primary" size="small" @click="openDetail(item)">查看评价</el-button>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <el-empty v-if="!loading && !summaryList.length" description="本学期暂无可查看的评价数据" />

    <!--
      评价明细：append-to-body 让弹窗脱离 .layout__content 这个滚动容器，
      否则明细滚到底时会触发外层页面滚动，弹窗标题被顶出视口。
    -->
    <el-dialog
      v-model="detailVisible"
      :title="`${current.courseName || ''} · 评价明细`"
      width="720px"
      append-to-body
    >
      <el-descriptions :column="3" border size="small" class="mb-16">
        <el-descriptions-item label="平均分">
          <el-tag :type="scoreTagType(current.averageScore)" effect="dark">{{ current.averageScore || 0 }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="已公开评价">{{ detailList.length }} 条</el-descriptions-item>
        <el-descriptions-item label="参评率">{{ participateRate }}%</el-descriptions-item>
      </el-descriptions>

      <!-- 评分筛选：一个班 40+ 条评价时，按星级快速定位 -->
      <div class="review-filter">
        <el-radio-group v-model="scoreFilter" size="small">
          <el-radio-button value="ALL">全部</el-radio-button>
          <el-radio-button value="5">5 星</el-radio-button>
          <el-radio-button value="4">4 星</el-radio-button>
          <el-radio-button value="3">3 星</el-radio-button>
          <el-radio-button value="2">2 星及以下</el-radio-button>
        </el-radio-group>
        <span class="text-muted">筛选后 {{ filteredDetails.length }} 条</span>
      </div>

      <el-empty v-if="!filteredDetails.length" description="没有符合筛选条件的评价" :image-size="80" />
      <div v-else class="review-list">
        <div v-for="review in pagedDetails" :key="review.id" class="review-list__item">
          <div class="review-list__head">
            <span class="review-list__user">{{ review.anonymous === 1 ? '匿名同学' : maskName(review.studentName) }}</span>
            <el-rate :model-value="averageScore(review)" disabled allow-half size="small" />
            <span class="review-list__time text-muted">{{ review.submitTime }}</span>
          </div>
          <div class="review-list__content">{{ review.content || '（未填写文字评价）' }}</div>
        </div>
      </div>

      <!-- 分页取代无限下拉：每页固定 5 条，弹窗高度稳定 -->
      <div v-if="filteredDetails.length" class="review-pager">
        <el-pagination
          v-model:current-page="detailPage"
          :page-size="detailPageSize"
          :total="filteredDetails.length"
          layout="total, prev, pager, next"
          size="small"
          background
        />
      </div>

      <template #footer>
        <el-button @click="detailVisible = false">关闭</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { listMyReviewSummary, getCourseReviews } from '@/api/teacher'
import { listSemesterOptions } from '@/api/common'
import { REVIEW_DIMENSIONS, averageScore, scoreTagType, maskName } from '@/utils/dict'

defineOptions({ name: 'TeacherReviews' })

const loading = ref(false)
const summaryList = ref([])
const semesters = ref([])
const query = reactive({ semesterId: null })

const detailVisible = ref(false)
const current = ref({})
const detailList = ref([])

// 明细分页与评分筛选：评价条数可能几十条，一次性平铺会让弹窗拉得很长
const detailPage = ref(1)
const detailPageSize = 5
const scoreFilter = ref('ALL')

/** 评价星级：四维平均后四舍五入，与筛选区间口径保持一致 */
function reviewStar(review) {
  return Math.round(averageScore(review))
}

const filteredDetails = computed(() => {
  const list = detailList.value
  if (scoreFilter.value === 'ALL') return list
  const target = Number(scoreFilter.value)
  return list.filter((review) => {
    const star = reviewStar(review)
    // 「2 星及以下」取开区间，避免低分评价在任何筛选项下都看不到
    return target === 2 ? star <= 2 : star === target
  })
})

const pagedDetails = computed(() => {
  const start = (detailPage.value - 1) * detailPageSize
  return filteredDetails.value.slice(start, start + detailPageSize)
})

watch(scoreFilter, () => {
  detailPage.value = 1
})

watch(detailVisible, (visible) => {
  if (visible) {
    detailPage.value = 1
    scoreFilter.value = 'ALL'
  }
})

const participateRate = computed(() => {
  const total = Number(current.value.studentCount || 0)
  if (!total) return 0
  return Math.round((detailList.value.length / total) * 100)
})

onMounted(async () => {
  try {
    const { data } = await listSemesterOptions()
    semesters.value = data || []
    const cur = (data || []).find((item) => item.isCurrent === 1)
    if (cur) {
      query.semesterId = cur.id
    }
  } catch {
    semesters.value = []
  }
  loadSummary()
})

async function loadSummary() {
  loading.value = true
  try {
    const { data } = await listMyReviewSummary(query)
    summaryList.value = data || []
  } catch {
    summaryList.value = []
  } finally {
    loading.value = false
  }
}

async function openDetail(item) {
  current.value = item
  detailVisible.value = true
  try {
    const { data } = await getCourseReviews(item.courseId)
    // 兼容两种返回：仅明细数组，或 { summary, reviews }
    detailList.value = Array.isArray(data) ? data : data?.reviews || []
    if (data && !Array.isArray(data) && data.summary) {
      current.value = { ...item, ...data.summary }
    }
  } catch {
    // 错误提示由 axios 拦截器统一给出，此处只做列表兜底，避免同一错误弹两次
    detailList.value = []
  }
}
</script>

<style lang="scss" scoped>
.search-bar__spacer {
  flex: 1;
}

/* 说明图标：弱化色 + 问号光标，悬停查看完整文案 */
.search-bar__hint {
  color: #909399;
  font-size: 16px;
  cursor: help;
}

/* 提示气泡挂在 body 下，scoped 选不中，用 :global 限制宽度让长文案换行 */
:global(.reviews-hint-popper) {
  max-width: 320px;
  line-height: 1.6;
}

.summary-card {
  &__header {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 8px;
  }

  &__title {
    flex: 1;
    font-size: 15px;
    font-weight: 600;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__meta {
    margin-top: 5px;
    font-size: 12.5px;
  }

  &__body {
    margin-top: 12px;
    padding: 10px 12px;
    background: #f8f9fb;
    border-radius: 4px;
  }

  &__row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    font-size: 12.5px;
    color: #606266;
    min-height: 26px;
  }

  &__value {
    width: 30px;
    text-align: right;
    font-weight: 600;
    color: #303133;
  }

  &__footer {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-top: 12px;
    padding-top: 10px;
    border-top: 1px solid #f0f0f0;
    font-size: 12.5px;
  }
}

/* 评分筛选条 */
.review-filter {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}

.review-list {
  /* 固定高度：翻页或切换筛选时弹窗高度不跳动 */
  min-height: 300px;
  max-height: 46vh;
  overflow-y: auto;
  /* 滚到底后不再把滚动传给外层页面（滚动链），避免整页跟着滚 */
  overscroll-behavior: contain;

  &__item {
    padding: 12px 4px;
    border-bottom: 1px dashed #ebeef5;

    &:last-child {
      border-bottom: none;
    }
  }

  &__head {
    display: flex;
    align-items: center;
    gap: 12px;
  }

  &__user {
    font-weight: 600;
    font-size: 13px;
  }

  &__time {
    margin-left: auto;
    font-size: 12px;
  }

  &__content {
    margin-top: 8px;
    font-size: 13px;
    line-height: 1.7;
    color: #606266;
    white-space: pre-wrap;
  }
}

/* 明细分页器：贴右，与列表留出间距 */
.review-pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 10px;
}

.mb-16 {
  margin-bottom: 16px;
}
</style>
