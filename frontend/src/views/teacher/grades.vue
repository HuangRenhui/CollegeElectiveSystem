<template>
  <div class="page-container">
    <!--
      课程信息、成绩操作、录入单工具条合并到同一张卡片的头部，只占两行：
      页面主体是成绩表，原先两张卡片（课程卡 + 录入单卡）+ 长规则文案
      会吃掉约 200px 纵向空间，表格只能显示 5~6 行。
    -->
    <el-card shadow="never" class="main-card" v-loading="loading">
      <template #header>
        <div class="grade-header">
          <!-- 第一行：课程信息 + 成绩操作 -->
          <div class="grade-header__row">
            <div class="grade-header__course">
              <el-button link class="grade-header__back" @click="$router.push('/teacher/workbench')">
                <el-icon><ArrowLeft /></el-icon>返回
              </el-button>
              <span class="grade-header__name">{{ course.courseName || '成绩录入' }}</span>
              <el-tag v-if="course.courseCode" size="small">{{ course.courseCode }}</el-tag>
              <el-tag type="info" effect="plain" size="small">{{ course.credit }} 学分</el-tag>
              <el-tag type="success" effect="plain" size="small">已选 {{ sheet.length }} 人</el-tag>
            </div>
            <div class="grade-header__actions">
              <el-button size="small" type="primary" :loading="saving" @click="handleSave">
                <el-icon><DocumentAdd /></el-icon>保存草稿
              </el-button>
              <el-button
                size="small"
                type="success"
                :loading="publishing"
                :disabled="!draftCount"
                @click="handlePublish"
              >
                <el-icon><Promotion /></el-icon>{{ publishButtonText }}
              </el-button>
              <el-button
                size="small"
                type="warning"
                plain
                :loading="revoking"
                :disabled="!publishedCount"
                @click="handleRevoke"
              >
                撤回发布（{{ publishedCount }} 人）
              </el-button>
              <!-- 导出与发布状态无关：草稿也要能导出，便于线下核对后再发布 -->
              <el-button size="small" :loading="exporting" :disabled="!sheet.length" @click="handleExport">
                导出成绩单
              </el-button>
              <!-- 导出 → Excel 线下修改 → 导回：导入只解析并回填页面，仍需「保存草稿」才落库 -->
              <el-button size="small" :loading="importing" @click="triggerImport">导入成绩</el-button>
              <input
                ref="fileInputRef"
                type="file"
                accept=".xlsx,.xls"
                class="grade-header__file"
                @change="handleImportFile"
              />
            </div>
          </div>

          <!-- 第二行：录入单统计 + 筛选工具 -->
          <div class="grade-header__row">
            <div class="grade-header__stats">
              <span class="grade-header__title">成绩录入单</span>
              <el-tag type="success" effect="plain" size="small">已发布 {{ publishedCount }}</el-tag>
              <el-tag type="info" effect="plain" size="small">草稿 {{ draftCount }}</el-tag>
              <el-tag v-if="archivedCount" type="warning" effect="plain" size="small">
                已归档 {{ archivedCount }}
              </el-tag>
              <!-- 规则说明改为问号图标，悬停查看，避免常驻一行文字挤压表格 -->
              <el-tooltip
                effect="dark"
                placement="top"
                content="总评 = 平时成绩 × 30% + 期末成绩 × 70%；发布后学生即可查询，修改需先撤回"
              >
                <el-icon class="grade-header__hint"><QuestionFilled /></el-icon>
              </el-tooltip>
              <!-- 部分发布提示：混合状态才出现，悬停展开完整说明 -->
              <el-tooltip
                v-if="mixedStatus"
                effect="dark"
                placement="top"
                popper-class="grade-header__tip-popper"
                :content="`本课程已有 ${publishedCount} 人发布、${draftCount} 人待发布；改完草稿后点击「发布剩余 ${draftCount} 人」即可统一，已发布的学生不受影响`"
              >
                <el-icon class="grade-header__warn"><WarningFilled /></el-icon>
              </el-tooltip>
            </div>
            <div class="grade-header__tools">
              <el-radio-group v-model="statusFilter" size="small">
                <el-radio-button value="ALL">全部</el-radio-button>
                <el-radio-button value="DRAFT">草稿</el-radio-button>
                <el-radio-button value="PUBLISHED">已发布</el-radio-button>
              </el-radio-group>
              <el-input v-model="keyword" placeholder="搜索姓名/学号" clearable size="small" style="width: 170px" />
              <el-button size="small" @click="fillAllWith">批量填充</el-button>
              <el-button size="small" link type="primary" @click="openChangeLogs">更正记录</el-button>
            </div>
          </div>
        </div>
      </template>

      <!--
        height="100%" + flex 撑满卡片剩余高度：
        用 calc(100vh - Npx) 估算时，只要上方内容（课程卡片、工具条）实际高度
        与预估不符，整页就会溢出到 el-main 产生外层滚动，滚动到底部时表头被顶出视口。
        改为由 flex 分配高度后，页面不再滚动，只有表格数据区滚动，表头始终固定。
      -->
      <el-table
        :data="pagedSheet"
        class="grade-table"
        stripe
        border
        scrollbar-always-on
        height="100%"
        :default-sort="{ prop: 'stuNo', order: 'ascending' }"
        empty-text="暂无学生选课"
      >
        <el-table-column type="index" label="#" width="56" :index="rowIndex" />
        <el-table-column prop="stuNo" label="学号" width="120" sortable />
        <el-table-column prop="studentName" label="姓名" width="100" />
        <el-table-column prop="className" label="班级" width="110" />
        <el-table-column label="平时成绩（30%）" width="150">
          <template #default="{ row }">
            <el-input-number
              v-model="row.usualScore"
              :min="0"
              :max="100"
              :precision="1"
              :step="1"
              size="small"
              controls-position="right"
              style="width: 110px"
              :disabled="isPublished(row)"
            />
          </template>
        </el-table-column>
        <el-table-column label="期末成绩（70%）" width="150">
          <template #default="{ row }">
            <el-input-number
              v-model="row.examScore"
              :min="0"
              :max="100"
              :precision="1"
              :step="1"
              size="small"
              controls-position="right"
              style="width: 110px"
              :disabled="isPublished(row)"
            />
          </template>
        </el-table-column>
        <el-table-column label="总评" width="80" align="center">
          <template #default="{ row }">
            <span :style="{ color: scoreColor(calcTotal(row)), fontWeight: 700 }">
              {{ calcTotal(row) ?? '-' }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="gradeStatusTag(row.status)" size="small">
              {{ gradeStatusText(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="备注" min-width="100">
          <template #default="{ row }">
            <el-input v-model="row.remark" size="small" placeholder="可选" :disabled="isPublished(row)" />
          </template>
        </el-table-column>
        <!-- 单生更正：只撤回该生成绩，其余学生保持已发布 -->
        <el-table-column label="操作" width="90" align="center" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="row.status === 1"
              link
              type="primary"
              size="small"
              @click="handleRevokeOne(row)"
            >
              更正
            </el-button>
            <span v-else class="grade-header__muted">—</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="pagination-wrapper">
        <el-pagination
          v-model:current-page="pageNum"
          v-model:page-size="pageSize"
          :page-sizes="[10, 20, 50]"
          :total="filteredSheet.length"
          layout="total, sizes, prev, pager, next, jumper"
        />
      </div>
    </el-card>

    <!-- 更正记录：成绩更正必须可追溯，这里展示改前/改后分数、原因与操作人 -->
    <el-dialog v-model="changeLogVisible" title="成绩更正记录" width="920px" destroy-on-close>
      <el-table
        :data="changeLogs"
        v-loading="changeLogLoading"
        border
        size="small"
        max-height="460"
        empty-text="暂无更正记录"
      >
        <el-table-column prop="stuNo" label="学号" width="120" />
        <el-table-column prop="studentName" label="姓名" width="100" />
        <el-table-column label="类型" width="110">
          <template #default="{ row }">
            <el-tag :type="row.changeType === 'REVOKE' ? 'warning' : 'success'" size="small">
              {{ row.changeType === 'REVOKE' ? '撤回更正' : '重新发布' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="总评 改前 → 改后" width="150" align="center">
          <template #default="{ row }">
            {{ row.beforeTotalScore ?? '-' }} → {{ row.afterTotalScore ?? '-' }}
          </template>
        </el-table-column>
        <el-table-column prop="reason" label="原因" min-width="180" show-overflow-tooltip />
        <el-table-column prop="operatorName" label="操作人" width="100" />
        <el-table-column prop="createTime" label="时间" width="170" />
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getGradeSheet,
  inputGrades,
  publishGrades,
  revokeGrades,
  revokeStudentGrade,
  listGradeChangeLogs,
  exportCourseGradeSheet,
  getTeacherCourse,
  importCourseGrades
} from '@/api/teacher'
import { gradeStatusText, gradeStatusTag, scoreColor } from '@/utils/dict'
import { downloadBlob } from '@/utils/download'

defineOptions({ name: 'TeacherGrades' })

const route = useRoute()
const courseId = Number(route.params.courseId)

const loading = ref(false)
const saving = ref(false)
const publishing = ref(false)
const revoking = ref(false)
const exporting = ref(false)
const importing = ref(false)
const sheet = ref([])
const course = ref({})
const keyword = ref('')
const fileInputRef = ref(null)
/** 状态筛选：全部 / 草稿 / 已发布（纯前端过滤，不增加接口参数） */
const statusFilter = ref('ALL')

// 更正记录弹窗
const changeLogVisible = ref(false)
const changeLogLoading = ref(false)
const changeLogs = ref([])

// 分页只影响展示，sheet 始终持有全量数据，切换页不会丢未保存的编辑
const pageNum = ref(1)
const pageSize = ref(10)

// 状态计数：徽标与按钮人数都取自同一份全量数据，避免口径不一致
const draftCount = computed(() => sheet.value.filter((item) => item.status === 0).length)
const publishedCount = computed(() => sheet.value.filter((item) => item.status === 1).length)
const archivedCount = computed(() => sheet.value.filter((item) => item.status === 2).length)
/** 混合状态：正常流程应整门课统一发布，出现混合说明有学生待重新发布（多为单生更正） */
const mixedStatus = computed(() => draftCount.value > 0 && publishedCount.value > 0)
/** 已有人发布时按钮改为「发布剩余」，避免教师误以为会重复发布全班 */
const publishButtonText = computed(() =>
  mixedStatus.value ? `发布剩余 ${draftCount.value} 人` : `发布成绩（${draftCount.value} 人）`
)

const filteredSheet = computed(() => {
  const key = keyword.value.trim()
  return sheet.value.filter((item) => {
    if (statusFilter.value === 'DRAFT' && item.status !== 0) return false
    if (statusFilter.value === 'PUBLISHED' && item.status !== 1) return false
    if (!key) return true
    return (item.studentName || '').includes(key) || (item.stuNo || '').includes(key)
  })
})

const pagedSheet = computed(() => {
  const start = (pageNum.value - 1) * pageSize.value
  return filteredSheet.value.slice(start, start + pageSize.value)
})

/** 序号跨页连续：第 2 页从 21 开始 */
function rowIndex(index) {
  return (pageNum.value - 1) * pageSize.value + index + 1
}

watch(keyword, () => {
  pageNum.value = 1
})

watch(statusFilter, () => {
  pageNum.value = 1
})

watch(pageSize, () => {
  pageNum.value = 1
})

onMounted(async () => {
  await Promise.all([loadCourse(), loadSheet()])
})

async function loadCourse() {
  try {
    // 教师端自己的课程详情：走 /teacher/courses/{id}，学生端接口对教师是 403
    const { data } = await getTeacherCourse(courseId)
    course.value = data || {}
  } catch {
    course.value = {}
  }
}

async function loadSheet() {
  loading.value = true
  try {
    const { data } = await getGradeSheet(courseId)
    // 后端返回已有成绩记录；对未录入的学生补充空白行
    sheet.value = (data || []).map((item) => ({
      ...item,
      usualScore: item.usualScore !== null && item.usualScore !== undefined ? Number(item.usualScore) : null,
      examScore: item.examScore !== null && item.examScore !== undefined ? Number(item.examScore) : null,
      status: item.status ?? 0
    }))
  } catch {
    sheet.value = []
  } finally {
    loading.value = false
  }
}

function isPublished(row) {
  return row.status === 1 || row.status === 2
}

/** 导出本课程成绩单（含草稿），便于线下核对后再发布 */
async function handleExport() {
  exporting.value = true
  try {
    const response = await exportCourseGradeSheet(courseId)
    downloadBlob(response, '课程成绩单.xlsx')
  } catch {
    // 错误已由请求拦截器提示
  } finally {
    exporting.value = false
  }
}

/** 打开系统文件选择框（隐藏的 input，样式与按钮解耦） */
function triggerImport() {
  fileInputRef.value?.click()
}

/**
 * 导入成绩：把导出的成绩单在 Excel 里改完再上传。
 *
 * <p>后端只解析不落库，这里按学号把分数合并回当前录入单，
 * 教师确认后再点「保存草稿」，避免误传文件直接覆盖线上成绩。</p>
 */
async function handleImportFile(event) {
  const file = event.target.files?.[0]
  // 清空 value，保证同一个文件改完再传一次也能触发 change
  event.target.value = ''
  if (!file) return

  if (!/\.(xlsx|xls)$/i.test(file.name)) {
    ElMessage.warning('请上传 .xlsx 或 .xls 文件')
    return
  }

  importing.value = true
  try {
    const { data } = await importCourseGrades(courseId, file)
    const rows = data?.rows || []
    const byStuNo = new Map(rows.map((item) => [item.stuNo, item]))

    let updated = 0
    sheet.value = sheet.value.map((row) => {
      const hit = byStuNo.get(row.stuNo)
      if (!hit) return row
      updated++
      return {
        ...row,
        usualScore: hit.usualScore,
        examScore: hit.examScore,
        remark: hit.remark || row.remark
      }
    })

    const errors = data?.errors || []
    if (errors.length) {
      const detail = errors.slice(0, 10).map((item) => `· ${item}`).join('<br/>')
      ElMessageBox.alert(detail, `导入完成：更新 ${updated} 条，${errors.length} 行未导入`, {
        dangerouslyUseHTMLString: true,
        confirmButtonText: '知道了',
        // 默认 420px 会让「第 N 行：学号 … 已发布」这类文案折行断开
        customStyle: { width: '560px' }
      })
    } else {
      ElMessage.success(`已导入 ${updated} 条成绩，请确认后点击「保存草稿」`)
    }
  } catch {
    // 错误已由请求拦截器提示
  } finally {
    importing.value = false
  }
}

function calcTotal(row) {
  const { usualScore, examScore } = row
  if (usualScore === null || usualScore === undefined) {
    return examScore === null || examScore === undefined ? null : Number(examScore).toFixed(1)
  }
  if (examScore === null || examScore === undefined) {
    return Number(usualScore).toFixed(1)
  }
  return (Number(usualScore) * 0.3 + Number(examScore) * 0.7).toFixed(1)
}

function fillAllWith() {
  ElMessageBox.prompt('请输入要批量填充的分数（0-100）', '批量填充', {
    inputPattern: /^(\d{1,3}(\.\d)?)$/,
    inputErrorMessage: '请输入 0-100 之间的数字',
    inputValue: '85'
  })
    .then(({ value }) => {
      const score = Number(value)
      if (score < 0 || score > 100) {
        ElMessage.error('分数必须在 0-100 之间')
        return
      }
      let count = 0
      // 只填充当前筛选/搜索结果内的未发布行：教师看到哪些就填哪些，避免改到未展示的学生
      filteredSheet.value.forEach((row) => {
        if (!isPublished(row)) {
          row.usualScore = score
          row.examScore = score
          count++
        }
      })
      ElMessage.success(`已填充 ${count} 条未发布的成绩`)
    })
    .catch(() => {})
}

async function handleSave() {
  const items = sheet.value
    .filter((row) => !isPublished(row) && (row.usualScore !== null || row.examScore !== null))
    .map((row) => ({
      selectionId: row.selectionId,
      studentId: row.studentId,
      usualScore: row.usualScore,
      examScore: row.examScore,
      remark: row.remark
    }))

  if (!items.length) {
    ElMessage.warning('没有需要保存的成绩')
    return
  }

  saving.value = true
  try {
    await inputGrades({ courseId, items })
    ElMessage.success('成绩已保存为草稿')
    await loadSheet()
  } finally {
    saving.value = false
  }
}

async function handlePublish() {
  const count = draftCount.value
  // 已有人发布时明确告知「只发剩余」，否则教师会以为要重发全班
  const scope = publishedCount.value
    ? `本次只发布剩余 ${count} 名学生的成绩，已发布的 ${publishedCount.value} 人不受影响。`
    : `本次将发布全部 ${count} 名学生的成绩。`
  const confirmed = await ElMessageBox.confirm(
    `${scope}发布后学生即可查看，且无法直接修改（需先撤回）。确定发布吗？`,
    '发布确认',
    { type: 'warning' }
  ).catch(() => false)
  if (!confirmed) return

  publishing.value = true
  try {
    await publishGrades(courseId)
    ElMessage.success(`已发布 ${count} 名学生的成绩`)
    await loadSheet()
  } finally {
    publishing.value = false
  }
}

async function handleRevoke() {
  const count = publishedCount.value
  const confirmed = await ElMessageBox.confirm(
    `将撤回本课程已发布的 ${count} 名学生成绩（整门课），撤回后学生无法查看、成绩变为草稿。` +
      '若只想修改个别学生，请用行内「更正」。确定撤回吗？',
    '撤回确认',
    { type: 'warning' }
  ).catch(() => false)
  if (!confirmed) return

  revoking.value = true
  try {
    await revokeGrades(courseId)
    ElMessage.success(`已撤回 ${count} 名学生的成绩`)
    await loadSheet()
  } finally {
    revoking.value = false
  }
}

/**
 * 单生成绩更正：只撤回该生成绩，其余学生保持已发布。
 *
 * <p>与整门课撤回的区别：不会让全班在撤回窗口期看到成绩消失，
 * 也不会给全班重发一次「成绩已发布」通知。</p>
 */
async function handleRevokeOne(row) {
  const result = await ElMessageBox.prompt(
    `当前总评 ${row.totalScore ?? '-'} 分。撤回后该生成绩变为草稿，可修改；` +
      '改完点「发布剩余」重新发布即可。请填写更正原因（将记入更正记录）：',
    `更正 ${row.studentName || ''} 的成绩`,
    {
      inputType: 'textarea',
      inputPlaceholder: '如：期末卷面分录入错误，实际为 82 分',
      inputPattern: /^[\s\S]{2,200}$/,
      inputErrorMessage: '请填写 2-200 字的更正原因',
      confirmButtonText: '确认撤回',
      type: 'warning'
    }
  ).catch(() => null)
  if (!result) return

  try {
    await revokeStudentGrade(courseId, row.id, { reason: result.value.trim() })
    ElMessage.success('已撤回该生成绩，修改后请重新发布')
    await loadSheet()
  } catch {
    // 错误已由请求拦截器提示
  }
}

/** 打开更正记录（成绩更正的追溯依据） */
async function openChangeLogs() {
  changeLogVisible.value = true
  changeLogLoading.value = true
  try {
    const { data } = await listGradeChangeLogs(courseId)
    changeLogs.value = data || []
  } catch {
    changeLogs.value = []
  } finally {
    changeLogLoading.value = false
  }
}
</script>

<style lang="scss" scoped>
/* 卡片头部两行：课程/操作 + 统计/筛选。压缩默认内边距，把高度让给表格 */
.main-card {
  :deep(.el-card__header) {
    padding: 10px 16px;
  }

  :deep(.el-card__body) {
    padding: 8px 16px 0;
  }
}

.grade-header {
  display: flex;
  flex-direction: column;
  gap: 8px;

  &__row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    flex-wrap: wrap;
  }

  &__course,
  &__stats,
  &__actions,
  &__tools {
    display: flex;
    align-items: center;
    gap: 8px;
    flex-wrap: wrap;
    min-width: 0;
  }

  &__back {
    padding: 0 4px;
    color: #606266;
  }

  &__name {
    font-size: 15px;
    font-weight: 600;
    white-space: nowrap;
  }

  &__title {
    font-size: 14px;
    font-weight: 600;
    white-space: nowrap;
  }

  /* 图标型提示：悬停才展开说明，避免常驻文案挤压表格 */
  &__hint,
  &__warn {
    font-size: 15px;
    cursor: help;
  }

  &__hint {
    color: #909399;
  }

  /* 部分发布：橙色警示，仅在混合状态出现 */
  &__warn {
    color: #e6a23c;
  }

  /* 操作列占位：不可更正的行给一个弱化横线，避免列内空荡 */
  &__muted {
    color: #c0c4cc;
  }

  /* 原生文件选择框只负责唤起对话框，界面上的入口是「导入成绩」按钮 */
  &__file {
    display: none;
  }
}

/* 提示气泡挂在 body 下，scoped 样式选不中，需用 :global 限制宽度让其换行 */
:global(.grade-header__tip-popper) {
  max-width: 340px;
  line-height: 1.6;
}

/* 表格吃满卡片剩余高度（覆盖全局 .page-container .el-table 的 flex-shrink: 0） */
.page-container .grade-table {
  flex: 1 1 auto;
  min-height: 0;
}

/* 分页贴底，收窄上下留白 */
.pagination-wrapper {
  padding: 6px 0 8px;
}
</style>
