<template>
  <div class="page-container">
    <!-- 学期尚未进入填报阶段：给出明确说明，避免学生以为系统坏了 -->
    <el-card v-if="notLottery" shadow="never">
      <el-result
        icon="info"
        title="当前学期暂未开放志愿填报"
        sub-title="本系统采用「志愿填报 + 抽签」分配名额，请等待教务开放填报后在此提交志愿"
      />
    </el-card>

    <template v-else>
      <!-- 阶段与额度 -->
      <el-alert v-if="showPhaseBanner" class="lottery-banner" :type="bannerType" :closable="false" show-icon>
        <template #title>
          <div class="lottery-banner__title">
            <span>{{ status.phaseText }}</span>
            <el-tag size="small" effect="dark" :type="status.round2 ? 'warning' : 'primary'">
              第 {{ status.roundNo === 2 ? '二' : '一' }} 轮
            </el-tag>
            <el-tag v-if="status.wishEndTime" size="small" type="info">
              截止 {{ formatMoment(status.wishEndTime) }}
            </el-tag>
          </div>
        </template>
        <div class="lottery-banner__tip">
          已填 {{ wishes.length }} / {{ status.maxWishes }} 个志愿 ｜
          投入点数 {{ usedPoints }} / {{ status.pointsBudget }}（中签才扣，未中不扣）
          <template v-if="status.round2">｜ 本轮仅可填报仍有剩余名额的课程</template>
        </div>
      </el-alert>

      <!-- 阶段已进入填报，但总闸未开：不展示截止时间与额度，避免「显示填报中却提交不了」 -->
      <el-alert
        v-else-if="status.collecting"
        class="lottery-banner"
        type="warning"
        :closable="false"
        show-icon
        title="选课通道未开启"
        description="教务尚未开放填报通道，暂时无法保存志愿；通道开启后本页会自动显示本轮截止时间。"
      />

      <div class="lottery-layout">
        <!-- 课程列表 -->
        <el-card shadow="never" class="lottery-main">
          <template #header>
            <div class="card-header">
              <span>可选课程（共 {{ total }} 门）</span>
              <el-button link type="primary" :icon="Refresh" @click="loadAll">刷新</el-button>
            </div>
          </template>

          <div class="search-bar">
            <el-input
              v-model="query.courseName"
              placeholder="课程名称"
              clearable
              style="width: 180px"
              @keyup.enter="handleSearch"
            >
              <template #prefix><el-icon><Search /></el-icon></template>
            </el-input>
            <el-select v-model="query.courseType" placeholder="课程类型" clearable style="width: 140px" @change="handleSearch">
              <el-option v-for="item in COURSE_TYPE_OPTIONS" :key="item.value" v-bind="item" />
            </el-select>
            <el-select v-model="query.deptId" placeholder="开课院系" clearable style="width: 180px" @change="handleSearch">
              <el-option v-for="dept in departments" :key="dept.id" :label="dept.deptName" :value="dept.id" />
            </el-select>
            <el-button type="primary" @click="handleSearch">
              <el-icon><Search /></el-icon>查询
            </el-button>
            <el-button @click="handleReset">重置</el-button>
          </div>

          <div v-loading="loading" class="course-list">
            <div
              v-for="course in list"
              :key="course.id"
              class="course-row"
              :class="{ 'course-row--blocked': !course.eligible }"
            >
              <div class="course-row__main">
                <div class="course-row__title">
                  <span class="course-row__name">{{ course.courseName }}</span>
                  <el-tag size="small" :type="courseTypeTag(course.courseType)" effect="dark">
                    {{ courseTypeText(course.courseType) }}
                  </el-tag>
                  <CourseHotTag
                    :level="course.hotLevel"
                    :wish-count="course.candidateCount"
                    :capacity="course.capacity"
                    :ratio="course.hotRatio"
                  />
                </div>

                <div class="course-row__meta">
                  <span>{{ course.courseCode }}</span>
                  <span><el-icon><User /></el-icon>{{ course.teacherName || '待定' }}</span>
                  <span><el-icon><Medal /></el-icon>{{ course.credit }} 学分</span>
                  <span><el-icon><Clock /></el-icon>{{ course.hours }} 学时</span>
                  <span><el-icon><EditPen /></el-icon>{{ examTypeText(course.examType) }}</span>
                </div>

                <div class="course-row__schedule">
                  <el-icon><Calendar /></el-icon>
                  <span>{{ course.scheduleText || '暂未排课' }}</span>
                </div>

                <!-- 硬约束：置灰并说明原因 -->
                <div v-for="(reason, index) in course.blockReasons" :key="`b-${index}`" class="course-row__block">
                  <el-icon><CircleClose /></el-icon>{{ reason.text }}
                </div>
                <!-- 软约束：只提示，仍可填报 -->
                <div v-for="(reason, index) in softWarnings(course)" :key="`s-${index}`" class="course-row__warn">
                  <el-icon><Warning /></el-icon>{{ reason.text }}
                </div>
              </div>

              <div class="course-row__actions">
                <template v-if="wishOf(course.id)">
                  <el-tag type="success" effect="plain">
                    第 {{ wishOf(course.id).priority }} 志愿 · {{ wishOf(course.id).points }} 点
                  </el-tag>
                  <el-button link type="danger" :disabled="!formEditable" @click="removeByCourseId(course.id)">
                    移除
                  </el-button>
                </template>
                <el-tooltip v-else-if="!course.eligible" :content="blockText(course)" placement="left">
                  <span><el-button disabled>不可填报</el-button></span>
                </el-tooltip>
                <el-button
                  v-else
                  type="primary"
                  :disabled="!formEditable || wishes.length >= (status.maxWishes || 8)"
                  @click="addWish(course)"
                >
                  加入志愿
                </el-button>
              </div>
            </div>

            <el-empty v-if="!loading && !list.length" description="没有找到符合条件的课程" />
          </div>

          <div class="pagination-wrapper">
            <el-pagination
              v-model:current-page="query.pageNum"
              v-model:page-size="query.pageSize"
              :page-sizes="[10, 20, 50]"
              :total="total"
              layout="total, sizes, prev, pager, next, jumper"
              @size-change="loadCourses"
              @current-change="loadCourses"
            />
          </div>
        </el-card>

        <!-- 我的志愿 -->
        <el-card shadow="never" class="lottery-side">
          <template #header>
            <div class="card-header">
              <span>我的志愿</span>
              <span class="lottery-side__hint">优先级按顺序自动排列</span>
            </div>
          </template>

          <el-empty v-if="!wishes.length" description="还没有填报志愿" :image-size="80" />

          <div v-for="(wish, index) in wishes" :key="wish.courseId" class="wish-item">
            <div class="wish-item__head">
              <span class="wish-item__order">{{ index + 1 }}</span>
              <span class="wish-item__name" :title="wish.courseName">{{ wish.courseName }}</span>
              <el-button-group>
                <el-button size="small" :disabled="!formEditable || index === 0" @click="moveWish(index, -1)">上移</el-button>
                <el-button
                  size="small"
                  :disabled="!formEditable || index === wishes.length - 1"
                  @click="moveWish(index, 1)"
                >
                  下移
                </el-button>
                <el-button size="small" type="danger" plain :disabled="!formEditable" @click="removeWish(index)">
                  删除
                </el-button>
              </el-button-group>
            </div>

            <div class="wish-item__row">
              <span class="wish-item__label">投入点数</span>
              <el-input-number
                v-model="wish.points"
                :min="0"
                :max="status.pointsBudget || 100"
                :step="5"
                size="small"
                :disabled="!formEditable"
              />
              <span class="wish-item__credit">{{ wish.credit }} 学分</span>
            </div>

            <div class="wish-item__row">
              <el-checkbox v-model="wish.acceptAdjust" :disabled="status.forceAdjust || !formEditable">
                接受调剂
              </el-checkbox>
              <span v-if="status.forceAdjust" class="wish-item__label">按学校规则强制接受</span>
            </div>

            <div v-for="(text, i) in wishConflictTexts(wish)" :key="i" class="wish-item__warn">
              <el-icon><Warning /></el-icon>{{ text }}
            </div>
          </div>

          <div v-if="wishes.length" class="points-bar">
            <span>已投入 {{ usedPoints }} / {{ status.pointsBudget }} 点</span>
            <span :class="{ 'text-danger': pointsRemain < 0 }">剩余 {{ pointsRemain }}</span>
          </div>

          <el-alert
            v-if="creditLimit > 0 && creditSum > creditLimit"
            type="warning"
            :closable="false"
            show-icon
            class="credit-alert"
            :title="`所填志愿合计 ${creditSum} 学分，超出上限 ${creditLimit}，超出部分不会全部中签`"
          />

          <el-button
            type="primary"
            class="submit-button"
            :loading="submitting"
            :disabled="!canSubmit"
            @click="onPrimaryClick"
          >
            {{ primaryText }}
          </el-button>
          <div class="lottery-side__hint lottery-side__hint--center">{{ sideHint }}</div>
        </el-card>
      </div>
    </template>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Calendar,
  CircleClose,
  Clock,
  EditPen,
  Medal,
  Refresh,
  Search,
  User,
  Warning
} from '@element-plus/icons-vue'
import CourseHotTag from '@/components/CourseHotTag.vue'
import {
  getLotteryStatus,
  listLotteryCourses,
  listMyWishes,
  precheckWishes,
  submitMyWishes
} from '@/api/lottery'
import { COURSE_TYPE_OPTIONS, courseTypeText, courseTypeTag, examTypeText } from '@/utils/dict'
import { formatMoment } from '@/utils/datetime'

defineOptions({ name: 'StudentLotteryWishes' })

const loading = ref(false)
const submitting = ref(false)
const notLottery = ref(false)
const list = ref([])
const total = ref(0)
const wishes = ref([])
/** 是否已成功提交过本轮志愿：决定按钮显示「保存志愿」还是「修改志愿」 */
const submitted = ref(false)
const status = ref({
  phase: '',
  phaseText: '',
  collecting: false,
  channelOpen: true,
  maxWishes: 8,
  pointsBudget: 100,
  forceAdjust: true,
  round2: false
})
const creditLimit = ref(0)

/** 可提交 = 阶段填报中 且 通道开启，两者缺一都不可提交 */
const canSubmit = computed(() => status.value.collecting && status.value.channelOpen !== false)

/** 已提交后进入只读态，必须点「修改志愿」才解锁编辑 */
const editing = ref(false)

/** 表单可编辑：未提交时直接可编辑；已提交时必须先点「修改志愿」解锁 */
const formEditable = computed(() => canSubmit.value && (editing.value || !submitted.value))

/** 主按钮文案：可编辑时是提交，只读且已提交时是修改 */
const primaryText = computed(() => (formEditable.value || !submitted.value ? '提交志愿' : '修改志愿'))

/** 阶段卡片只在真正可填报或已出结果时展示；通道关闭的填报中不显示截止时间与额度 */
const showPhaseBanner = computed(
  () => !!status.value.phase && (!status.value.collecting || canSubmit.value)
)

const sideHint = computed(() => {
  if (!status.value.collecting) return '本轮填报已截止，当前为只读查看'
  if (!canSubmit.value) return '选课通道未开启，暂不可提交'
  if (submitted.value && !editing.value) return '志愿已提交，如需调整请点击「修改志愿」'
  return '填报期内任何时刻提交都等价，无需卡点'
})

const query = reactive({
  pageNum: 1,
  pageSize: 10,
  courseName: '',
  courseType: '',
  deptId: null
})

/** 院系筛选项：从课程列表累积生成，避免学生调用管理员接口 */
const departmentMap = reactive({})
const departments = computed(() => Object.values(departmentMap))

const bannerType = computed(() => {
  if (status.value.collecting) return 'success'
  if (['R1_PUBLISHED', 'R2_PUBLISHED'].includes(status.value.phase)) return 'info'
  return 'warning'
})

const usedPoints = computed(() =>
  wishes.value.reduce((sum, wish) => sum + (Number(wish.points) || 0), 0)
)
const pointsRemain = computed(() => (status.value.pointsBudget || 100) - usedPoints.value)
const creditSum = computed(() =>
  Number(wishes.value.reduce((sum, wish) => sum + Number(wish.credit || 0), 0).toFixed(1))
)

/**
 * 停留在填报页时轮询阶段：截止后自动模式下后端会完成抽签并公布，
 * 这里检测到阶段变化就整体刷新，学生不必手动刷新页面才知道已出结果。
 */
let phaseTimer = null

onMounted(() => {
  loadAll()
  phaseTimer = setInterval(watchPhase, 60000)
})

onUnmounted(() => {
  if (phaseTimer) clearInterval(phaseTimer)
})

async function watchPhase() {
  const before = status.value?.phase
  const beforeRound = status.value?.roundNo
  await loadStatus()
  const after = status.value?.phase
  if (before && before !== after) {
    // 轮次切换（如 R1 公布 → R2 填报）时上一轮的提交状态不能带到新一轮
    if (status.value?.roundNo !== beforeRound) {
      submitted.value = false
      editing.value = false
    }
    await loadAll()
    if (before.endsWith('_COLLECTING')) {
      ElMessage.success('填报已截止，结果已更新')
    }
  }
}

async function loadAll() {
  await Promise.all([loadStatus(), loadCourses(), loadWishes()])
}

async function loadStatus() {
  try {
    const { data } = await getLotteryStatus()
    status.value = { ...status.value, ...data }
    if (data?.creditLimit != null) {
      creditLimit.value = Number(data.creditLimit)
    }
    notLottery.value = false
  } catch {
    // 非抽签学期后端会返回 3014；此时不是错误，而是「本页不适用」
    notLottery.value = true
  }
}

async function loadWishes() {
  try {
    const { data } = await listMyWishes({ roundNo: status.value.roundNo })
    wishes.value = (data || []).map((wish, index) => ({
      courseId: wish.courseId,
      courseName: wish.courseName,
      credit: wish.credit,
      scheduleText: wish.scheduleText,
      schedules: wish.schedules || [],
      priority: index + 1,
      points: Number(wish.points) || 0,
      acceptAdjust: Number(wish.acceptAdjust) === 1
    }))
    // 服务端已有志愿即视为已提交过；清空提交后仍保留「修改志愿」文案
    submitted.value = submitted.value || wishes.value.length > 0
  } catch {
    wishes.value = []
  }
}

async function loadCourses() {
  loading.value = true
  try {
    const { data } = await listLotteryCourses(query)
    list.value = data.records || []
    total.value = Number(data.total || 0)
    list.value.forEach((course) => {
      if (course.deptId != null && !departmentMap[course.deptId]) {
        departmentMap[course.deptId] = { id: course.deptId, deptName: course.deptName || '未知院系' }
      }
    })
  } catch {
    list.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

function handleSearch() {
  query.pageNum = 1
  loadCourses()
}

function handleReset() {
  query.courseName = ''
  query.courseType = ''
  query.deptId = null
  handleSearch()
}

function wishOf(courseId) {
  return wishes.value.find((wish) => wish.courseId === courseId)
}

function addWish(course) {
  if (!formEditable.value) {
    ElMessage.warning(
      submitted.value ? '志愿已提交，请先点击「修改志愿」再编辑' : '当前不在可填报状态'
    )
    return
  }
  if (wishes.value.length >= (status.value.maxWishes || 8)) {
    ElMessage.warning(`每轮最多填报 ${status.value.maxWishes} 个志愿`)
    return
  }
  if (wishOf(course.id)) return
  wishes.value.push({
    courseId: course.id,
    courseName: course.courseName,
    credit: course.credit,
    scheduleText: course.scheduleText,
    schedules: course.schedules || [],
    priority: wishes.value.length + 1,
    points: 0,
    // 默认接受调剂；强制调剂模式下由后端再强制置 1
    acceptAdjust: true
  })
  normalizePriority()
}

function removeWish(index) {
  wishes.value.splice(index, 1)
  normalizePriority()
}

function removeByCourseId(courseId) {
  const index = wishes.value.findIndex((wish) => wish.courseId === courseId)
  if (index >= 0) removeWish(index)
}

function moveWish(index, delta) {
  const target = index + delta
  if (target < 0 || target >= wishes.value.length) return
  const [item] = wishes.value.splice(index, 1)
  wishes.value.splice(target, 0, item)
  normalizePriority()
}

function normalizePriority() {
  wishes.value.forEach((wish, index) => {
    wish.priority = index + 1
  })
}

/** 硬约束文本（用于禁用按钮的 tooltip） */
function blockText(course) {
  return (course.blockReasons || []).map((reason) => reason.text).join('；') || '当前不可填报'
}

/**
 * 软约束：服务端给出的（与已填志愿冲突） + 本地实时重算的。
 *
 * <p>本地重算只用于「点一下立即反馈」，不产生任何权威结论；
 * 提交前一定会再走一次服务端 precheck（L3）。</p>
 */
function softWarnings(course) {
  const result = []
  const seen = new Set()
  const push = (reason) => {
    if (!reason || seen.has(reason.text)) return
    seen.add(reason.text)
    result.push(reason)
  }
  ;(course.softWarnings || []).forEach(push)
  if (!wishOf(course.id)) {
    wishes.value.forEach((wish) => {
      if (conflictSchedules(course.schedules || [], wish.schedules || [])) {
        push({
          code: 'WISH_TIME_CONFLICT',
          text: `与你第 ${wish.priority} 志愿《${wish.courseName}》时段重叠，若其先中签本志愿将自动降级`
        })
      }
    })
  }
  return result
}

function wishConflictTexts(wish) {
  const texts = []
  wishes.value.forEach((other) => {
    if (other.courseId === wish.courseId) return
    if (conflictSchedules(wish.schedules || [], other.schedules || [])) {
      texts.push(`与第 ${other.priority} 志愿《${other.courseName}》时段重叠，若其先中签本志愿自动降级`)
    }
  })
  return [...new Set(texts)]
}

/**
 * 四维冲突判定（星期 + 节次 + 周次 + 单双周），与后端 ScheduleConflictUtils 对齐。
 *
 * <p>注意：单双周并非「永不冲突」，公共周次内存在同奇偶周次时仍会撞课。</p>
 */
function conflictSchedules(aList, bList) {
  for (const a of aList) {
    for (const b of bList) {
      if (isConflict(a, b)) return true
    }
  }
  return false
}

function isConflict(a, b) {
  if (a.dayOfWeek !== b.dayOfWeek) return false
  if (a.startSection == null || a.endSection == null || b.startSection == null || b.endSection == null) return false
  if (a.startSection > b.endSection || a.endSection < b.startSection) return false

  const aStartWeek = a.startWeek ?? 1
  const aEndWeek = a.endWeek ?? 16
  const bStartWeek = b.startWeek ?? 1
  const bEndWeek = b.endWeek ?? 16
  if (aStartWeek > bEndWeek || aEndWeek < bStartWeek) return false

  const typeA = a.weekType || 'ALL'
  const typeB = b.weekType || 'ALL'
  if (typeA === 'ALL' || typeB === 'ALL' || typeA === typeB) return true

  const from = Math.max(aStartWeek, bStartWeek)
  const to = Math.min(aEndWeek, bEndWeek)
  for (let week = from; week <= to; week += 1) {
    const odd = week % 2 === 1
    const matchA = (typeA === 'ODD') === odd
    const matchB = (typeB === 'ODD') === odd
    if (matchA && matchB) return true
  }
  return false
}

/** 主按钮：只读且已提交时先二次确认再解锁编辑；可编辑时才真正提交 */
async function onPrimaryClick() {
  if (submitted.value && !editing.value) {
    try {
      await ElMessageBox.confirm(
        '当前志愿已提交。修改后需要再次点击「提交志愿」才会生效，修改期间志愿仍按已提交内容参与抽签。是否继续？',
        '修改志愿',
        { type: 'warning', confirmButtonText: '开始修改', cancelButtonText: '取消' }
      )
    } catch {
      return
    }
    editing.value = true
    return
  }
  handleSubmit()
}

async function handleSubmit() {
  // 双击/回车会在 Vue 更新按钮状态前再次进入，必须显式拦截
  if (submitting.value) return
  if (!formEditable.value) {
    ElMessage.warning(
      submitted.value
        ? '志愿已提交，请先点击「修改志愿」再提交'
        : status.value.collecting
          ? '选课通道未开启，暂不可提交'
          : '当前不在志愿填报阶段'
    )
    return
  }
  if (pointsRemain.value < 0) {
    ElMessage.warning('投入点数已超过本轮额度')
    return
  }

  const draft = wishes.value.map((wish, index) => ({
    courseId: wish.courseId,
    priority: index + 1,
    points: Number(wish.points) || 0,
    acceptAdjust: status.value.forceAdjust ? true : wish.acceptAdjust
  }))

  if (!draft.length) {
    try {
      await ElMessageBox.confirm('当前没有志愿，提交将清空本轮已填志愿，是否继续？', '提示', {
        type: 'warning'
      })
    } catch {
      return
    }
  }

  submitting.value = true
  try {
    // L3 服务端复核：余额变化、并发填报、缓存过期都由这一层兜住
    const { data } = await precheckWishes({ roundNo: status.value.roundNo, draftWishes: draft })
    const blocked = (data.courses || []).filter((course) => (course.blockReasons || []).length)
    if (blocked.length) {
      ElMessage.error(`《${blocked[0].courseName}》${blocked[0].blockReasons[0].text}`)
      return
    }
    const warned = (data.courses || []).filter((course) => (course.softWarnings || []).length)
    if (warned.length) {
      try {
        await ElMessageBox.confirm(warned[0].softWarnings[0].text, '志愿提示', {
          type: 'warning',
          confirmButtonText: '仍然提交',
          cancelButtonText: '再调整一下'
        })
      } catch {
        return
      }
    }

    await submitMyWishes({ roundNo: status.value.roundNo, wishes: draft })
    submitted.value = true
    // 提交成功后重新锁定表单，避免在只读态仍可改动点数和顺序
    editing.value = false
    ElMessage.success('志愿已保存')
    await Promise.all([loadWishes(), loadCourses()])
  } finally {
    submitting.value = false
  }
}

</script>

<style scoped>
.lottery-banner {
  margin-bottom: 16px;
}

.lottery-banner__title {
  display: flex;
  align-items: center;
  gap: 8px;
}

.lottery-banner__tip {
  font-size: 13px;
}

.lottery-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 340px;
  gap: 16px;
  align-items: start;
}

@media (max-width: 1100px) {
  .lottery-layout {
    grid-template-columns: minmax(0, 1fr);
  }
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.search-bar {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 14px;
}

.course-list {
  min-height: 200px;
}

.course-row {
  display: flex;
  gap: 16px;
  padding: 14px 16px;
  border: 1px solid #ebeef5;
  border-radius: 8px;
  margin-bottom: 12px;
  transition: box-shadow 0.2s;
}

.course-row:hover {
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.06);
}

.course-row--blocked {
  background: #fafafa;
  color: #909399;
}

.course-row__main {
  flex: 1;
  min-width: 0;
}

.course-row__title {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.course-row__name {
  font-size: 15px;
  font-weight: 600;
  color: #303133;
}

.course-row--blocked .course-row__name {
  color: #909399;
}

.course-row__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 14px;
  margin-top: 8px;
  font-size: 12px;
  color: #606266;
}

.course-row__meta span {
  display: inline-flex;
  align-items: center;
  gap: 3px;
}

.course-row__schedule {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-top: 6px;
  font-size: 12px;
  color: #909399;
}

.course-row__block,
.course-row__warn {
  display: flex;
  align-items: flex-start;
  gap: 4px;
  margin-top: 6px;
  font-size: 12px;
}

.course-row__block {
  color: #f56c6c;
}

.course-row__warn {
  color: #e6a23c;
}

.course-row__actions {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  justify-content: center;
  gap: 6px;
  flex-shrink: 0;
}

.pagination-wrapper {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}

.lottery-side {
  position: sticky;
  top: 12px;
}

.lottery-side__hint {
  font-size: 12px;
  color: #909399;
}

.lottery-side__hint--center {
  text-align: center;
  margin-top: 8px;
}

.wish-item {
  padding: 10px 12px;
  border: 1px solid #ebeef5;
  border-radius: 8px;
  margin-bottom: 10px;
}

.wish-item__head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.wish-item__order {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: #409eff;
  color: #fff;
  font-size: 12px;
  flex-shrink: 0;
}

.wish-item__name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  font-weight: 600;
}

.wish-item__row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
}

.wish-item__label {
  font-size: 12px;
  color: #909399;
}

.wish-item__credit {
  margin-left: auto;
  font-size: 12px;
  color: #909399;
}

.wish-item__warn {
  display: flex;
  gap: 4px;
  margin-top: 6px;
  font-size: 12px;
  color: #e6a23c;
}

.points-bar {
  display: flex;
  justify-content: space-between;
  padding: 8px 0;
  font-size: 12px;
  color: #606266;
  border-top: 1px dashed #ebeef5;
}

.credit-alert {
  margin: 8px 0;
}

.submit-button {
  width: 100%;
  margin-top: 8px;
}

.text-danger {
  color: #f56c6c;
}
</style>
