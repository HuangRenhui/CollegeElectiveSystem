<template>
  <div class="page-container">
    <el-card v-if="notLottery" shadow="never">
      <el-result
        icon="info"
        title="当前学期暂无抽签结果"
        sub-title="本页仅展示抽签模式下的结果，请等待教务开放填报并完成抽签"
      />
    </el-card>

    <template v-else>
      <!--
        结果横幅：整块可收起，收起后只留一条摘要栏作为展开入口；
        摘要固定展示，不再嵌套一层折叠，避免「收起了外框却还剩半截」。
      -->
      <template v-if="result.phase">
        <div
          v-if="result.published && !summaryOpen"
          class="result-collapsed"
          @click="summaryOpen = true"
        >
          <el-icon><ArrowDown /></el-icon>
          <span>{{ phaseText }}</span>
          <el-tag v-if="result.roundNo" size="small" effect="dark" type="warning">
            第 {{ result.roundNo === 2 ? '二' : '一' }} 轮
          </el-tag>
          <span class="result-collapsed__hint">
            中签 {{ result.hitCount || 0 }} / {{ (result.wishResults || []).length }} 门
          </span>
          <el-button link type="primary" size="small" class="result-collapsed__action">
            展开
          </el-button>
        </div>

        <el-collapse-transition>
          <el-alert
            v-show="!result.published || summaryOpen"
            class="result-banner"
            :type="bannerType"
            :closable="false"
            show-icon
          >
            <template #title>
              <div class="result-banner__title">
                <span>{{ phaseText }}</span>
                <el-tag v-if="result.roundNo" size="small" effect="dark" type="warning">
                  第 {{ result.roundNo === 2 ? '二' : '一' }} 轮
                </el-tag>
                <el-tag v-if="result.dropLocked" size="small" type="danger">最终结果 · 不可退选</el-tag>
                <el-button
                  v-if="result.published"
                  link
                  type="primary"
                  size="small"
                  class="result-banner__toggle"
                  @click="summaryOpen = false"
                >
                  收起
                  <el-icon class="result-banner__toggle-icon"><ArrowUp /></el-icon>
                </el-button>
              </div>
            </template>
            <div class="result-banner__tip">
              <template v-if="result.published">
                <template v-if="isHistory">历史学期结果，仅可查看，不可退选</template>
                <template v-else-if="result.dropAllowed">退选窗口截止 {{ formatMoment(result.dropDeadline) }}</template>
                <template v-else-if="result.roundNo === 2">第二轮结果为最终结果，如需调整请联系教务</template>
                <template v-else>本轮退选已关闭</template>
              </template>
              <template v-else>结果公布后本页会自动展示每个志愿的中签情况与未中原因。</template>
            </div>

            <!-- 一行内联摘要：替代原来四张统计卡，纵向占用约为原来的三分之一 -->
            <div v-if="result.published" class="result-summary">
              <span class="result-summary__item">
                中签 <b>{{ result.hitCount || 0 }}</b> / {{ (result.wishResults || []).length }} 门
              </span>
              <span class="result-summary__divider" />
              <span class="result-summary__item">
                退选
                <el-tag size="small" effect="plain" :type="result.dropAllowed ? 'success' : 'danger'">
                  {{ result.dropAllowed ? '可退选' : '不可退选' }}
                </el-tag>
              </span>
              <span class="result-summary__divider" />
              <span class="result-summary__item">
                随机种子
                <el-tooltip content="同 seed + 同志愿快照可独立复算出同一结果，接受全体监督" placement="top">
                  <span class="result-summary__seed">{{ seedShort }}</span>
                </el-tooltip>
                <el-button v-if="result.seed" link type="primary" size="small" @click="copySeed">复制</el-button>
              </span>
            </div>
          </el-alert>
        </el-collapse-transition>
      </template>

      <el-card shadow="never" class="result-card">
        <!-- 学期/轮次筛选：默认当前学期；选到往期后本页转为只读回看 -->
        <div class="result-card__toolbar">
          <el-select
            v-model="semesterId"
            placeholder="选择学期"
            style="width: 220px"
            @change="handleSemesterChange"
          >
            <el-option v-for="s in semesters" :key="s.id" :label="s.semesterName" :value="s.id" />
          </el-select>
          <el-select
            v-model="roundNo"
            placeholder="最新轮次"
            clearable
            style="width: 140px"
            @change="load"
          >
            <el-option v-for="r in roundOptions" :key="r" :label="roundLabel(r)" :value="r" />
          </el-select>
          <el-select
            v-model="courseType"
            placeholder="全部类型"
            clearable
            style="width: 130px"
            @change="wishPage = 1"
          >
            <el-option label="必修" value="REQUIRED" />
            <el-option label="选修" value="ELECTIVE" />
            <el-option label="公选" value="PUBLIC" />
          </el-select>
          <el-button @click="resetFilters">重置</el-button>
          <el-button link type="primary" :icon="Refresh" class="result-card__refresh" @click="load">
            刷新
          </el-button>
        </div>

        <el-result
          v-if="!result.published"
          icon="info"
          :title="isHistory ? '该学期暂无抽签结果' : '结果尚未公布'"
          :sub-title="`当前阶段：${phaseText}`"
        >
          <template #extra>
            <el-button v-if="collecting && !isHistory" type="primary" @click="goWishes">去填报志愿</el-button>
          </template>
        </el-result>

        <template v-else>
          <!--
            height="100%" + flex 撑满卡片剩余高度：
            与「我的选课」一致，页面本身不出现外层滚动条，只有表格数据区内部滚动。
          -->
          <el-table
            :data="wishRows"
            class="result-table"
            stripe
            border
            scrollbar-always-on
            height="100%"
            empty-text="本轮没有志愿记录"
          >
            <el-table-column label="志愿序" width="90" align="center">
              <template #default="{ row }">
                <span v-if="row.wishPriority">{{ row.wishPriority }}</span>
                <el-tag v-else size="small" type="warning" effect="plain">调剂</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="课程" min-width="200">
              <template #default="{ row }">
                <div class="course-cell">
                  <span class="course-cell__name">{{ row.courseName }}</span>
                  <span class="course-cell__code">{{ row.courseCode }}</span>
                  <span v-if="!row.wishPriority" class="course-cell__tag">未填报 · 系统调剂</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="类型" width="90" align="center">
              <template #default="{ row }">
                <el-tag size="small" :type="courseTypeTag(row.courseType)" effect="dark">
                  {{ courseTypeText(row.courseType) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="credit" label="学分" width="80" align="center" />
            <el-table-column prop="scheduleText" label="上课时间" min-width="180" show-overflow-tooltip />
            <el-table-column label="投入点数" width="90" align="center">
              <template #default="{ row }">{{ row.points == null ? '—' : row.points }}</template>
            </el-table-column>
            <el-table-column label="投档顺位" width="90" align="center">
              <template #default="{ row }">{{ row.rankInCourse ?? '—' }}</template>
            </el-table-column>
            <el-table-column label="结果" width="110" align="center">
              <template #default="{ row }">
                <el-tag v-if="row.hit" :type="row.reason === 'ADJUST' ? 'warning' : 'success'">
                  {{ row.reason === 'ADJUST' ? '调剂中签' : '中签' }}
                </el-tag>
                <el-tag v-else type="info">未中签</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="说明" min-width="220">
              <template #default="{ row }">{{ reasonText(row.reason) }}</template>
            </el-table-column>
          </el-table>

          <div v-if="filteredWishResults.length" class="pagination-wrapper">
            <el-pagination
              v-model:current-page="wishPage"
              v-model:page-size="wishPageSize"
              :page-sizes="[10, 20, 50]"
              :total="filteredWishResults.length"
              layout="total, sizes, prev, pager, next, jumper"
              @size-change="wishPage = 1"
            />
          </div>
        </template>
      </el-card>
    </template>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowDown, ArrowUp, Refresh } from '@element-plus/icons-vue'
import { getMyLotteryResult } from '@/api/lottery'
import { listSemesterOptions } from '@/api/common'
import { courseTypeTag, courseTypeText } from '@/utils/dict'
import { formatMoment as formatMomentUtil } from '@/utils/datetime'

defineOptions({ name: 'StudentLotteryResult' })

const router = useRouter()
const result = ref({ published: false, wishResults: [] })
const notLottery = ref(false)
// 结果横幅整块展开/收起；收起后仅保留一条摘要栏作为展开入口
const summaryOpen = ref(true)

// 学期/轮次筛选：semesterId 为空时由后端取当前学期；选往期后可回看
const semesters = ref([])
const semesterId = ref(null)
const roundNo = ref(null)
/** 课程类型筛选（必修/选修/公选），空表示全部 */
const courseType = ref('')

// 接口一次性返回全部明细（摘要统计需要全量），表格在前端筛选 + 分页
const wishPage = ref(1)
const wishPageSize = ref(10)

const filteredWishResults = computed(() => {
  const list = result.value.wishResults || []
  if (!courseType.value) return list
  return list.filter((row) => row.courseType === courseType.value)
})

const wishRows = computed(() => {
  const start = (wishPage.value - 1) * wishPageSize.value
  return filteredWishResults.value.slice(start, start + wishPageSize.value)
})

/** 重置筛选：清空类型与轮次，回到当前学期最新结果 */
function resetFilters() {
  courseType.value = ''
  roundNo.value = null
  wishPage.value = 1
  load()
}

// 轮次筛选只列有结果的轮次；当前展示的轮次即使不在列表里也补上，避免下拉框显示成数字
const roundOptions = computed(() => {
  const rounds = [...(result.value.availableRounds || [])]
  if (result.value.roundNo && !rounds.includes(result.value.roundNo)) {
    rounds.push(result.value.roundNo)
  }
  return rounds.sort((a, b) => a - b)
})

/** 选中的是往期学期：只读回看，不提供退选/填报入口 */
const isHistory = computed(() => {
  const semester = semesters.value.find((s) => s.id === result.value.semesterId)
  return !!semester && semester.isCurrent !== 1
})

function roundLabel(round) {
  return round === 2 ? '第二轮' : '第一轮'
}

const PHASE_TEXT = {
  IDLE: '未开启志愿填报',
  R1_COLLECTING: '第一轮志愿填报中',
  R1_LOCKED: '第一轮填报已截止，等待抽签',
  R1_DRAWING: '第一轮抽签执行中',
  R1_PUBLISHED: '第一轮结果已公布',
  R2_COLLECTING: '第二轮志愿填报中',
  R2_LOCKED: '第二轮填报已截止，等待抽签',
  R2_DRAWING: '第二轮抽签执行中',
  R2_PUBLISHED: '第二轮结果已公布（最终结果）',
  CLOSED: '本轮选课已结束'
}

const REASON_TEXT = {
  HIT: '按填报志愿中签',
  ADJUST: '未中签，系统按同类课程调剂（未填报课程）',
  CAPACITY_FULL: '名额已满：投档到你时该课程已无剩余名额',
  TIME_CONFLICT: '与已占用课程时段冲突',
  CREDIT_FULL: '超出本学期学分上限',
  NOT_ELIGIBLE: '不满足该课程的选课资格',
  COURSE_CANCELLED: '该课程本轮未达最低开课人数，已停开'
}

const phaseText = computed(() => PHASE_TEXT[result.value.phase] || result.value.phase || '')
const collecting = computed(() => ['R1_COLLECTING', 'R2_COLLECTING'].includes(result.value.phase))

const bannerType = computed(() => {
  if (result.value.phase === 'R2_PUBLISHED') return 'warning'
  if (result.value.published) return 'success'
  return 'info'
})

/** 种子很长，行内只展示前 12 位，完整值放在 tooltip 里 */
const seedShort = computed(() => (result.value.seed ? `${result.value.seed.slice(0, 12)}…` : '—'))

onMounted(async () => {
  await loadSemesters()
  await load()
})

async function loadSemesters() {
  try {
    const { data } = await listSemesterOptions()
    semesters.value = data || []
  } catch {
    semesters.value = []
  }
}

function handleSemesterChange() {
  // 换学期时轮次回到「最新一轮」，由后端按该学生实际有结果的轮次重新选择
  roundNo.value = null
  load()
}

async function load() {
  try {
    const { data } = await getMyLotteryResult({
      semesterId: semesterId.value || undefined,
      roundNo: roundNo.value || undefined
    })
    result.value = { ...result.value, ...data }
    notLottery.value = false
    // 首次加载/切换学期后回填后端实际选中的学期与轮次，保证筛选器与内容一致
    if (!semesterId.value) semesterId.value = data?.semesterId || null
    if (!roundNo.value) roundNo.value = data?.roundNo || null
    // 刷新后数据条数可能变化，回到第一页避免停留在越界页码
    wishPage.value = 1
  } catch {
    // 非抽签学期：本页不适用，给出明确出口而不是一直「结果未公布」
    notLottery.value = true
    result.value = { ...result.value, published: false }
  }
}

function reasonText(reason) {
  return REASON_TEXT[reason] || reason || '—'
}

function goWishes() {
  router.push('/student/lottery/wishes')
}

async function copySeed() {
  try {
    await navigator.clipboard.writeText(result.value.seed)
    ElMessage.success('种子已复制，可用于复算核验')
  } catch {
    ElMessage.warning('复制失败，请手动选择文本复制')
  }
}

function formatMoment(value) {
  // 保留原有的「空值显示 —」语义，解析逻辑统一收敛到 utils/datetime
  return formatMomentUtil(value, '—')
}
</script>

<style scoped>
.result-banner {
  margin-bottom: 16px;

  /* 标题插槽默认是行内元素，铺满后才能让「收起摘要」贴右 */
  :deep(.el-alert__title) {
    width: 100%;
  }
}

.result-banner__title {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
}

.result-banner__toggle {
  margin-left: auto;
}

/* 收起后的精简条：整条可点击展开 */
.result-collapsed {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 16px;
  padding: 10px 16px;
  background: #fff;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  font-size: 14px;
  cursor: pointer;

  &:hover {
    border-color: var(--el-color-primary);
  }
}

.result-collapsed__hint {
  font-size: 12.5px;
  color: #909399;
}

.result-collapsed__action {
  margin-left: auto;
}

.result-banner__toggle-icon {
  margin-left: 2px;
}

.result-banner__tip {
  font-size: 13px;
}

/* 一行内联摘要：替代原来四张统计卡，纵向占用约为原来的三分之一 */
.result-summary {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  margin-top: 6px;
  font-size: 13px;
}

.result-summary__item {
  display: inline-flex;
  align-items: center;
  gap: 6px;

  b {
    font-weight: 600;
  }
}

.result-summary__divider {
  width: 1px;
  height: 12px;
  background: currentColor;
  opacity: 0.25;
}

.result-summary__seed {
  font-family: Consolas, Monaco, monospace;
  cursor: help;
}

.result-card__toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}

.result-card__refresh {
  margin-left: auto;
}

/* 表格吃满卡片剩余高度：页面不滚动，滚动条只出现在表格内部 */
.page-container .result-table {
  flex: 1 1 auto;
  min-height: 0;
}

.course-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.course-cell__name {
  font-weight: 600;
}

.course-cell__code {
  font-size: 12px;
  color: #909399;
}

.course-cell__tag {
  font-size: 12px;
  color: #e6a23c;
}
</style>
