<template>
  <div class="page-container dashboard-page">
    <el-row :gutter="16" class="stat-row">
      <el-col v-for="item in statCards" :key="item.label" :xs="12" :sm="8" :md="4">
        <el-card shadow="hover" class="stat-card">
          <el-icon :size="32" :color="item.color"><component :is="item.icon" /></el-icon>
          <div class="stat-card__body">
            <div class="stat-card__value">{{ item.value }}</div>
            <div class="stat-card__label">{{ item.label }}</div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="16" class="mt-16">
      <el-col :lg="12">
        <el-card shadow="never" v-loading="loading">
          <template #header>
            <div class="card-header">
              <span>各院系开课分布</span>
              <div class="card-header__right">
                <el-tag size="small" type="info" effect="plain">按课程数量统计</el-tag>
                <el-button
                  link
                  :icon="chartsCollapsed ? ArrowDown : ArrowUp"
                  :title="chartsCollapsed ? '展开' : '收起'"
                  @click="toggleCharts"
                />
              </div>
            </div>
          </template>
          <div v-show="!chartsCollapsed" ref="deptChartRef" class="chart"></div>
        </el-card>
      </el-col>
      <el-col :lg="12">
        <el-card shadow="never" v-loading="loading">
          <template #header>
            <div class="card-header">
              <span>成绩分布</span>
              <div class="card-header__right">
                <el-tag size="small" type="info" effect="plain">按总评分数段统计</el-tag>
                <el-button
                  link
                  :icon="chartsCollapsed ? ArrowDown : ArrowUp"
                  :title="chartsCollapsed ? '展开' : '收起'"
                  @click="toggleCharts"
                />
              </div>
            </div>
          </template>
          <div v-show="!chartsCollapsed" ref="scoreChartRef" class="chart"></div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 选课开关与快捷操作：管理员进概览页即可看到填报阶段与通道状态，不必再切到学期设置页 -->
    <el-card shadow="never" class="mt-16">
      <template #header>
        <div class="card-header">
          <span>选课开关与快捷操作</span>
          <el-tag :type="switchOn ? 'success' : 'danger'" size="small" effect="plain">
            选课通道：{{ switchOn ? '已开启' : '已关闭' }}
          </el-tag>
        </div>
      </template>

      <!-- 阶段提示与填报时间合并为一个信息块：避免上下两块独立圆角卡片割裂 -->
      <div class="selection-status" :class="`is-${phaseAlertType}`">
        <el-alert
          v-if="selection.phase.value !== 'unset'"
          class="selection-status__alert"
          :type="phaseAlertType"
          :closable="false"
          show-icon
        >
          <template #title>
            <div class="selection-banner__title">
              <span>{{ selection.phaseText.value }}</span>
              <el-tag v-if="!selection.isOpen.value" :type="selection.phaseTagType.value" size="small" effect="dark">
                {{ selection.countdownText.value }}
              </el-tag>
            </div>
          </template>
          <div>{{ selection.tipText.value }}</div>
        </el-alert>

        <!-- 填报窗口直接显示在这里，省得再跳到「学期与选课设置」页面查看 -->
        <div class="switch-time">
          <span class="text-muted">志愿填报时间</span>
          <template v-if="fillStart || fillEnd">
            <el-tag size="small" effect="plain">{{ formatDateTime(fillStart) }}</el-tag>
            <span class="switch-time__sep">至</span>
            <el-tag size="small" effect="plain">{{ formatDateTime(fillEnd) }}</el-tag>
          </template>
          <el-tag v-else size="small" type="info" effect="plain">未配置</el-tag>
          <el-button link type="primary" size="small" @click="openTimeDialog">
            {{ fillStart || fillEnd ? '修改' : '设置' }}
          </el-button>
        </div>
      </div>

      <el-space wrap size="large">
        <el-button :type="switchOn ? 'danger' : 'success'" @click="toggleSwitch">
          {{ switchOn ? '关闭选课' : '开启选课' }}
        </el-button>
        <el-button @click="openSync">重算选课人数</el-button>
        <!-- 操作说明改为悬浮提示：默认不占版面，鼠标移到图标上再展开 -->
        <el-tooltip placement="top" :show-after="200">
          <template #content>
            <div style="max-width: 320px; line-height: 1.6;">
              本系统采用「志愿填报 + 抽签」分配名额，名额在抽签时一次性写定；
              如发现页面显示的名额与实际人数不一致，可执行「重算选课人数」进行校正。
            </div>
          </template>
          <el-icon class="op-tip" aria-label="操作说明"><InfoFilled /></el-icon>
        </el-tooltip>
      </el-space>
    </el-card>

    <el-card shadow="never" class="mt-16" v-loading="loading">
      <template #header>
        <div class="card-header">
          <span>热门课程排行 TOP 10</span>
          <el-button link type="primary" @click="loadData">刷新</el-button>
        </div>
      </template>
      <el-table :data="statistics.hotCourses || []" stripe empty-text="暂无数据">
        <el-table-column type="index" label="排名" width="70" />
        <el-table-column prop="courseName" label="课程名称" min-width="180" show-overflow-tooltip />
        <el-table-column prop="teacherName" label="授课教师" width="120" />
        <el-table-column label="选课情况" width="200">
          <template #default="{ row }">
            {{ row.selectedCount }} / {{ row.maxCapacity }}
            <el-progress
              :percentage="Number(row.rate) || 0"
              :stroke-width="8"
              :status="Number(row.rate) >= 100 ? 'exception' : undefined"
              style="margin-top: 4px"
            />
          </template>
        </el-table-column>
        <el-table-column label="选课率" width="110" align="center">
          <template #default="{ row }">
            <el-tag :type="rateTag(Number(row.rate))" effect="dark">{{ row.rate }}%</el-tag>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- 重算选课人数弹窗 -->
    <el-dialog v-model="syncVisible" title="重算选课人数" width="520px" :close-on-click-modal="false">
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        title="重算说明"
        description="将按选课记录重新统计各课程的已选人数，并写回课程的已选人数字段。当页面显示的名额与实际人数不一致时使用。"
      />
      <p class="text-muted mt-16">重算过程可能耗时较长，请勿重复提交。</p>

      <template #footer>
        <el-button @click="syncVisible = false">取消</el-button>
        <el-button type="primary" :loading="syncing" @click="doSync">确定重算</el-button>
      </template>
    </el-dialog>

    <!-- 设置填报时间：直接在这里改，不再跳转学期管理页 -->
    <el-dialog
      v-model="timeVisible"
      title="设置志愿填报时间"
      width="520px"
      :close-on-click-modal="false"
    >
      <el-form label-width="88px">
        <el-form-item label="学期">
          <span>{{ appStore.currentSemester?.semesterName || '未选择' }}</span>
        </el-form-item>
        <el-form-item label="开始时间">
          <el-date-picker
            v-model="timeForm.start"
            type="datetime"
            value-format="YYYY-MM-DD HH:mm:ss"
            :disabled="!canEditStart"
            placeholder="选择开始时间"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="截止时间">
          <el-date-picker
            v-model="timeForm.end"
            type="datetime"
            value-format="YYYY-MM-DD HH:mm:ss"
            placeholder="选择截止时间"
            style="width: 100%"
          />
        </el-form-item>
      </el-form>

      <el-alert
        v-if="phaseBlocked"
        type="warning"
        :closable="false"
        show-icon
        :title="phaseBlockedTip"
      />
      <el-alert
        v-else-if="!canEditStart"
        type="info"
        :closable="false"
        show-icon
        title="本轮已开始填报，只能调整截止时间；如需修改开始时间，请先在抽签管理提前截止。"
      />

      <template #footer>
        <el-button @click="timeVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="timeSaving"
          :disabled="phaseBlocked"
          @click="saveTime"
        >
          保存
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import * as echarts from 'echarts'
import { ArrowDown, ArrowUp, InfoFilled } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getStatistics, getSelectionSwitch, switchSelection, syncSelectionCount } from '@/api/admin'
import { getAdminLotteryStatus, openLotteryR1, updateLotteryWishEnd } from '@/api/lottery'
import { useAppStore } from '@/store/modules/app'
import { useSelectionCountdown } from '@/utils/useSelectionCountdown'

defineOptions({ name: 'AdminDashboard' })

const appStore = useAppStore()
const loading = ref(false)
const statistics = reactive({})
const deptChartRef = ref()
const scoreChartRef = ref()

const switchOn = ref(true)
const syncing = ref(false)
const syncVisible = ref(false)

// 设置填报时间弹窗
const timeVisible = ref(false)
const timeSaving = ref(false)
/** 当前学期抽签阶段：IDLE 表示尚未开启 R1，只能新建；COLLECTING 只能改截止时间 */
const lotteryPhase = ref('')
const timeForm = reactive({ start: '', end: '' })

// 图表折叠：两张图同收同展，避免只收一个时另一张仍占满高度、页面留白割裂
const chartsCollapsed = ref(false)

let deptChart = null
let scoreChart = null

/** 填报阶段与倒计时，判定口径与学生首页一致 */
const selection = useSelectionCountdown(computed(() => appStore.currentSemester))

/** 阶段提示的语义色：开启=成功、未开始=警告、其余=信息 */
const phaseAlertType = computed(() => {
  if (selection.phase.value === 'unset') return 'info'
  if (selection.isOpen.value) return 'success'
  return selection.phase.value === 'before' ? 'warning' : 'info'
})

/** 填报开始 / 截止：优先取抽签字段，旧学期回退 select_* */
const fillStart = computed(() =>
  appStore.currentSemester?.wishStartTime || appStore.currentSemester?.selectStartTime)
const fillEnd = computed(() =>
  appStore.currentSemester?.wishEndTime || appStore.currentSemester?.selectEndTime)

/** 后端返回的时间形如 2026-08-20 08:00:00，这里截到分钟展示 */
function formatDateTime(value) {
  return value ? String(value).slice(0, 16) : '-'
}

const LOTTERY_PHASE_TEXT = {
  R1_LOCKED: '第一轮已截止待抽签',
  R1_DRAWING: '第一轮抽签中',
  R1_PUBLISHED: '第一轮已公布',
  R2_LOCKED: '第二轮已截止待抽签',
  R2_DRAWING: '第二轮抽签中',
  R2_PUBLISHED: '第二轮已公布',
  CLOSED: '已结束选课'
}

/** 只有尚未开启过任何一轮时才能连开始时间一起设置 */
const canEditStart = computed(() => !lotteryPhase.value || lotteryPhase.value === 'IDLE')
/** 已截止待抽签 / 已公布 / 已结束等阶段不允许在这里改时间 */
const phaseBlocked = computed(
  () => !!lotteryPhase.value && !['IDLE', 'R1_COLLECTING', 'R2_COLLECTING'].includes(lotteryPhase.value)
)
const phaseBlockedTip = computed(
  () => `当前阶段为「${LOTTERY_PHASE_TEXT[lotteryPhase.value] || lotteryPhase.value}」，不能直接修改填报时间，请到「抽签管理」处理。`
)

/** 打开弹窗：先读真实阶段，决定只能改截止时间还是可以新建一轮 */
async function openTimeDialog() {
  const semester = appStore.currentSemester
  if (!semester?.id) {
    ElMessage.warning('未获取到当前学期，请先在学期管理中设置当前学期')
    return
  }
  timeForm.start = fillStart.value || ''
  timeForm.end = fillEnd.value || ''
  lotteryPhase.value = ''
  try {
    const { data } = await getAdminLotteryStatus(semester.id)
    lotteryPhase.value = data?.phase || 'IDLE'
  } catch {
    // 旧学期未接入抽签时接口可能报错，按「尚未开启」处理
    lotteryPhase.value = 'IDLE'
  }
  timeVisible.value = true
}

async function saveTime() {
  if (!timeForm.end) {
    ElMessage.warning('请选择截止时间')
    return
  }
  if (canEditStart.value && !timeForm.start) {
    ElMessage.warning('请选择开始时间')
    return
  }
  if (timeForm.start && timeForm.end && timeForm.start >= timeForm.end) {
    ElMessage.warning('截止时间必须晚于开始时间')
    return
  }
  const semester = appStore.currentSemester
  // 后端接受 ISO 时间（yyyy-MM-ddTHH:mm:ss），日期组件给的是空格分隔
  const toIso = (value) => (value ? String(value).replace(' ', 'T') : value)
  timeSaving.value = true
  try {
    if (canEditStart.value) {
      await openLotteryR1(semester.id, {
        wishStart: toIso(timeForm.start),
        wishEnd: toIso(timeForm.end)
      })
    } else {
      // 已开始填报时只允许调整截止时间（不能改阶段、不能改开始时间）
      await updateLotteryWishEnd(semester.id, { wishEnd: toIso(timeForm.end) })
    }
    appStore.setCurrentSemester({
      ...semester,
      wishStartTime: timeForm.start || semester.wishStartTime,
      wishEndTime: timeForm.end
    })
    timeVisible.value = false
    ElMessage.success('填报时间已更新')
    await loadData()
  } catch {
    // 错误已由拦截器提示
  } finally {
    timeSaving.value = false
  }
}

function toggleCharts() {
  chartsCollapsed.value = !chartsCollapsed.value
  if (!chartsCollapsed.value) {
    nextTick(() => {
      deptChart?.resize()
      scoreChart?.resize()
    })
  }
}

const statCards = computed(() => [
  { label: '学生总数', value: statistics.studentCount ?? 0, icon: 'User', color: '#409eff' },
  { label: '教师总数', value: statistics.teacherCount ?? 0, icon: 'Avatar', color: '#67c23a' },
  { label: '课程总数', value: statistics.courseCount ?? 0, icon: 'Notebook', color: '#e6a23c' },
  { label: '选课记录', value: statistics.selectionCount ?? 0, icon: 'List', color: '#f56c6c' },
  { label: '院系数量', value: statistics.deptCount ?? 0, icon: 'OfficeBuilding', color: '#909399' },
  { label: '本学期开课', value: statistics.currentSemesterCourseCount ?? 0, icon: 'Calendar', color: '#8e44ad' }
])

function rateTag(rate) {
  if (rate >= 100) return 'danger'
  if (rate >= 80) return 'warning'
  if (rate >= 50) return 'primary'
  return 'success'
}

onMounted(async () => {
  await loadData()
  window.addEventListener('resize', resizeCharts)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', resizeCharts)
  deptChart?.dispose()
  scoreChart?.dispose()
})

watch(
  () => appStore.currentSemester,
  () => loadData()
)

async function loadData() {
  loading.value = true
  try {
    const [statRes, switchRes] = await Promise.all([
      getStatistics({ semesterId: appStore.currentSemester?.id }),
      getSelectionSwitch()
    ])
    Object.assign(statistics, statRes.data || {})
    switchOn.value = switchRes.data !== 'off'
    await nextTick()
    renderCharts()
  } catch {
    // 错误已由拦截器提示
  } finally {
    loading.value = false
  }
}

/** 开启 / 关闭填报通道：二次确认后再提交，避免误触导致学生无法提交志愿 */
async function toggleSwitch() {
  const next = switchOn.value ? 'off' : 'on'
  await ElMessageBox.confirm(
    next === 'on'
      ? '开启后学生即可提交志愿，确定开启填报通道吗？'
      : '关闭后学生将无法提交志愿，确定关闭填报通道吗？',
    next === 'on' ? '开启填报确认' : '关闭填报确认',
    { type: 'warning', confirmButtonText: next === 'on' ? '确定开启' : '确定关闭' }
  )
  await switchSelection(next)
  switchOn.value = next === 'on'
  ElMessage.success(next === 'on' ? '填报通道已开启' : '填报通道已关闭')
}

function openSync() {
  syncVisible.value = true
}

async function doSync() {
  syncing.value = true
  try {
    await syncSelectionCount()
    syncVisible.value = false
    ElMessage.success('选课人数重算完成')
    await loadData()
  } catch {
    // 执行失败已由拦截器提示
  } finally {
    syncing.value = false
  }
}

function renderCharts() {
  // 院系分布
  if (deptChartRef.value) {
    deptChart = deptChart || echarts.init(deptChartRef.value)
    const deptData = statistics.deptDistribution || []
    deptChart.setOption({
      tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
      grid: { left: '3%', right: '6%', bottom: '3%', top: 20, containLabel: true },
      xAxis: { type: 'value', name: '开课数', minInterval: 1 },
      yAxis: {
        type: 'category',
        data: deptData.map((item) => item.name),
        axisLabel: { formatter: (value) => (value.length > 10 ? `${value.slice(0, 10)}…` : value) }
      },
      series: [
        {
          name: '课程数',
          type: 'bar',
          data: deptData.map((item) => item.value),
          itemStyle: { color: '#409eff', borderRadius: [0, 4, 4, 0] },
          barMaxWidth: 24,
          label: { show: true, position: 'right' }
        }
      ]
    }, true)
    deptChart.resize()
  }

  // 成绩分布
  if (scoreChartRef.value) {
    scoreChart = scoreChart || echarts.init(scoreChartRef.value)
    const scoreData = statistics.scoreDistribution || []
    scoreChart.setOption({
      tooltip: { trigger: 'item', formatter: '{b}: {c} 人 ({d}%)' },
      legend: { bottom: 0, icon: 'circle' },
      color: ['#67c23a', '#409eff', '#e6a23c', '#f56c6c', '#909399'],
      series: [
        {
          name: '成绩分布',
          type: 'pie',
          radius: ['42%', '68%'],
          center: ['50%', '45%'],
          avoidLabelOverlap: true,
          label: { formatter: '{b}\n{c} 人' },
          data: scoreData.map((item) => ({ name: item.name, value: item.value }))
        }
      ]
    }, true)
    scoreChart.resize()
  }
}

function resizeCharts() {
  deptChart?.resize()
  scoreChart?.resize()
}
</script>

<style lang="scss" scoped>
.stat-card {
  :deep(.el-card__body) {
    display: flex;
    align-items: center;
    gap: 14px;
  }

  &__value {
    font-size: 23px;
    font-weight: 700;
    line-height: 1.2;
    color: #1f2d3d;
  }

  &__label {
    font-size: 13px;
    color: #909399;
  }
}

/* 内容超高时保持各区块自身高度，让内容区出现滚动条，而不是把图表/表格压扁裁切 */
.page-container.dashboard-page {
  > .el-row,
  > .el-card {
    flex: 0 0 auto;
  }
}

.stat-row {
  margin-bottom: 0;
}

/* 填报阶段提示 */
.selection-banner__title {
  display: flex;
  align-items: center;
  gap: 10px;
}

/* 阶段提示 + 填报时间：外框统一，内部不再各自成块 */
.selection-status {
  margin-bottom: 14px;
  overflow: hidden;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;

  &.is-success {
    background: var(--el-color-success-light-9);
    border-color: var(--el-color-success-light-7);
  }

  &.is-warning {
    background: var(--el-color-warning-light-9);
    border-color: var(--el-color-warning-light-7);
  }

  &.is-info {
    background: var(--el-fill-color-lighter);
  }

  :deep(.el-alert) {
    padding: 12px 14px 2px;
    background: transparent;
  }
}

/* 填报时间展示行：与上方提示同处一个外框 */
.switch-time {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  padding: 6px 14px 12px;
  font-size: 13px;

  &__sep {
    color: var(--el-text-color-secondary);
  }
}

/* 「操作说明」悬浮提示入口 */
.op-tip {
  font-size: 16px;
  color: var(--el-text-color-secondary);
  cursor: help;
  vertical-align: middle;

  &:hover {
    color: var(--el-color-primary);
  }
}

.chart {
  height: 300px;
}

.card-header__right {
  display: flex;
  align-items: center;
  gap: 8px;
}

.mt-16 {
  margin-top: 16px;
}
</style>
