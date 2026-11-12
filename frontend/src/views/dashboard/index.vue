<template>
  <div class="page-container dashboard-page">
    <!-- 欢迎横幅：登录后展示 5 秒自动收起，把空间让给下方数据 -->
    <el-collapse-transition>
      <el-card v-show="showWelcome" class="welcome-card" shadow="never">
        <div class="welcome-card__content">
          <el-avatar :size="62" :src="userStore.userInfo.avatar">
            {{ userStore.realName?.charAt(0) || 'U' }}
          </el-avatar>
          <div class="welcome-card__info">
            <h2>{{ greeting }}，{{ userStore.realName }}！</h2>
            <p class="text-muted">
              <el-tag :type="roleTagType" size="small" effect="dark">{{ roleText }}</el-tag>
              <span v-if="userStore.userInfo.stuNo">学号：{{ userStore.userInfo.stuNo }}</span>
              <span v-if="userStore.userInfo.teacherNo">工号：{{ userStore.userInfo.teacherNo }}</span>
              <span v-if="userStore.userInfo.className">班级：{{ userStore.userInfo.className }}</span>
              <span v-if="userStore.userInfo.deptName">院系：{{ userStore.userInfo.deptName }}</span>
            </p>
          </div>
        </div>
      </el-card>
    </el-collapse-transition>

    <!-- 学生概览 -->
    <template v-if="userStore.isStudent">
      <!-- 选课倒计时提醒 -->
      <el-alert
        v-if="selection.phase.value !== 'unset'"
        class="selection-banner"
        :type="selection.isOpen.value ? 'success' : selection.phase.value === 'before' ? 'warning' : 'info'"
        :closable="false"
        show-icon
      >
        <template #title>
          <div class="selection-banner__title">
            <span>{{ selection.phaseText.value }}</span>
            <el-tag v-if="!selection.isOpen.value" :type="selection.phaseTagType.value" size="small" effect="dark">
              {{ selection.countdownText.value }}
            </el-tag>
            <!-- 本项目为实时抢课模式：窗口开启时直接进入选课中心，没有志愿填报环节 -->
            <el-button
              v-if="selection.canSelect.value"
              type="primary"
              size="small"
              @click="$router.push('/student/courses')"
            >
              去选课
            </el-button>
          </div>
        </template>
        <div>{{ selection.tipText.value }}</div>
      </el-alert>

      <el-row :gutter="16" class="stat-row">
        <el-col :xs="12" :sm="6" v-for="item in studentStats" :key="item.label">
          <el-card shadow="hover" class="stat-card">
            <el-icon :size="30" :color="item.color"><component :is="item.icon" /></el-icon>
            <div class="stat-card__body">
              <div class="stat-card__value">{{ item.value }}</div>
              <div class="stat-card__label">{{ item.label }}</div>
            </div>
          </el-card>
        </el-col>
      </el-row>

      <el-row :gutter="16">
        <el-col :lg="14">
          <el-card shadow="never" class="mt-16">
            <template #header><span>本学期已选课程</span></template>
            <el-table :data="mySelections" size="small" v-loading="loading" empty-text="暂无选课记录">
              <el-table-column prop="courseCode" label="课程编号" width="110" />
              <el-table-column prop="courseName" label="课程名称" min-width="150" show-overflow-tooltip />
              <el-table-column prop="teacherName" label="教师" width="90" />
              <el-table-column prop="credit" label="学分" width="70" />
              <el-table-column prop="selectTime" label="选课时间" width="150" />
            </el-table>
          </el-card>
        </el-col>
        <el-col :lg="10">
          <el-card shadow="never" class="mt-16">
            <template #header><span>最新公告</span></template>
            <el-empty v-if="!appStore.notices.length" description="暂无公告" :image-size="80" />
            <ul v-else class="notice-list">
              <li v-for="notice in appStore.notices.slice(0, 6)" :key="notice.id">
                <el-tag size="small" :type="noticeType(notice.noticeType)" effect="plain">
                  {{ noticeTypeText(notice.noticeType) }}
                </el-tag>
                <span class="notice-list__title">{{ notice.title }}</span>
              </li>
            </ul>
          </el-card>
        </el-col>
      </el-row>
    </template>

    <!-- 教师概览 -->
    <template v-else-if="userStore.isTeacher">
      <el-row :gutter="16" class="stat-row">
        <el-col :xs="12" :sm="6" v-for="item in teacherStats" :key="item.label">
          <el-card shadow="hover" class="stat-card">
            <el-icon :size="30" :color="item.color"><component :is="item.icon" /></el-icon>
            <div class="stat-card__body">
              <div class="stat-card__value">{{ item.value }}</div>
              <div class="stat-card__label">{{ item.label }}</div>
            </div>
          </el-card>
        </el-col>
      </el-row>
      <el-card shadow="never" class="mt-16">
        <template #header><span>我的授课课程</span></template>
        <el-table :data="myCourses" size="small" v-loading="loading" empty-text="本学期暂无授课">
          <el-table-column prop="courseCode" label="课程编号" width="110" />
          <el-table-column prop="courseName" label="课程名称" min-width="160" />
          <el-table-column prop="courseType" label="类型" width="100">
            <template #default="{ row }">{{ courseTypeText(row.courseType) }}</template>
          </el-table-column>
          <el-table-column label="选课情况" width="180">
            <template #default="{ row }">
              {{ row.selectedCount }} / {{ row.maxCapacity }} 人
              <el-progress
                :percentage="capacityPercent(row)"
                :stroke-width="6"
                :status="capacityPercent(row) >= 100 ? 'exception' : undefined"
                style="margin-top: 4px"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="150">
            <template #default="{ row }">
              <el-button link type="primary" @click="$router.push(`/teacher/grades/${row.id}`)">录入成绩</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-card>
    </template>
  </div>
</template>

<script setup>
import { computed, onActivated, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useAppStore } from '@/store/modules/app'
import { useUserStore, WELCOME_ONCE_KEY } from '@/store/modules/user'
import { listMySelections, getMyGradeReport } from '@/api/student'
import { listMyCourses } from '@/api/teacher'
import { getCurrentSemester } from '@/api/common'
import { useSelectionCountdown } from '@/utils/useSelectionCountdown'
import { courseTypeText, noticeTypeText } from '@/utils/dict'

const appStore = useAppStore()
const userStore = useUserStore()

// 欢迎横幅：仅登录后的首次首页访问展示，2 秒后自动收起；刷新或再次进入都不再出现
const welcomePending = sessionStorage.getItem(WELCOME_ONCE_KEY) === '1'
if (welcomePending) sessionStorage.removeItem(WELCOME_ONCE_KEY)
const showWelcome = ref(welcomePending)
const WELCOME_VISIBLE_MS = 2000
let welcomeTimer = null

/** 学生填报窗口倒计时（仅学生角色使用） */
const selection = useSelectionCountdown(computed(() => appStore.currentSemester))

const loading = ref(false)
const mySelections = ref([])
const myCourses = ref([])
const studentSummary = reactive({ totalCredit: 0, earnedCredit: 0, averageScore: 0, courseCount: 0 })

const greeting = computed(() => {
  const hour = new Date().getHours()
  if (hour < 6) return '夜深了'
  if (hour < 12) return '早上好'
  if (hour < 14) return '中午好'
  if (hour < 18) return '下午好'
  return '晚上好'
})

const roleText = computed(() => ({ STUDENT: '学生', TEACHER: '教师', ADMIN: '管理员' }[userStore.role] || ''))
const roleTagType = computed(() => ({ STUDENT: 'success', TEACHER: 'warning', ADMIN: 'danger' }[userStore.role] || 'info'))

const studentStats = computed(() => [
  { label: '已选课程', value: studentSummary.courseCount, icon: 'Notebook', color: '#409eff' },
  { label: '已获学分', value: studentSummary.earnedCredit, icon: 'Trophy', color: '#67c23a' },
  { label: '平均成绩', value: studentSummary.averageScore, icon: 'DataLine', color: '#e6a23c' },
  { label: '总学分', value: studentSummary.totalCredit, icon: 'Medal', color: '#f56c6c' }
])

const teacherStats = computed(() => {
  const courses = myCourses.value || []
  const totalStudents = courses.reduce((sum, c) => sum + (c.selectedCount || 0), 0)
  return [
    { label: '授课课程', value: courses.length, icon: 'Notebook', color: '#409eff' },
    { label: '选课学生', value: totalStudents, icon: 'User', color: '#67c23a' },
    { label: '总学分', value: courses.reduce((s, c) => s + Number(c.credit || 0), 0).toFixed(1), icon: 'Medal', color: '#e6a23c' },
    { label: '平均班额', value: courses.length ? (totalStudents / courses.length).toFixed(1) : 0, icon: 'DataAnalysis', color: '#f56c6c' }
  ]
})

function capacityPercent(row) {
  if (!row.maxCapacity) return 0
  return Math.min(Math.round(((row.selectedCount || 0) / row.maxCapacity) * 100), 100)
}

function noticeType(type) {
  return { SYSTEM: 'info', SELECTION: 'success', EXAM: 'warning' }[type] || 'info'
}

/**
 * 刷新当前学期。
 *
 * <p>首页的选课倒计时直接读全局学期对象，而布局只在应用启动时加载一次；
 * 管理员在选课期间调整了时间的话，学生的首页会一直停在旧窗口，因此进入页面时补拉一次。</p>
 */
async function refreshSemester() {
  try {
    const { data } = await getCurrentSemester()
    if (data) appStore.setCurrentSemester(data)
  } catch {
    // 拉取失败沿用全局缓存，倒计时仍按已知窗口工作
  }
}

onMounted(async () => {
  await Promise.all([loadData(), refreshSemester()])
  if (showWelcome.value) {
    welcomeTimer = setTimeout(() => {
      showWelcome.value = false
    }, WELCOME_VISIBLE_MS)
  }
})

// keep-alive 下切回首页时同样刷新，保证倒计时与后台配置一致
onActivated(refreshSemester)

onBeforeUnmount(() => {
  clearTimeout(welcomeTimer)
})

async function loadData() {
  loading.value = true
  try {
    if (userStore.isStudent) {
      const [selectionRes, reportRes] = await Promise.all([
        listMySelections({ pageNum: 1, pageSize: 10, status: 1 }),
        getMyGradeReport({})
      ])
      mySelections.value = selectionRes.data.records || []
      studentSummary.courseCount = reportRes.data.grades?.length || 0
      studentSummary.totalCredit = reportRes.data.totalCredit || 0
      studentSummary.earnedCredit = reportRes.data.earnedCredit || 0
      studentSummary.averageScore = reportRes.data.averageScore || 0
    } else if (userStore.isTeacher) {
      const { data } = await listMyCourses({ pageNum: 1, pageSize: 20 })
      myCourses.value = data.records || []
    }
  } catch {
    // 错误已由请求拦截器提示
  } finally {
    loading.value = false
  }
}
</script>

<style lang="scss" scoped>
/* 内容超高时保持各区块自身高度，让内容区出现滚动条，而不是把卡片压扁裁切 */
.page-container.dashboard-page {
  > .welcome-card,
  > .el-row,
  > .el-card {
    flex: 0 0 auto;
  }
}

.welcome-card {
  margin-bottom: 16px;
  border: none;
  background: linear-gradient(120deg, #e8f1ff 0%, #f5f9ff 100%);

  &__content {
    display: flex;
    align-items: center;
    gap: 20px;
  }

  &__info {
    h2 {
      margin: 0 0 8px;
      font-size: 20px;
    }

    p {
      display: flex;
      flex-wrap: wrap;
      gap: 14px;
      margin: 0;
      font-size: 13px;
    }
  }
}

.stat-row {
  margin-bottom: 0;
}

.selection-banner {
  margin-bottom: 16px;

  &__title {
    display: flex;
    align-items: center;
    gap: 10px;
  }
}

.stat-card {
  display: flex;
  align-items: center;

  :deep(.el-card__body) {
    display: flex;
    align-items: center;
    gap: 14px;
    width: 100%;
  }

  &__value {
    font-size: 22px;
    font-weight: 700;
    color: #1f2d3d;
    line-height: 1.2;
  }

  &__label {
    font-size: 13px;
    color: #909399;
  }
}

.notice-list {
  list-style: none;
  margin: 0;
  padding: 0;

  li {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 9px 0;
    border-bottom: 1px dashed #f0f0f0;
    font-size: 13px;

    &:last-child {
      border-bottom: none;
    }
  }

  &__title {
    flex: 1;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}

.form-tip {
  font-size: 12px;
  color: #909399;
  line-height: 1.6;
}

.mt-16 {
  margin-top: 16px;
}
</style>
