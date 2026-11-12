<template>
  <div class="page-container">
    <!-- 选课窗口状态与倒计时 -->
    <el-alert
      v-if="phase !== 'unset'"
      class="selection-banner"
      :type="isOpen ? 'success' : phase === 'before' ? 'warning' : 'info'"
      :closable="false"
      show-icon
    >
      <template #title>
        <div class="selection-banner__title">
          <span>{{ phaseText }}</span>
          <el-tag v-if="phase !== 'open'" :type="phaseTagType" size="small" effect="dark">
            {{ countdownText }}
          </el-tag>
        </div>
      </template>
      <div class="selection-banner__tip">{{ tipText }}</div>
      <div v-if="semesterStartText" class="selection-banner__range">
        选课时段：{{ semesterStartText }} ~ {{ semesterEndText }}
      </div>
    </el-alert>

    <!-- 课程列表：筛选条件与列表标题合并到同一张卡片，避免两个白块堆叠 -->
    <el-card shadow="never">
      <template #header>
        <div class="list-header">
          <!-- 搜索条件 -->
          <div class="search-bar search-bar--embedded">
            <el-input v-model="query.courseName" placeholder="课程名称" clearable style="width: 190px" @keyup.enter="handleSearch">
              <template #prefix><el-icon><Search /></el-icon></template>
            </el-input>
            <el-select v-model="query.courseType" placeholder="课程类型" clearable style="width: 140px" @change="handleSearch">
              <el-option v-for="item in COURSE_TYPE_OPTIONS" :key="item.value" v-bind="item" />
            </el-select>
            <el-select v-model="query.deptId" placeholder="开课院系" clearable style="width: 190px" @change="handleSearch">
              <el-option v-for="dept in departments" :key="dept.id" :label="dept.deptName" :value="dept.id" />
            </el-select>
            <el-checkbox v-model="query.onlyAvailable" @change="handleSearch">仅看有余量</el-checkbox>
            <el-button type="primary" @click="handleSearch">
              <el-icon><Search /></el-icon>查询
            </el-button>
            <el-button @click="handleReset">重置</el-button>
          </div>

          <div class="card-header">
            <div class="card-header__main">
              <span>{{ filterTitle }}（共 {{ total }} 门）</span>
              <!-- 列表筛选：默认只显示可选课程，已满/已选单独查看 -->
              <el-radio-group v-model="query.selectionFilter" size="small" @change="handleFilterChange">
                <el-radio-button value="available">可选</el-radio-button>
                <el-radio-button value="full">已满</el-radio-button>
                <el-radio-button value="selected">已选</el-radio-button>
                <el-radio-button value="all">全部</el-radio-button>
              </el-radio-group>
            </div>
            <div class="card-header__aside">
              <el-tag v-if="creditLimit" type="warning" effect="plain">
                本学期已选 {{ selectedCredit }} / {{ creditLimit }} 学分
              </el-tag>
              <el-button link type="primary" :icon="Refresh" @click="loadData">刷新</el-button>
            </div>
          </div>
        </div>
      </template>

      <el-row v-loading="loading" :gutter="16">
        <el-col v-for="course in list" :key="course.id" :xs="24" :sm="12" :lg="8" :xl="6" style="margin-bottom: 16px">
          <el-card shadow="hover" class="course-card" :class="{ 'course-card--full': isFull(course) }">
            <div class="course-card__header">
              <div class="course-card__title" :title="course.courseName">
                {{ course.courseName }}
              </div>
              <el-tag :type="courseTypeTag(course.courseType)" size="small" effect="dark">
                {{ courseTypeText(course.courseType) }}
              </el-tag>
            </div>

            <div class="course-card__code">{{ course.courseCode }}</div>

            <div class="course-card__info">
              <span><el-icon><User /></el-icon>{{ course.teacherName || '待定' }}</span>
              <span><el-icon><Medal /></el-icon>{{ course.credit }} 学分</span>
              <span><el-icon><Clock /></el-icon>{{ course.hours }} 学时</span>
              <span><el-icon><EditPen /></el-icon>{{ examTypeText(course.examType) }}</span>
              <!-- 历史平均分：后端无已发布成绩时返回 null，此时不渲染该标签
                   （若显示 0 会被误读为「该课平均分 0」） -->
              <span v-if="course.avgScore != null">
                <el-icon><TrendCharts /></el-icon>均分 {{ course.avgScore }}
              </span>
            </div>

            <div class="course-card__schedule">
              <el-icon><Calendar /></el-icon>
              <span>{{ course.scheduleText || '暂未排课' }}</span>
            </div>

            <div class="course-card__capacity">
              <div class="course-card__capacity-text">
                <span>余量</span>
                <strong :class="capacityClass(course)">
                  {{ course.remainingCapacity ?? '-' }} / {{ course.maxCapacity }}
                </strong>
              </div>
              <el-progress
                :percentage="capacityPercent(course)"
                :stroke-width="7"
                :show-text="false"
                :status="capacityPercent(course) >= 100 ? 'exception' : undefined"
              />
            </div>

            <div class="course-card__footer">
              <el-button link type="primary" size="small" @click="openDetail(course)">课程详情</el-button>
              <div>
                <!-- 已选/已满统一用禁用按钮：标签看起来仍像可点，容易误触 -->
                <el-button
                  v-if="!course.selected"
                  type="primary"
                  size="small"
                  :disabled="isFull(course) || !isSelectable(course) || !canSelect"
                  :loading="loadingId === course.id"
                  @click="handleSelect(course)"
                >
                  {{ selectButtonText(course) }}
                </el-button>
                <template v-else>
                  <!-- 能否退选由后端闸门给出（dropAllowed / dropBlockReason），
                       不可退时禁用并说明原因，避免点了才被接口拒绝 -->
                  <el-tooltip
                    v-if="course.dropAllowed === false"
                    :content="course.dropBlockReason || '当前不可退选'"
                    placement="top"
                  >
                    <span>
                      <el-button type="warning" plain size="small" disabled>退选</el-button>
                    </span>
                  </el-tooltip>
                  <el-button v-else type="warning" plain size="small" @click="handleDrop(course)">退选</el-button>
                  <el-button type="primary" size="small" disabled>已选</el-button>
                </template>
              </div>
            </div>
          </el-card>
        </el-col>
      </el-row>

      <el-empty v-if="!loading && !list.length" description="没有找到符合条件的课程" />

      <div class="pagination-wrapper">
        <el-pagination
          v-model:current-page="query.pageNum"
          v-model:page-size="query.pageSize"
          :page-sizes="[12, 24, 48]"
          :total="total"
          layout="total, sizes, prev, pager, next, jumper"
          @size-change="loadData"
          @current-change="loadData"
        />
      </div>
    </el-card>

    <!-- 课程详情 -->
    <el-dialog v-model="detailVisible" :title="detail.courseName" width="680px">
      <el-descriptions :column="2" border>
        <el-descriptions-item label="课程编号">{{ detail.courseCode }}</el-descriptions-item>
        <el-descriptions-item label="课程类型">{{ courseTypeText(detail.courseType) }}</el-descriptions-item>
        <el-descriptions-item label="授课教师">{{ detail.teacherName || '待定' }}</el-descriptions-item>
        <el-descriptions-item label="开课院系">{{ detail.deptName }}</el-descriptions-item>
        <el-descriptions-item label="学分">{{ detail.credit }}</el-descriptions-item>
        <el-descriptions-item label="学时">{{ detail.hours }}</el-descriptions-item>
        <el-descriptions-item label="考核方式">{{ examTypeText(detail.examType) }}</el-descriptions-item>
        <el-descriptions-item v-if="detail.avgScore != null" label="历史平均分">
          {{ detail.avgScore }}
        </el-descriptions-item>
        <el-descriptions-item label="选课情况">
          {{ detail.selectedCount || 0 }} / {{ detail.maxCapacity }}（余 {{ detail.remainingCapacity ?? '-' }}）
        </el-descriptions-item>
        <el-descriptions-item label="教材" :span="2">{{ detail.textbook || '未指定' }}</el-descriptions-item>
        <el-descriptions-item label="上课安排" :span="2">
          <div v-for="(s, index) in detail.schedules || []" :key="index" class="schedule-line">
            周{{ '一二三四五六日'[s.dayOfWeek - 1] }} 第 {{ s.startSection }}-{{ s.endSection }} 节
            <span class="text-muted">
              （{{ s.startWeek }}-{{ s.endWeek }} 周 {{ weekTypeText(s.weekType) }}）
            </span>
            <span class="text-muted"> · {{ s.building }}{{ s.roomNo }}</span>
          </div>
          <span v-if="!detail.schedules?.length" class="text-muted">暂未排课</span>
        </el-descriptions-item>
        <el-descriptions-item label="课程简介" :span="2">
          {{ detail.introduce || '暂无简介' }}
        </el-descriptions-item>
      </el-descriptions>
    </el-dialog>

    <!-- 排队入口：面板可关闭，排队在后台继续，点悬浮按钮随时查看 -->
    <!-- 只要还有任务记录（含已结束未清理）就保留入口，避免失败原因无处可查 -->
    <el-badge v-if="queueTasks.length" :value="activeQueueCount" :hidden="!activeQueueCount" class="queue-fab">
      <el-button type="primary" :icon="Odometer" @click="queuePanelVisible = true">
        {{ activeQueueCount ? '排队中' : '排队记录' }}
      </el-button>
    </el-badge>

    <el-dialog v-model="queuePanelVisible" title="选课排队" width="560px">
      <el-empty v-if="!queueTasks.length" description="当前没有排队任务" :image-size="70" />
      <div v-for="task in queueTasks" :key="task.id" class="queue-task">
        <div class="queue-task__head">
          <span class="queue-task__name">{{ task.courseName }}</span>
          <el-tag :type="queueStateTag(task.state)" size="small">{{ queueStateText(task.state) }}</el-tag>
        </div>
        <el-progress
          v-if="task.state === 'queued'"
          :percentage="queueTaskPercent(task)"
          :stroke-width="8"
          :show-text="false"
        />
        <div class="queue-task__meta">
          <template v-if="task.state === 'queued'">
            <span>{{ task.message || '正在为你排队，请稍候' }}</span>
            <span v-if="task.aheadCount">前面还有 {{ task.aheadCount }} 人</span>
            <span v-if="task.estimatedWaitSeconds">预计还需 {{ task.estimatedWaitSeconds }} 秒</span>
            <span>令牌剩余 {{ task.tokenTtlSeconds || 0 }} 秒</span>
          </template>
          <template v-else-if="task.state === 'failed'">
            <span class="text-danger">{{ task.reason }}</span>
          </template>
          <template v-else>{{ task.message }}</template>
        </div>
        <div class="queue-task__actions">
          <el-button v-if="task.state === 'queued'" link type="danger" @click="cancelQueueTask(task)">
            退出排队
          </el-button>
          <el-button v-if="task.state === 'failed'" link type="primary" @click="openQueueReason(task)">
            查看失败原因
          </el-button>
          <el-button v-if="task.state !== 'queued' && task.state !== 'submitting'" link @click="removeQueueTask(task)">
            移除
          </el-button>
        </div>
      </div>
      <template #footer>
        <el-button @click="hideQueuePanel">后台排队</el-button>
      </template>
    </el-dialog>

    <!-- 排队失败原因 -->
    <el-dialog v-model="queueReasonVisible" title="排队失败原因" width="420px">
      <p class="queue-reason__name">{{ queueReason.courseName }}</p>
      <p class="queue-reason__text">{{ queueReason.reason }}</p>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onActivated, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Odometer, Refresh, TrendCharts } from '@element-plus/icons-vue'
import {
  listCourses, getCourseDetail, selectCourse, dropCourse, checkConflict,
  getSelectionQuota, requestQueue, queryQueue, cancelQueue
} from '@/api/student'
import { getCurrentSemester } from '@/api/common'
import { useAppStore } from '@/store/modules/app'
import { useSelectionCountdown } from '@/utils/useSelectionCountdown'
import {
  COURSE_TYPE_OPTIONS, courseTypeText, courseTypeTag, examTypeText, weekTypeText
} from '@/utils/dict'

defineOptions({ name: 'StudentCourses' })

const appStore = useAppStore()

const loading = ref(false)
const loadingId = ref(null)
const list = ref([])
const total = ref(0)
const creditLimit = ref(0)
const selectedCredit = ref(0)

/**
 * 开课院系筛选项。
 *
 * 直接从课程列表里累积去重生成，不再调用 /admin/departments——
 * 该接口仅管理员可用，学生调用会返回「没有操作权限」（登录后进入本页即弹红条）。
 * 累积而非每次重建，避免筛选中某个院系后选项被裁剪掉、无法切换。
 */
const departmentMap = reactive({})
const departments = computed(() => Object.values(departmentMap))

/**
 * 当前学期。
 *
 * <p>用 computed 跟随全局缓存，而不是 ref 拷贝一次：管理员可能在选课期间调整
 * 选课时间或切换当前学期，若此处持有旧对象，倒计时会一直停在「选课已结束」。</p>
 */
const semester = computed(() => appStore.currentSemester)

const {
  phase,
  canSelect,
  countdownText,
  tipText,
  phaseText,
  phaseTagType,
  isOpen,
  startTime,
  endTime
} = useSelectionCountdown(semester)

const semesterStartText = computed(() => formatMoment(startTime.value))
const semesterEndText = computed(() => formatMoment(endTime.value))

const query = reactive({
  pageNum: 1,
  pageSize: 12,
  courseName: '',
  courseType: '',
  deptId: null,
  /** 列表筛选：available-可选（默认） full-已满 selected-已选 all-全部 */
  selectionFilter: 'available',
  status: 1
})

/** 列表标题随后端筛选口径变化，避免「已选」页签下仍写着「可选课程」 */
const filterTitle = computed(() => ({
  available: '可选课程',
  full: '已满课程',
  selected: '已选课程',
  all: '全部课程'
}[query.selectionFilter] || '课程列表'))

const detailVisible = ref(false)
const detail = reactive({})

// ---------- 选课排队（高峰期削峰，支持多门课并行、后台排队） ----------
/** 排队面板是否可见：可随时关闭，排队任务在后台继续 */
const queuePanelVisible = ref(false)
/** 排队任务列表：同一课程最多一个进行中的任务 */
const queueTasks = ref([])
/** 失败原因弹窗 */
const queueReasonVisible = ref(false)
const queueReason = reactive({ courseName: '', reason: '' })
/** 任务自增ID，仅用于列表 key */
let queueTaskSeed = 0

/** 仍在排队/提交中的任务数，用于悬浮按钮角标 */
const activeQueueCount = computed(
  () => queueTasks.value.filter((t) => t.state === 'queued' || t.state === 'submitting').length
)

onMounted(async () => {
  await Promise.all([loadData(), loadSemester()])
})

// keep-alive 缓存下切回本页时同样拉一次学期，管理员改完选课时间无需学生重新登录
onActivated(loadSemester)

// 组件卸载时清理所有排队定时器，防止切换页面后仍在后台轮询
onBeforeUnmount(() => {
  queueTasks.value.forEach(clearTaskTimers)
})

/**
 * 拉取最新学期信息。
 *
 * <p>不能因为全局缓存里已有学期就直接返回：管理员在选课期间调整选课时间后，
 * 已登录的学生页面若不重新拉取，倒计时会一直按旧窗口显示「选课已结束」。</p>
 */
async function loadSemester() {
  try {
    const { data } = await getCurrentSemester()
    if (data) appStore.setCurrentSemester(data)
  } catch {
    // 拉取失败沿用全局缓存，倒计时仍按已知窗口工作
  }
}

/** 时间戳格式化为 "YYYY-MM-DD HH:mm" */
function formatMoment(timestamp) {
  if (!timestamp) return ''
  const date = new Date(timestamp)
  const pad = (n) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

async function loadData() {
  loading.value = true
  try {
    const { data } = await listCourses(query)
    list.value = data.records || []
    total.value = Number(data.total || 0)
    // 已选学分与上限走后端统计：前端只能算当前页，翻页后数字会变，也无法拿到个人上限
    await loadQuota()

    // 顺带累积「开课院系」筛选项（课程列表已带 deptId / deptName）
    list.value.forEach((course) => {
      if (course.deptId != null && !departmentMap[course.deptId]) {
        departmentMap[course.deptId] = {
          id: course.deptId,
          deptName: course.deptName || '未知院系'
        }
      }
    })
  } catch {
    list.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

/**
 * 拉取学分额度：本学期已选学分 + 生效上限（个人设置优先，否则系统默认）。
 * 失败时不打断列表浏览，选课提交时后端仍会按同一上限拦截。
 */
async function loadQuota() {
  try {
    const { data } = await getSelectionQuota()
    creditLimit.value = Number(data?.creditLimit || 0)
    selectedCredit.value = Number(data?.selectedCredit || 0)
  } catch {
    // 忽略：展示层降级，不影响选课逻辑
  }
}

function handleSearch() {
  query.pageNum = 1
  loadData()
}

function handleReset() {
  query.courseName = ''
  query.courseType = ''
  query.deptId = null
  query.selectionFilter = 'available'
  handleSearch()
}

/** 切换筛选：回到第一页再查，避免停留在越界页码导致空白列表 */
function handleFilterChange() {
  query.pageNum = 1
  loadData()
}

function isFull(course) {
  const remaining = course.remainingCapacity
  return remaining !== null && remaining !== undefined ? remaining <= 0 : false
}

function isSelectable(course) {
  return course.status === 1
}

function capacityPercent(course) {
  if (!course.maxCapacity) return 0
  const selected = course.maxCapacity - (course.remainingCapacity ?? course.maxCapacity)
  return Math.min(Math.round((selected / course.maxCapacity) * 100), 100)
}

function capacityClass(course) {
  const remaining = course.remainingCapacity
  if (remaining === 0) return 'text-danger'
  if (remaining !== undefined && remaining !== null && remaining <= 5) return 'text-warning'
  return 'text-success'
}

async function openDetail(course) {
  const { data } = await getCourseDetail(course.id)
  Object.assign(detail, data)
  detailVisible.value = true
}

/** 选课按钮文案：满员优先，其次反映选课窗口状态 */
function selectButtonText(course) {
  if (isFull(course)) return '已满'
  if (!isSelectable(course)) return '不可选'
  if (phase.value === 'before') return '未开始'
  if (phase.value === 'closed') return '已结束'
  if (phase.value === 'unset') return '未开放'
  return '选课'
}

async function handleSelect(course) {
  // 双保险：按钮已禁用，但仍防御极端情况下的误触发
  if (!canSelect.value) {
    ElMessage.warning(tipText.value)
    return
  }
  // 已选过的课程直接给出提示，不必等服务端返回 3003
  if (course.selected) {
    ElMessage.warning('您已选过这门课程，不能重复选择')
    return
  }
  if (isFull(course)) {
    ElMessage.warning('该课程余量已满，无法选择')
    return
  }
  // 学分上限前置提示：后端有同样的拦截，先提示可避免学生走完确认弹窗才被拒
  if (creditLimit.value > 0) {
    const next = selectedCredit.value + Number(course.credit || 0)
    if (next > creditLimit.value) {
      ElMessage.warning(`选课后学分将达到 ${next}，超过本学期上限 ${creditLimit.value} 学分`)
      return
    }
  }

  loadingId.value = course.id
  let conflicts = []
  try {
    // 先做时间冲突预检，冲突时引导确认而非直接提交
    const { data } = await checkConflict(course.id)
    conflicts = data || []
  } catch {
    // 预检接口不可用时仍允许继续选课，由后端在提交阶段校验
    conflicts = []
  } finally {
    loadingId.value = null
  }

  if (conflicts.length) {
    try {
      await ElMessageBox.confirm(buildConflictHtml(course, conflicts), '上课时间冲突', {
        type: 'warning',
        dangerouslyUseHTMLString: true,
        confirmButtonText: '仍然选课',
        cancelButtonText: '放弃选课'
      })
    } catch {
      return
    }
  } else {
    try {
      await ElMessageBox.confirm(
        `确定要选修《${course.courseName}》吗？该课程 ${course.credit} 学分。`,
        '选课确认',
        { type: 'info', confirmButtonText: '确定选课', cancelButtonText: '再想想' }
      )
    } catch {
      return
    }
  }

  loadingId.value = course.id
  try {
    // ---------- 排队准入（高峰期削峰） ----------
    // 未启用排队时后端直接返回「已叫号」，此处即完成选课；
    // 启用排队且尚未叫到时转为后台排队任务，不阻塞页面操作
    await enqueueSelection(course)
  } catch {
    // 冲突、已满、学分超限等错误已由拦截器提示
    await loadData()
  } finally {
    loadingId.value = null
  }
}

/**
 * 退选已选课程。
 *
 * <p>退选是否允许由后端闸门决定（选课窗口、成绩是否已发布、是否已评价等），
 * 这里只做二次确认；被拒绝的原因由请求拦截器统一提示。</p>
 */
async function handleDrop(course) {
  try {
    await ElMessageBox.confirm(
      `确定要退选《${course.courseName}》吗？退选后需要重新选课。`,
      '退选确认',
      { type: 'warning', confirmButtonText: '确定退选', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    const { data } = await dropCourse(course.id)
    ElMessage.success(typeof data === 'string' ? data : (data?.message || '退选成功'))
  } catch {
    // 退选闸门未通过等错误已由拦截器提示
  } finally {
    await loadData()
  }
}

/**
 * 提交选课：需要排队时创建后台排队任务，未启用排队时直接提交。
 *
 * <p>排队任务独立于弹窗：点「后台排队」关闭面板后轮询仍在继续，
 * 叫号后自动提交选课，不必一直盯着弹窗。</p>
 */
async function enqueueSelection(course) {
  const { data: status } = await requestQueue(course.id)
  // 未启用排队，或已直接叫号（mySeq <= currentSeq）时立即提交，不建任务
  if (status.queueEnabled === false || status.mySeq <= status.currentSeq) {
    const { data } = await selectCourse(course.id)
    ElMessage.success(typeof data === 'string' ? data : (data?.message || '选课成功'))
    await loadData()
    return
  }
  createQueueTask(course, status)
}

/** 创建排队任务并打开面板；同一课程已在排队时只把面板切出来，不重复取号 */
function createQueueTask(course, status) {
  const exist = queueTasks.value.find(
    (t) => t.courseId === course.id && (t.state === 'queued' || t.state === 'submitting')
  )
  if (exist) {
    queuePanelVisible.value = true
    ElMessage.info(`《${course.courseName}》已在排队中`)
    return
  }
  const task = reactive({
    id: ++queueTaskSeed,
    courseId: course.id,
    courseName: course.courseName,
    state: 'queued',
    mySeq: 0,
    currentSeq: 0,
    aheadCount: 0,
    queuedCount: 0,
    estimatedWaitSeconds: 0,
    tokenTtlSeconds: 0,
    message: '',
    reason: '',
    timer: null,
    watchdog: null
  })
  applyQueueStatus(task, status)
  queueTasks.value.push(task)
  queuePanelVisible.value = true
  startQueuePolling(task)
}

/** 把后端排队状态同步到任务上 */
function applyQueueStatus(task, status) {
  if (!status) return
  task.mySeq = status.mySeq
  task.currentSeq = status.currentSeq
  task.aheadCount = status.aheadCount
  task.queuedCount = status.queuedCount
  task.estimatedWaitSeconds = status.estimatedWaitSeconds
  task.tokenTtlSeconds = status.tokenTtlSeconds
  task.message = status.message
}

/** 关闭面板但保留后台排队，给用户一个明确预期 */
function hideQueuePanel() {
  queuePanelVisible.value = false
  if (activeQueueCount.value > 0) {
    ElMessage.info('已转入后台排队，叫到号会自动提交选课')
  }
}

/**
 * 轮询叫号进度。
 *
 * <p>用 setInterval 而非递归 setTimeout：后者会把上一次请求耗时累加进间隔，
 * 网络慢时轮询会越来越稀疏。</p>
 */
function startQueuePolling(task) {
  task.timer = setInterval(async () => {
    if (task.state !== 'queued') return
    try {
      const { data } = await queryQueue(task.courseId)
      applyQueueStatus(task, data)
      // 失效判断必须放在叫号判断之前：令牌过期时后端返回 mySeq=0，
      // 会被误判成「已叫号」而去提交一次注定失败的选课
      if (data?.tokenValid === false) {
        markQueueFailed(task, data.message || '排队令牌已失效，请重新选课', false)
        return
      }
      if (task.mySeq <= task.currentSeq) {
        clearTaskTimers(task)
        await submitQueuedSelection(task)
      }
    } catch {
      // 单次轮询失败不中断整体等待，下一轮继续
    }
  }, 2500)

  // 令牌有效期兜底：即使接口一直失败也不会无限轮询
  task.watchdog = setTimeout(() => {
    if (task.state === 'queued') {
      markQueueFailed(task, '排队超时，请稍后重新选课', true)
    }
  }, ((task.tokenTtlSeconds || 120) + 5) * 1000)
}

/** 叫号后自动提交选课，结果写回任务；失败时可在面板查看原因 */
async function submitQueuedSelection(task) {
  task.state = 'submitting'
  task.message = '已叫号，正在提交选课…'
  try {
    const { data } = await selectCourse(task.courseId)
    task.state = 'success'
    task.message = typeof data === 'string' ? data : (data?.message || '选课成功')
    ElMessage.success(task.message)
    await loadData()
  } catch (e) {
    markQueueFailed(task, e?.message || '选课失败，请稍后重试', false)
  }
}

/**
 * 标记排队任务失败。
 *
 * @param {object}  task   排队任务
 * @param {string}  reason 失败原因，面板与「查看失败原因」都展示它
 * @param {boolean} notify 是否额外弹提示；接口错误已由拦截器提示过，避免重复打扰
 */
function markQueueFailed(task, reason, notify) {
  clearTaskTimers(task)
  task.state = 'failed'
  task.reason = reason
  task.message = '排队失败'
  if (notify) {
    ElMessage.error(`${task.courseName}：${reason}`)
  }
}

/** 清理任务上的轮询与看门狗定时器 */
function clearTaskTimers(task) {
  if (task.timer) {
    clearInterval(task.timer)
    task.timer = null
  }
  if (task.watchdog) {
    clearTimeout(task.watchdog)
    task.watchdog = null
  }
}

/** 用户主动退出某个排队任务 */
async function cancelQueueTask(task) {
  clearTaskTimers(task)
  try {
    await cancelQueue(task.courseId)
    ElMessage.info(`已退出《${task.courseName}》排队`)
  } catch {
    // 退出失败不影响本地状态：令牌到期后服务端会自动回收
  } finally {
    task.state = 'cancelled'
    task.message = '已退出排队'
  }
}

/** 从面板移除已结束的任务记录 */
function removeQueueTask(task) {
  clearTaskTimers(task)
  queueTasks.value = queueTasks.value.filter((t) => t.id !== task.id)
}

/** 查看某个任务的失败原因 */
function openQueueReason(task) {
  queueReason.courseName = task.courseName
  queueReason.reason = task.reason || '未知原因'
  queueReasonVisible.value = true
}

/** 排队进度：按「当前叫号 / 我的号」衡量，到 100% 即已放行 */
function queueTaskPercent(task) {
  const mySeq = task.mySeq || 0
  const currentSeq = task.currentSeq || 0
  if (mySeq <= currentSeq) return 100
  return Math.min(99, Math.round((currentSeq / mySeq) * 100))
}

function queueStateText(state) {
  return {
    queued: '排队中',
    submitting: '提交中',
    success: '已成功',
    failed: '排队失败',
    cancelled: '已退出'
  }[state] || state
}

function queueStateTag(state) {
  return {
    queued: 'warning',
    submitting: 'primary',
    success: 'success',
    failed: 'danger',
    cancelled: 'info'
  }[state] || 'info'
}

/**
 * 将冲突课程渲染为确认弹窗中的 HTML 列表。
 *
 * 后端 ConflictVO 将时间拆分为节次与周次两个字段，此处拼接后展示，
 * 便于学生判断冲突的具体时间段是否真的无法协调。
 */
function escapeHtml(text) {
  return String(text ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
}

function buildConflictHtml(course, conflicts) {
  const lines = conflicts
    .map((item) => {
      const timeText = [item.sectionText, item.weekText].filter(Boolean).join(' ')
      const name = item.conflictCourseName || item.courseName || '已选课程'
      return `《${escapeHtml(name)}》${timeText ? ' ' + escapeHtml(timeText) : ''}`
    })
    .join('<br/>')
  return `<p>《${escapeHtml(course.courseName)}》与以下已选课程上课时间重叠：</p>
    <p style="color:#f56c6c;line-height:1.9">${lines}</p>
    <p style="color:#909399;font-size:12px">继续选课可能导致无法正常上课，请确认后再操作。</p>`
}
</script>

<style lang="scss" scoped>
/* 卡片头部：筛选条件在上，列表标题与状态切换在下 */
.list-header {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

/* 内嵌到卡片头部的搜索栏：去掉独立卡片的白底、阴影与外边距 */
.search-bar--embedded {
  padding: 0;
  margin-bottom: 0;
  background: transparent;
  border-radius: 0;
  box-shadow: none;
}

/* 列表头部右侧：学分统计与刷新按钮同行 */
.card-header__aside {
  display: flex;
  align-items: center;
  gap: 12px;
}

/* 列表头部：标题与筛选按钮组同行；全局 .card-header 的字重不要传染给按钮 */
.card-header__main {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;

  :deep(.el-radio-group) {
    font-weight: 400;
  }
}

/* 悬浮入口：面板关闭后仍可随时打开查看排队进度 */
.queue-fab {
  position: fixed;
  right: 28px;
  bottom: 32px;
  z-index: 2000;
}

.queue-task {
  padding: 12px 0;
  border-bottom: 1px solid #f0f0f0;

  &:last-child {
    border-bottom: none;
  }

  &__head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    margin-bottom: 8px;
  }

  &__name {
    font-size: 14px;
    font-weight: 600;
    color: #1f2d3d;
  }

  &__meta {
    display: flex;
    flex-wrap: wrap;
    gap: 4px 14px;
    margin-top: 6px;
    font-size: 12px;
    color: #909399;
  }

  &__actions {
    display: flex;
    justify-content: flex-end;
    margin-top: 4px;
  }
}

.queue-reason {
  &__name {
    margin: 0 0 8px;
    font-size: 14px;
    font-weight: 600;
    color: #1f2d3d;
  }

  &__text {
    margin: 0;
    font-size: 13px;
    line-height: 1.8;
    color: #f56c6c;
  }
}

.text-danger {
  color: #f56c6c;
}

.search-bar__spacer {
  flex: 1;
}

.selection-banner {
  margin-bottom: 16px;

  &__title {
    display: flex;
    align-items: center;
    gap: 10px;
  }

  &__tip {
    margin-top: 2px;
  }

  &__range {
    margin-top: 4px;
    font-size: 12px;
    opacity: 0.85;
  }
}

.course-card {
  display: flex;
  flex-direction: column;
  height: 100%;
  transition: transform 0.18s;

  &:hover {
    transform: translateY(-3px);
  }

  &--full {
    opacity: 0.78;
  }

  &__header {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 8px;
  }

  &__title {
    flex: 1;
    font-size: 15.5px;
    font-weight: 600;
    color: #1f2d3d;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__code {
    margin: 4px 0 10px;
    font-size: 12px;
    color: #909399;
  }

  &__info {
    display: flex;
    flex-wrap: wrap;
    gap: 6px 14px;
    font-size: 12.5px;
    color: #606266;

    span {
      display: flex;
      align-items: center;
      gap: 3px;
    }
  }

  &__schedule {
    display: flex;
    align-items: center;
    gap: 5px;
    margin-top: 10px;
    padding: 7px 9px;
    font-size: 12px;
    color: #606266;
    background: #f5f7fa;
    border-radius: 4px;
    min-height: 32px;
  }

  &__capacity {
    margin-top: 12px;

    &-text {
      display: flex;
      justify-content: space-between;
      font-size: 12px;
      color: #909399;
      margin-bottom: 5px;

      strong {
        font-size: 13px;
      }
    }
  }

  &__footer {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-top: 14px;
    padding-top: 12px;
    border-top: 1px solid #f0f0f0;
  }
}

.text-warning {
  color: #e6a23c;
}

/* 历史平均分标签：与其它信息项视觉区分，弱化为次要信息 */
.course-card__info span:last-child {
  color: #909399;
}

.schedule-line {
  line-height: 1.9;
}
</style>
