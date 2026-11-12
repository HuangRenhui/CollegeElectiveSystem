<template>
  <div class="page-container">
    <div ref="searchBarRef" class="search-bar">
      <el-input v-model="query.courseName" class="filter-item" placeholder="课程名称" clearable @keyup.enter="handleSearch" />
      <el-input v-model="query.courseCode" class="filter-item" placeholder="课程编号" clearable @keyup.enter="handleSearch" />
      <el-select v-model="query.semesterId" class="filter-item" placeholder="学期" clearable @change="handleSearch">
        <el-option v-for="s in semesters" :key="s.id" :label="s.semesterName" :value="s.id" />
      </el-select>
      <el-select v-model="query.deptId" class="filter-item" placeholder="院系" clearable @change="handleSearch">
        <el-option v-for="d in departments" :key="d.id" :label="d.deptName" :value="d.id" />
      </el-select>
      <el-select v-model="query.courseType" class="filter-item" placeholder="类型" clearable @change="handleSearch">
        <el-option v-for="item in COURSE_TYPE_OPTIONS" :key="item.value" v-bind="item" />
      </el-select>
      <el-select v-model="query.status" class="filter-item" placeholder="状态" clearable @change="handleSearch">
        <el-option v-for="item in COURSE_STATUS_OPTIONS" :key="item.value" v-bind="item" />
      </el-select>
      <el-button type="primary" @click="handleSearch">查询</el-button>
      <el-button @click="handleReset">重置</el-button>
    </div>

    <el-card shadow="never">
      <div class="table-toolbar">
        <div class="toolbar-left">
          <el-button type="primary" :icon="Plus" @click="openForm()">新增课程</el-button>
          <el-button :icon="Upload" @click="importVisible = true">批量导入</el-button>
          <ExcelExportButton
            module="course"
            title="课程"
            :selected-ids="selection.map((item) => item.id)"
            :params="exportParams"
          />
          <!-- 抢课模式特有：把余量与已选名单预热进 Redis，降低开放选课瞬间的数据库压力 -->
          <el-button :icon="Refresh" @click="openPreload">预热选课缓存</el-button>
          <el-button @click="openSync">重算选课人数</el-button>
          <!-- 批量操作合并为一个下拉，避免按钮过多折行占用表格高度 -->
          <el-dropdown trigger="click" :disabled="!selection.length" @command="handleBatchCommand">
            <el-button :disabled="!selection.length">
              批量操作<el-icon class="el-icon--right"><ArrowDown /></el-icon>
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="status-1">批量上架</el-dropdown-item>
                <el-dropdown-item command="status-0">批量下架</el-dropdown-item>
                <el-dropdown-item command="status-2">批量结课</el-dropdown-item>
                <el-dropdown-item command="delete" divided>批量删除</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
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
        <el-table-column prop="courseCode" label="课程编号" width="88" align="center" />
        <el-table-column prop="courseName" label="课程名称" min-width="115" align="center" show-overflow-tooltip />
        <el-table-column prop="teacherName" label="授课教师" width="82" align="center" />
        <el-table-column prop="deptName" label="开课院系" min-width="105" align="center" show-overflow-tooltip />
        <el-table-column prop="semesterName" label="学期" min-width="100" align="center" show-overflow-tooltip />
        <el-table-column label="类型" width="58" align="center">
          <template #default="{ row }">
            <el-tag :type="courseTypeTag(row.courseType)" size="small">{{ courseTypeText(row.courseType) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="学分/学时" width="85" align="center">
          <template #default="{ row }">{{ row.credit }} / {{ row.hours }}</template>
        </el-table-column>
        <el-table-column label="选课情况" width="87" align="center">
          <template #default="{ row }">
            <div class="capacity-cell">
              <span>{{ row.selectedCount }} / {{ row.maxCapacity }}</span>
              <el-progress
                :percentage="capacityPercent(row)"
                :stroke-width="6"
                :show-text="false"
                :status="capacityPercent(row) >= 100 ? 'exception' : undefined"
              />
            </div>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="65" align="center">
          <template #default="{ row }">
            <el-tag :type="courseStatusTag(row.status)" size="small">{{ courseStatusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="110" fixed="right" align="center">
          <template #default="{ row }">
            <el-button link type="primary" @click="openForm(row)">编辑</el-button>
            <el-dropdown @command="(cmd) => handleCommand(cmd, row)">
              <el-button link type="primary">更多<el-icon><ArrowDown /></el-icon></el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="detail">详情</el-dropdown-item>
                  <el-dropdown-item command="status-1">上架</el-dropdown-item>
                  <el-dropdown-item command="status-0">下架</el-dropdown-item>
                  <el-dropdown-item command="status-2">结课</el-dropdown-item>
                  <el-dropdown-item command="delete" divided>删除</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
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

    <!-- 课程表单 -->
    <el-dialog v-model="formVisible" :title="form.id ? '编辑课程' : '新增课程'" width="880px" top="5vh">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="100px">
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="课程编号" prop="courseCode">
              <el-input v-model="form.courseCode" placeholder="如 GE1001" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="课程名称" prop="courseName">
              <el-input v-model="form.courseName" placeholder="请输入课程名称" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="开课学期" prop="semesterId">
              <el-select v-model="form.semesterId" placeholder="请选择学期" style="width: 100%">
                <el-option v-for="s in semesters" :key="s.id" :label="s.semesterName" :value="s.id" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="开课院系" prop="deptId">
              <el-select v-model="form.deptId" placeholder="请选择院系" style="width: 100%">
                <el-option v-for="d in departments" :key="d.id" :label="d.deptName" :value="d.id" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="授课教师" prop="teacherId">
              <el-select v-model="form.teacherId" placeholder="请选择教师" clearable filterable style="width: 100%">
                <el-option
                  v-for="t in teachers"
                  :key="t.id"
                  :label="`${t.realName}（${t.teacherNo}）`"
                  :value="t.id"
                />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="课程类型" prop="courseType">
              <el-select v-model="form.courseType" style="width: 100%">
                <el-option v-for="item in COURSE_TYPE_OPTIONS" :key="item.value" v-bind="item" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="学分" prop="credit">
              <el-input-number v-model="form.credit" :min="0.5" :max="20" :step="0.5" :precision="1" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="总学时" prop="hours">
              <el-input-number v-model="form.hours" :min="1" :max="300" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="8">
            <el-form-item label="课程容量" prop="maxCapacity">
              <el-input-number v-model="form.maxCapacity" :min="1" :max="1000" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="考核方式" prop="examType">
              <el-select v-model="form.examType" style="width: 100%">
                <el-option v-for="item in EXAM_TYPE_OPTIONS" :key="item.value" v-bind="item" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="课程状态" prop="status">
              <el-select v-model="form.status" style="width: 100%">
                <el-option v-for="item in COURSE_STATUS_OPTIONS" :key="item.value" v-bind="item" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="教材">
              <el-input v-model="form.textbook" placeholder="请输入教材名称" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="课程简介">
              <el-input v-model="form.introduce" type="textarea" :rows="3" maxlength="500" show-word-limit />
            </el-form-item>
          </el-col>
        </el-row>

        <!-- 排课信息 -->
        <el-divider content-position="left">
          排课信息
          <el-button link type="primary" :icon="Plus" @click="addSchedule">添加时段</el-button>
        </el-divider>

        <el-table :data="form.schedules" size="small" empty-text="请添加上课时段">
          <el-table-column label="星期" width="120">
            <template #default="{ row }">
              <el-select v-model="row.dayOfWeek" size="small" style="width: 100%">
                <el-option v-for="(label, index) in DAY_LABELS" :key="label" :label="label" :value="index + 1" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column label="开始节次" width="120">
            <template #default="{ row }">
              <el-input-number v-model="row.startSection" :min="1" :max="12" size="small" controls-position="right" style="width: 100%" />
            </template>
          </el-table-column>
          <el-table-column label="结束节次" width="120">
            <template #default="{ row }">
              <el-input-number v-model="row.endSection" :min="1" :max="12" size="small" controls-position="right" style="width: 100%" />
            </template>
          </el-table-column>
          <el-table-column label="起始周" width="110">
            <template #default="{ row }">
              <el-input-number v-model="row.startWeek" :min="1" :max="30" size="small" controls-position="right" style="width: 100%" />
            </template>
          </el-table-column>
          <el-table-column label="结束周" width="110">
            <template #default="{ row }">
              <el-input-number v-model="row.endWeek" :min="1" :max="30" size="small" controls-position="right" style="width: 100%" />
            </template>
          </el-table-column>
          <el-table-column label="周次类型" width="110">
            <template #default="{ row }">
              <el-select v-model="row.weekType" size="small" style="width: 100%">
                <el-option v-for="item in WEEK_TYPE_OPTIONS" :key="item.value" v-bind="item" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column label="教室" min-width="160">
            <template #default="{ row }">
              <el-select v-model="row.classroomId" size="small" clearable filterable placeholder="选择教室" style="width: 100%">
                <el-option
                  v-for="room in classrooms"
                  :key="room.id"
                  :label="`${room.building}${room.roomNo}（${room.capacity}人）`"
                  :value="room.id"
                />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="70">
            <template #default="{ $index }">
              <el-button link type="danger" @click="form.schedules.splice($index, 1)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-form>

      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitForm">保存</el-button>
      </template>
    </el-dialog>

    <!-- 课程详情 -->
    <el-dialog v-model="detailVisible" :title="detail.courseName" width="700px">
      <el-descriptions :column="2" border>
        <el-descriptions-item label="课程编号">{{ detail.courseCode }}</el-descriptions-item>
        <el-descriptions-item label="课程类型">{{ courseTypeText(detail.courseType) }}</el-descriptions-item>
        <el-descriptions-item label="授课教师">{{ detail.teacherName || '待定' }}</el-descriptions-item>
        <el-descriptions-item label="开课院系">{{ detail.deptName }}</el-descriptions-item>
        <el-descriptions-item label="学分">{{ detail.credit }}</el-descriptions-item>
        <el-descriptions-item label="学时">{{ detail.hours }}</el-descriptions-item>
        <el-descriptions-item label="选课情况">
          {{ detail.selectedCount || 0 }} / {{ detail.maxCapacity }}
        </el-descriptions-item>
        <el-descriptions-item label="状态">{{ courseStatusText(detail.status) }}</el-descriptions-item>
        <el-descriptions-item label="开课学期">{{ detail.semesterName || '待定' }}</el-descriptions-item>
        <el-descriptions-item label="考核方式">{{ examTypeText(detail.examType) || '—' }}</el-descriptions-item>
        <el-descriptions-item label="是否可退选">
          <el-tag :type="detail.selectable === 1 ? 'success' : 'info'" size="small">
            {{ detail.selectable === 1 ? '可退选' : '不可退选' }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="教材" :span="2">{{ detail.textbook || '未指定' }}</el-descriptions-item>
        <el-descriptions-item label="课程简介" :span="2">{{ detail.introduce || '暂无' }}</el-descriptions-item>
      </el-descriptions>

      <!-- 排课信息：编辑弹窗里可维护，详情这里同步只读展示 -->
      <el-divider content-position="left">排课信息</el-divider>
      <el-table v-loading="detailLoading" :data="detail.schedules || []" size="small" empty-text="暂无排课">
        <el-table-column label="星期" width="80">
          <template #default="{ row }">{{ DAY_LABELS[row.dayOfWeek - 1] || '待定' }}</template>
        </el-table-column>
        <el-table-column label="节次" width="110" align="center">
          <template #default="{ row }">第 {{ row.startSection }} - {{ row.endSection }} 节</template>
        </el-table-column>
        <el-table-column label="周次" width="110" align="center">
          <template #default="{ row }">{{ row.startWeek }} - {{ row.endWeek }} 周</template>
        </el-table-column>
        <el-table-column label="周次类型" width="90" align="center">
          <template #default="{ row }">{{ weekTypeText(row.weekType) }}</template>
        </el-table-column>
        <el-table-column label="教室" min-width="120">
          <template #default="{ row }">{{ scheduleRoom(row) }}</template>
        </el-table-column>
      </el-table>
    </el-dialog>

    <!-- 缓存预热弹窗（抢课模式） -->
    <el-dialog v-model="preloadVisible" title="预热选课缓存" width="520px" :close-on-click-modal="false">
      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="预热说明"
        description="将所选学期课程的余量与已选学生名单写入缓存，用于提升选课期间的响应速度。建议在每日开放选课前执行一次。"
      />

      <el-form label-width="90px" class="mt-16">
        <el-form-item label="目标学期">
          <el-select v-model="preloadSemesterId" placeholder="请选择学期" clearable style="width: 100%">
            <el-option v-for="s in semesters" :key="s.id" :label="s.semesterName" :value="s.id" />
          </el-select>
          <div class="form-tip">
            默认使用列表当前筛选的学期；如未筛选则使用当前学期（{{ appStore.currentSemester?.semesterName || '未设置' }}）。
          </div>
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="preloadVisible = false">取消</el-button>
        <el-button type="primary" :loading="preloading" @click="doPreload">开始预热</el-button>
      </template>
    </el-dialog>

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

    <ExcelImportDialog v-model="importVisible" module="course" title="课程" @imported="loadData" />
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh, ArrowDown, Upload } from '@element-plus/icons-vue'
import {
  pageCourses, getCourseDetail, createCourse, updateCourse, deleteCourse, updateCourseStatus,
  preloadCourseCache, syncSelectionCount, listDepartments, listTeacherOptions, listClassrooms,
  listSemesterOptions, batchCourseStatus, batchDeleteCourses
} from '@/api/admin'
import {
  COURSE_TYPE_OPTIONS, COURSE_STATUS_OPTIONS, EXAM_TYPE_OPTIONS, WEEK_TYPE_OPTIONS, DAY_LABELS,
  courseTypeText, courseTypeTag, courseStatusText, courseStatusTag, weekTypeText, examTypeText
} from '@/utils/dict'
import { confirmBatch, notifyBatchResult } from '@/utils/batch'
import ExcelImportDialog from '@/components/ExcelImportDialog.vue'
import ExcelExportButton from '@/components/ExcelExportButton.vue'
import { useAppStore } from '@/store/modules/app'

defineOptions({ name: 'AdminCourses' })

const appStore = useAppStore()

const loading = ref(false)
const submitting = ref(false)
const formVisible = ref(false)
const detailVisible = ref(false)
const preloading = ref(false)
const syncing = ref(false)
const preloadVisible = ref(false)
const syncVisible = ref(false)
const preloadSemesterId = ref(null)

const importVisible = ref(false)
const selection = ref([])

const list = ref([])
const total = ref(0)
const semesters = ref([])
const departments = ref([])
const teachers = ref([])
const classrooms = ref([])

const query = reactive({
  pageNum: 1,
  pageSize: 10,
  courseName: '',
  courseCode: '',
  semesterId: null,
  deptId: null,
  courseType: '',
  status: null
})

/**
 * 导出用的筛选条件：与列表查询同源。
 * 只取筛选字段，不带分页参数——导出的是「全部符合条件的记录」而不是当前页。
 */
const exportParams = computed(() => ({
  courseName: query.courseName,
  courseCode: query.courseCode,
  semesterId: query.semesterId,
  deptId: query.deptId,
  courseType: query.courseType,
  status: query.status
}))

const formRef = ref()
const form = reactive({
  id: null,
  courseCode: '',
  courseName: '',
  semesterId: null,
  deptId: null,
  teacherId: null,
  credit: 2,
  hours: 32,
  courseType: 'ELECTIVE',
  examType: 'CHECK',
  maxCapacity: 60,
  textbook: '',
  introduce: '',
  selectable: 1,
  status: 1,
  schedules: []
})

const rules = {
  courseCode: [{ required: true, message: '请输入课程编号', trigger: 'blur' }],
  courseName: [{ required: true, message: '请输入课程名称', trigger: 'blur' }],
  semesterId: [{ required: true, message: '请选择开课学期', trigger: 'change' }],
  deptId: [{ required: true, message: '请选择开课院系', trigger: 'change' }],
  courseType: [{ required: true, message: '请选择课程类型', trigger: 'change' }],
  credit: [{ required: true, message: '请填写学分', trigger: 'blur' }],
  hours: [{ required: true, message: '请填写总学时', trigger: 'blur' }],
  maxCapacity: [{ required: true, message: '请填写课程容量', trigger: 'blur' }]
}

const detail = reactive({})
const detailLoading = ref(false)

// 筛选条件多，窄窗口会换成两行甚至三行，搜索栏高度不固定：
// 按实际高度算表格，页面才不会被顶出滚动条
const searchBarRef = ref()
const tableHeight = ref(400)

function measureTableHeight() {
  const bar = searchBarRef.value
  if (!bar) return
  // 用内容区实际可视高度：课程列多会出现横向滚动条，它会占掉一部分高度，
  // 用 window.innerHeight 计算会多算这一截，导致页面被顶出纵向滚动条
  const main = bar.closest('.el-main')
  const available = main ? main.clientHeight : window.innerHeight - 56
  // 工具栏按钮多时会换行，高度不固定，实测高度（含 12px 下边距）后再算，
  // 否则按单行 44px 估算会多算一行按钮的高度，把页面顶出外层滚动条
  const toolbar = bar.closest('.page-container')?.querySelector('.table-toolbar')
  const toolbarHeight = (toolbar?.offsetHeight || 32) + 12
  // 页面上下内边距 32 + 搜索栏下边距 16 + 卡片内边距 40 与上下边框 2 + 分页 52
  const fixed = 32 + 16 + 42 + 52
  tableHeight.value = Math.max(120, available - fixed - toolbarHeight - bar.offsetHeight)
}

let mainObserver = null
let toolbarObserver = null

onMounted(async () => {
  await loadOptions()
  await loadData()
  // 等表格渲染完再量：列宽撑出横向滚动条会改变内容区可视高度
  await nextTick()
  measureTableHeight()
  window.addEventListener('resize', measureTableHeight)

  const main = searchBarRef.value?.closest('.el-main')
  if (main && typeof ResizeObserver !== 'undefined') {
    // 横向滚动条出现/消失、公告条展示等都会改变内容区高度，跟着重算
    mainObserver = new ResizeObserver(measureTableHeight)
    mainObserver.observe(main)
  }

  const toolbar = searchBarRef.value?.closest('.page-container')?.querySelector('.table-toolbar')
  if (toolbar && typeof ResizeObserver !== 'undefined') {
    // 工具栏换行（按钮变多/窗口变窄）会改变自身高度，同样要重算表格高度
    toolbarObserver = new ResizeObserver(measureTableHeight)
    toolbarObserver.observe(toolbar)
  }
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', measureTableHeight)
  mainObserver?.disconnect()
  mainObserver = null
  toolbarObserver?.disconnect()
  toolbarObserver = null
})

async function loadOptions() {
  try {
    const [semesterRes, deptRes, teacherRes, roomRes] = await Promise.all([
      listSemesterOptions(),
      listDepartments({}),
      listTeacherOptions({}),
      listClassrooms({})
    ])
    semesters.value = semesterRes.data || []
    departments.value = deptRes.data || []
    teachers.value = teacherRes.data || []
    classrooms.value = roomRes.data || []
  } catch {
    // 忽略选项加载失败
  }
}

async function loadData() {
  loading.value = true
  try {
    const { data } = await pageCourses(query)
    list.value = data.records || []
    total.value = Number(data.total || 0)
  } catch {
    list.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

function handleSearch() {
  query.pageNum = 1
  loadData()
}

function handleReset() {
  Object.assign(query, {
    pageNum: 1,
    courseName: '',
    courseCode: '',
    semesterId: null,
    deptId: null,
    courseType: '',
    status: null
  })
  loadData()
}

function capacityPercent(row) {
  if (!row.maxCapacity) return 0
  return Math.min(Math.round(((row.selectedCount || 0) / row.maxCapacity) * 100), 100)
}

function scheduleRoom(schedule) {
  const room = `${schedule.building || ''}${schedule.roomNo || ''}`
  return room || '—'
}

async function openDetail(row) {
  Object.assign(detail, row, { schedules: [] })
  detailVisible.value = true
  detailLoading.value = true
  try {
    const { data: target } = await getCourseDetail(row.id)
    // 拉取期间用户可能已关闭弹窗或切换到别的课程，过期响应直接丢弃
    if (!detailVisible.value || detail.id !== row.id) return
    detail.schedules = Array.isArray(target.schedules) ? target.schedules : []
    // 列表行不携带 examType/selectable，从详情接口补齐，详情弹窗才能与编辑表单字段对齐
    detail.examType = target.examType
    detail.selectable = target.selectable
  } catch {
    // 详情拉取失败：保留列表行信息，排课区按「暂无排课」展示
  } finally {
    detailLoading.value = false
  }
}

function addSchedule() {
  form.schedules.push({
    dayOfWeek: 1,
    startSection: 1,
    endSection: 2,
    startWeek: 1,
    endWeek: 16,
    weekType: 'ALL',
    classroomId: null
  })
}

async function openForm(row) {
  formVisible.value = true
  if (row) {
    const { data: target } = await getCourseDetail(row.id)
    Object.assign(form, {
      id: target.id,
      courseCode: target.courseCode,
      courseName: target.courseName,
      semesterId: target.semesterId,
      deptId: target.deptId,
      teacherId: target.teacherId,
      credit: Number(target.credit),
      hours: target.hours,
      courseType: target.courseType,
      examType: target.examType,
      maxCapacity: target.maxCapacity,
      textbook: target.textbook,
      introduce: target.introduce,
      selectable: target.selectable,
      status: target.status,
      schedules: []
    })
    // 排课信息来自课程详情接口
    if (Array.isArray(target.schedules)) {
      form.schedules = target.schedules.map((s) => ({
        dayOfWeek: s.dayOfWeek,
        startSection: s.startSection,
        endSection: s.endSection,
        startWeek: s.startWeek,
        endWeek: s.endWeek,
        weekType: s.weekType,
        classroomId: s.classroomId
      }))
    }
  } else {
    Object.assign(form, {
      id: null,
      courseCode: '',
      courseName: '',
      semesterId: appStore.currentSemester?.id || null,
      deptId: null,
      teacherId: null,
      credit: 2,
      hours: 32,
      courseType: 'ELECTIVE',
      examType: 'CHECK',
      maxCapacity: 60,
      textbook: '',
      introduce: '',
      selectable: 1,
      status: 1,
      schedules: []
    })
  }
}

async function submitForm() {
  await formRef.value.validate()

  for (const schedule of form.schedules) {
    if (schedule.startSection > schedule.endSection) {
      ElMessage.error('排课的开始节次不能大于结束节次')
      return
    }
  }

  submitting.value = true
  try {
    const payload = { ...form }
    if (form.id) {
      await updateCourse(payload)
      ElMessage.success('课程修改成功')
    } else {
      await createCourse(payload)
      ElMessage.success('课程创建成功')
    }
    formVisible.value = false
    loadData()
  } finally {
    submitting.value = false
  }
}

function handleCommand(command, row) {
  if (command === 'detail') {
    openDetail(row)
  } else if (command.startsWith('status-')) {
    const status = Number(command.split('-')[1])
    updateCourseStatus(row.id, status).then(() => {
      ElMessage.success('课程状态已更新')
      loadData()
    })
  } else if (command === 'delete') {
    ElMessageBox.confirm(`确定要删除课程《${row.courseName}》吗？`, '删除确认', { type: 'warning' })
      .then(async () => {
        await deleteCourse(row.id)
        ElMessage.success('删除成功')
        loadData()
      })
      .catch(() => {})
  }
}

function handleSelectionChange(rows) {
  selection.value = rows || []
}

const BATCH_STATUS_TEXT = { 0: '下架', 1: '上架', 2: '结课' }

/** 工具栏「批量操作」下拉统一入口：status-N 改状态，delete 走删除确认 */
function handleBatchCommand(command) {
  if (command === 'delete') {
    handleBatchDelete()
    return
  }
  handleBatchStatus(Number(command.split('-')[1]))
}

async function handleBatchStatus(status) {
  const ids = selection.value.map((row) => row.id)
  try {
    await confirmBatch(`确定对选中的 ${ids.length} 门课程批量${BATCH_STATUS_TEXT[status]}吗？`)
  } catch {
    return
  }
  const { data, message } = await batchCourseStatus(ids, status)
  notifyBatchResult(data, message)
  loadData()
}

async function handleBatchDelete() {
  const ids = selection.value.map((row) => row.id)
  try {
    await confirmBatch(
      `确定删除选中的 ${ids.length} 门课程吗？已有人选课的课程会被跳过并返回原因。`,
      '批量删除确认'
    )
  } catch {
    return
  }
  const { data, message } = await batchDeleteCourses(ids)
  notifyBatchResult(data, message)
  loadData()
}

/**
 * 打开缓存预热弹窗。
 *
 * <p>默认学期取「列表当前筛选的学期」，其次取全局当前学期；
 * 预热目标是 Redis 中的余量与已选名单，与抢课链路的 Lua 脚本共用同一批 Key。</p>
 */
function openPreload() {
  preloadSemesterId.value = query.semesterId || appStore.currentSemester?.id || null
  preloadVisible.value = true
}

async function doPreload() {
  preloading.value = true
  try {
    await preloadCourseCache(preloadSemesterId.value || appStore.currentSemester?.id)
    preloadVisible.value = false
    ElMessage.success('选课缓存预热完成')
    await loadData()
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
    ElMessage.success('选课人数重算完成')
    await loadData()
  } catch {
    // 执行失败已由拦截器提示
  } finally {
    syncing.value = false
  }
}
</script>

<style lang="scss" scoped>
/* 筛选控件按剩余宽度自适应：宽屏下一行排满，不再因固定宽度折成两行挤占表格高度 */
.filter-item {
  flex: 1 1 130px;
  min-width: 110px;
}

.search-bar :deep(.el-button) {
  flex: 0 0 auto;
}

.capacity-cell {
  span {
    font-size: 12.5px;
  }
}

.form-tip {
  font-size: 12px;
  color: #909399;
  line-height: 1.6;
}
</style>
