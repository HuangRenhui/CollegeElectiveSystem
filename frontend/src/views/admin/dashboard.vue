<template>
  <div class="page-container">
    <!--
      抢课通道：管理员概览页就是 /admin/dashboard（/dashboard 只服务学生与教师），
      因此开通/关闭抢课的入口必须放在这里，否则管理员登录后找不到开关。
    -->
    <el-card shadow="never" class="switch-card">
      <div class="switch-bar">
        <div class="switch-bar__left">
          <!-- 标签反映「学生当前能否真正选课」，而不是 Redis 开关的原始值，避免与学生端提示矛盾 -->
          <el-tag :type="switchTagType" size="large" effect="dark">
            抢课通道：{{ switchTagText }}
          </el-tag>
          <span class="text-muted switch-bar__time">
            选课时间：
            <template v-if="appStore.currentSemester?.selectStartTime || appStore.currentSemester?.selectEndTime">
              {{ formatDateTime(appStore.currentSemester.selectStartTime) }}
              至 {{ formatDateTime(appStore.currentSemester.selectEndTime) }}
            </template>
            <template v-else>未配置</template>
          </span>
        </div>
        <div class="switch-bar__right">
          <el-button
            :type="switchOn ? 'danger' : 'success'"
            :loading="switchLoading"
            @click="toggleSwitch"
          >
            {{ switchOn ? '关闭抢课' : '开通抢课' }}
          </el-button>
          <el-button type="primary" @click="openPreload">预热选课缓存</el-button>
          <el-button @click="openSync">同步选课人数</el-button>
          <el-button @click="$router.push('/admin/semesters')">设置选课时间</el-button>
        </div>
      </div>
      <p class="switch-card__tip" :class="{ 'is-blocked': !switchStatus.open }">
        <template v-if="switchStatus.open">
          开放抢课前建议先执行「预热选课缓存」；如发现余量与实际选课人数不一致，可执行「同步选课人数」校正。
        </template>
        <template v-else>
          学生端当前不可选课：{{ switchStatus.closeReason || '原因未知' }}
          <template v-if="switchStatus.switchOn">（开关为开启，但选课条件尚未全部满足）</template>
        </template>
      </p>
    </el-card>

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
              <el-tag size="small" type="info" effect="plain">按课程数量统计</el-tag>
            </div>
          </template>
          <div ref="deptChartRef" class="chart"></div>
        </el-card>
      </el-col>
      <el-col :lg="12">
        <el-card shadow="never" v-loading="loading">
          <template #header>
            <div class="card-header">
              <span>成绩分布</span>
              <el-tag size="small" type="info" effect="plain">按总评分数段统计</el-tag>
            </div>
          </template>
          <div ref="scoreChartRef" class="chart"></div>
        </el-card>
      </el-col>
    </el-row>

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

    <!-- 缓存预热弹窗：与公共首页的快捷操作同源，都在抢课开启前执行 -->
    <el-dialog v-model="preloadVisible" title="预热选课缓存" width="520px" :close-on-click-modal="false">
      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="预热说明"
        description="将所选学期课程的余量与已选学生名单写入缓存，用于提升抢课期间的响应速度。建议在每日开放选课前执行一次。"
      />

      <el-form label-width="90px" class="mt-16">
        <el-form-item label="目标学期">
          <el-select v-model="preloadSemesterId" placeholder="请选择学期" clearable style="width: 100%">
            <el-option v-for="s in semesters" :key="s.id" :label="s.semesterName" :value="s.id" />
          </el-select>
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="preloadVisible = false">取消</el-button>
        <el-button type="primary" :loading="preloading" @click="doPreload">开始预热</el-button>
      </template>
    </el-dialog>

    <!-- 同步选课人数弹窗 -->
    <el-dialog v-model="syncVisible" title="同步选课人数" width="520px" :close-on-click-modal="false">
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        title="同步说明"
        description="将按选课记录重新统计各课程的已选人数，并写回课程的已选人数字段。当页面显示的名额与实际人数不一致时使用。"
      />
      <p class="text-muted mt-16">同步过程可能耗时较长，请勿重复提交。</p>

      <template #footer>
        <el-button @click="syncVisible = false">取消</el-button>
        <el-button type="primary" :loading="syncing" @click="doSync">确定同步</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import * as echarts from 'echarts'
import {
  getStatistics, getSelectionSwitchStatus, switchSelection, preloadCourseCache, syncSelectionCount
} from '@/api/admin'
import { listSemesterOptions } from '@/api/common'
import { useAppStore } from '@/store/modules/app'

defineOptions({ name: 'AdminDashboard' })

const appStore = useAppStore()
const loading = ref(false)
const statistics = reactive({})
const deptChartRef = ref()
const scoreChartRef = ref()

/** Redis 动态开关的原始状态：只用于决定按钮是「开通抢课」还是「关闭抢课」 */
const switchOn = ref(true)
/**
 * 综合状态：Redis 开关 + 配置开关 + 学期状态 + 选课时间窗口。
 * 学生端按同一套条件判断能否选课，这里展示 open 才不会出现「管理端开启、学生端关闭」的矛盾。
 */
const switchStatus = reactive({
  switchOn: true,
  configEnabled: true,
  inPeriod: true,
  open: true,
  closeReason: ''
})
/** 状态标签：真正可选才算「已开启」，开关开着但条件不满足时明确标为「未生效」 */
const switchTagType = computed(() => {
  if (switchStatus.open) return 'success'
  return switchStatus.switchOn ? 'warning' : 'danger'
})
const switchTagText = computed(() => {
  if (switchStatus.open) return '已开启'
  return switchStatus.switchOn ? '已开启（未生效）' : '已关闭'
})
const switchLoading = ref(false)
const preloading = ref(false)
const syncing = ref(false)
const preloadVisible = ref(false)
const syncVisible = ref(false)
const preloadSemesterId = ref(null)
const semesters = ref([])

/** 后端时间形如 2026-08-20 08:00:00，这里截到分钟展示 */
function formatDateTime(value) {
  return value ? String(value).slice(0, 16) : '-'
}

let deptChart = null
let scoreChart = null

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
  await Promise.all([loadData(), loadSwitch(), loadSemesters()])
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
    const { data } = await getStatistics({ semesterId: appStore.currentSemester?.id })
    Object.assign(statistics, data || {})
    await nextTick()
    renderCharts()
  } catch {
    // 错误已由拦截器提示
  } finally {
    loading.value = false
  }
}

// ==================== 抢课通道 ====================

/**
 * 读取通道状态。
 * 用综合状态接口而不是原始开关：学生端是按「学期状态 + 选课时间窗口」判断的，
 * 只看 Redis 开关会显示「管理端开启中、学生端通道关闭」的矛盾。
 */
async function loadSwitch() {
  try {
    const { data } = await getSelectionSwitchStatus()
    Object.assign(switchStatus, data || {})
    switchOn.value = data?.switchOn !== false
  } catch {
    // 读取失败保持默认开启，避免误显示为「已关闭」误导管理员
  }
}

async function toggleSwitch() {
  const next = switchOn.value ? 'off' : 'on'
  // 取消会 reject，必须捕获，否则关闭动作会变成未处理的 Promise 异常
  try {
    await ElMessageBox.confirm(
      next === 'on'
        ? '开通后学生即可提交选课申请，确定开通抢课通道吗？'
        : '关闭后学生将无法提交选课申请，确定关闭抢课通道吗？',
      next === 'on' ? '开通抢课确认' : '关闭抢课确认',
      { type: 'warning', confirmButtonText: next === 'on' ? '确定开通' : '确定关闭' }
    )
  } catch {
    return
  }

  switchLoading.value = true
  try {
    await switchSelection(next)
    // 重新拉取综合状态：开关虽已开通，若不在选课时间窗口内仍要显示「未生效」及原因
    await loadSwitch()
    ElMessage.success(next === 'on' ? '抢课通道已开通' : '抢课通道已关闭')
  } catch {
    // 失败原因已由拦截器提示，状态保持不变
  } finally {
    switchLoading.value = false
  }
}

async function loadSemesters() {
  try {
    const { data } = await listSemesterOptions()
    semesters.value = data || []
    const current = (data || []).find((item) => item.isCurrent === 1)
    preloadSemesterId.value = current ? current.id : (appStore.currentSemester?.id || null)
  } catch {
    semesters.value = []
  }
}

function openPreload() {
  preloadSemesterId.value = preloadSemesterId.value || appStore.currentSemester?.id || null
  preloadVisible.value = true
}

async function doPreload() {
  preloading.value = true
  try {
    await preloadCourseCache(preloadSemesterId.value || appStore.currentSemester?.id)
    preloadVisible.value = false
    ElMessage.success('选课缓存预热完成')
  } catch {
    // 执行失败已由拦截器提示，保留弹窗便于调整后重试
  } finally {
    preloading.value = false
  }
}

function openSync() {
  syncVisible.value = true
}

async function doSync() {
  syncing.value = true
  try {
    await syncSelectionCount()
    syncVisible.value = false
    ElMessage.success('选课人数同步完成')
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
/* 抢课通道卡片：左侧状态与选课时间、右侧操作按钮，窄屏自动换行 */
.switch-card {
  margin-bottom: 0;

  &__tip {
    margin: 10px 0 0;
    font-size: 12px;
    color: var(--el-text-color-secondary);

    /* 通道未生效时用警示色，让「开关开着但学生选不了」一眼可见 */
    &.is-blocked {
      color: var(--el-color-warning);
    }
  }
}

.switch-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;

  &__left {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 12px;
  }

  &__time {
    font-size: 13px;
  }

  &__right {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;

    /* 相邻按钮自带 margin-left，换行后会出现错位缩进 */
    :deep(.el-button + .el-button) {
      margin-left: 0;
    }
  }
}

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

.stat-row {
  margin-bottom: 0;
}

.chart {
  height: 300px;
}

.mt-16 {
  margin-top: 16px;
}
</style>
