<template>
  <div class="page-container">
    <div class="search-bar">
      <el-input v-model="query.keyword" placeholder="搜索学期名称" clearable style="width: 220px" @keyup.enter="handleSearch" />
      <el-button type="primary" @click="handleSearch">查询</el-button>
      <div class="search-bar__spacer"></div>
      <el-button type="primary" :icon="Plus" @click="openForm()">新增学期</el-button>
      <el-button type="danger" plain :disabled="!selection.length" @click="handleBatchDelete">
        批量删除
      </el-button>
      <span v-if="selection.length" class="text-muted">已选 {{ selection.length }} 项</span>
    </div>

    <el-card shadow="never">
      <el-table v-loading="loading" :data="list" stripe border @selection-change="handleSelectionChange">
        <el-table-column type="selection" width="45" fixed="left" align="center" />
        <el-table-column prop="semesterCode" label="学期编码" width="140" />
        <el-table-column prop="semesterName" label="学期名称" min-width="200" />
        <el-table-column label="起止日期" width="230">
          <template #default="{ row }">
            {{ row.startDate }} ~ {{ row.endDate }}
          </template>
        </el-table-column>
        <el-table-column label="选课时间" width="360" class-name="nowrap-cell">
          <template #default="{ row }">
            <span v-if="row.selectStartTime">
              {{ row.selectStartTime }} ~ {{ row.selectEndTime }}
            </span>
            <span v-else class="text-muted">未设置</span>
          </template>
        </el-table-column>
        <el-table-column label="评价时间" width="360" class-name="nowrap-cell">
          <template #default="{ row }">
            <span v-if="row.reviewStartTime">
              {{ row.reviewStartTime }} ~ {{ row.reviewEndTime }}
            </span>
            <span v-else class="text-muted">不限制</span>
          </template>
        </el-table-column>
        <el-table-column prop="totalWeeks" label="教学周" width="90" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="semesterStatusTag(row.status)" size="small">{{ semesterStatusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="当前学期" width="110" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.isCurrent === 1" type="success" effect="dark" size="small">当前</el-tag>
            <span v-else class="text-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openForm(row)">编辑</el-button>
            <el-button v-if="row.isCurrent !== 1" link type="success" @click="setCurrent(row)">设为当前</el-button>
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

    <!-- top 上移，给日期时间面板向下展开留出空间，避免底部「确定」被视口裁掉 -->
    <el-dialog v-model="formVisible" :title="form.id ? '编辑学期' : '新增学期'" width="600px" top="5vh">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="110px">
        <el-form-item label="学期编码" prop="semesterCode">
          <el-input v-model="form.semesterCode" placeholder="如 2026-2027-1" :disabled="!!form.id" />
        </el-form-item>
        <el-form-item label="学期名称" prop="semesterName">
          <el-input v-model="form.semesterName" placeholder="如 2026-2027学年第一学期" />
        </el-form-item>
        <el-form-item label="起止日期" prop="dateRange">
          <el-date-picker
            v-model="dateRange"
            type="daterange"
            value-format="YYYY-MM-DD"
            range-separator="至"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            popper-class="semester-picker-panel"
            :teleported="false"
            style="width: 100%"
          />
        </el-form-item>
        <!-- 校验数据源是独立的 selectRange ref，不能用 prop+required（那会去校验 form.selectRange，永远为空） -->
        <el-form-item label="选课时间" :rules="selectRangeRules">
          <el-date-picker
            v-model="selectRange"
            type="datetimerange"
            :clearable="false"
            value-format="YYYY-MM-DD HH:mm:ss"
            range-separator="至"
            start-placeholder="开放时间"
            end-placeholder="截止时间"
            popper-class="semester-picker-panel"
            :teleported="false"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="评价时间">
          <el-date-picker
            v-model="reviewRange"
            type="datetimerange"
            value-format="YYYY-MM-DD HH:mm:ss"
            range-separator="至"
            start-placeholder="开放时间"
            end-placeholder="截止时间"
            popper-class="semester-picker-panel"
            :teleported="false"
            style="width: 100%"
          />
          <div class="form-tip">留空表示不限制评价提交时间；设置后仅窗口内可提交评价</div>
        </el-form-item>
        <el-form-item label="总教学周数" prop="totalWeeks">
          <el-input-number v-model="form.totalWeeks" :min="1" :max="30" />
        </el-form-item>
        <el-form-item label="学期状态" prop="status">
          <el-select v-model="form.status" style="width: 100%">
            <el-option v-for="item in SEMESTER_STATUS_OPTIONS" :key="item.value" v-bind="item" />
          </el-select>
        </el-form-item>
        <el-form-item label="设为当前学期">
          <el-switch v-model="form.isCurrent" :active-value="1" :inactive-value="0" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitForm">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import { pageSemesters, saveSemester, setCurrentSemester, deleteSemester, batchDeleteSemesters } from '@/api/admin'
import { getCurrentSemester } from '@/api/common'
import { useAppStore } from '@/store/modules/app'
import { confirmBatch, notifyBatchResult } from '@/utils/batch'
import { semesterStatusText, semesterStatusTag, SEMESTER_STATUS_OPTIONS } from '@/utils/dict'

defineOptions({ name: 'AdminSemesters' })

const appStore = useAppStore()

const loading = ref(false)
const selection = ref([])
const submitting = ref(false)
const formVisible = ref(false)

const list = ref([])
const total = ref(0)
const query = reactive({ pageNum: 1, pageSize: 10, keyword: '' })

const formRef = ref()
const form = reactive({
  id: null,
  semesterCode: '',
  semesterName: '',
  startDate: '',
  endDate: '',
  selectStartTime: '',
  selectEndTime: '',
  reviewStartTime: '',
  reviewEndTime: '',
  totalWeeks: 20,
  status: 0,
  isCurrent: 0
})

const dateRange = ref([])
const selectRange = ref([])
const reviewRange = ref([])

const rules = {
  semesterCode: [{ required: true, message: '请输入学期编码', trigger: 'blur' }],
  semesterName: [{ required: true, message: '请输入学期名称', trigger: 'blur' }]
}

/**
 * 选课时间校验。
 *
 * <p>选课时间绑定的是独立的 {@code selectRange} ref，而不是 {@code form} 上的字段，
 * 所以不能写成 {@code prop="selectRange" required}——Element Plus 会去校验
 * {@code form.selectRange}（不存在），即使已经选了时间也一直报
 * {@code selectRange is required}，把保存整个卡住。</p>
 */
const selectRangeRules = [{
  required: true,
  trigger: 'change',
  validator: (_rule, _value, callback) => {
    if (!selectRange.value?.length) {
      callback(new Error('请选择选课时间'))
      return
    }
    const [start, end] = selectRange.value
    if (start && end && end <= start) {
      callback(new Error('选课截止时间必须晚于开始时间'))
      return
    }
    callback()
  }
}]

onMounted(loadData)

async function loadData() {
  loading.value = true
  try {
    const { data } = await pageSemesters(query)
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

function openForm(row) {
  formVisible.value = true
  if (row) {
    Object.assign(form, {
      id: row.id,
      semesterCode: row.semesterCode,
      semesterName: row.semesterName,
      startDate: row.startDate,
      endDate: row.endDate,
      selectStartTime: row.selectStartTime,
      selectEndTime: row.selectEndTime,
      reviewStartTime: row.reviewStartTime,
      reviewEndTime: row.reviewEndTime,
      totalWeeks: row.totalWeeks ?? 20,
      status: row.status ?? 0,
      isCurrent: row.isCurrent ?? 0
    })
    dateRange.value = row.startDate && row.endDate ? [row.startDate, row.endDate] : []
    selectRange.value = row.selectStartTime && row.selectEndTime
      ? [row.selectStartTime, row.selectEndTime]
      : []
    reviewRange.value = row.reviewStartTime && row.reviewEndTime
      ? [row.reviewStartTime, row.reviewEndTime]
      : []
  } else {
    Object.assign(form, {
      id: null,
      semesterCode: '',
      semesterName: '',
      startDate: '',
      endDate: '',
      selectStartTime: '',
      selectEndTime: '',
      reviewStartTime: '',
      reviewEndTime: '',
      totalWeeks: 20,
      status: 0,
      isCurrent: 0
    })
    dateRange.value = []
    selectRange.value = []
    reviewRange.value = []
  }
}

async function submitForm() {
  await formRef.value.validate()

  if (!dateRange.value?.length) {
    ElMessage.error('请选择学期起止日期')
    return
  }

  // 选课时间的 null 语义为「不可选课」（inSelectionPeriod 返回 false），
  // 且 updateById 受 NOT_NULL 策略影响无法清空，故此处要求必填
  if (!selectRange.value?.length) {
    ElMessage.error('请选择选课时间')
    return
  }
  // 后端统一返回/提交 yyyy-MM-dd HH:mm:ss，同格式可直接比较；
  // 起止相同或倒序会写出零长度/倒序窗口，学生端阶段判定将永远不成立
  const [selectStart, selectEnd] = selectRange.value
  if (selectStart && selectEnd && selectEnd <= selectStart) {
    ElMessage.error('选课截止时间必须晚于开始时间')
    return
  }

  const payload = {
    ...form,
    startDate: dateRange.value[0],
    endDate: dateRange.value[1],
    selectStartTime: selectRange.value?.[0] || null,
    selectEndTime: selectRange.value?.[1] || null,
    reviewStartTime: reviewRange.value?.[0] || null,
    reviewEndTime: reviewRange.value?.[1] || null
  }

  submitting.value = true
  try {
    await saveSemester(payload)
    ElMessage.success('保存成功')
    formVisible.value = false
    loadData()
    await refreshCurrentSemester()
  } finally {
    submitting.value = false
  }
}

/**
 * 保存或切换当前学期后同步全局学期对象。
 *
 * <p>首页抢课时间、学生端倒计时都读全局对象，若不同步，管理员改完时间回到首页
 * 看到的仍是旧窗口，容易误判为「没保存成功」。</p>
 */
async function refreshCurrentSemester() {
  try {
    const { data } = await getCurrentSemester()
    if (data) appStore.setCurrentSemester(data)
  } catch {
    // 忽略：下次进入页面时还会重新拉取
  }
}

async function setCurrent(row) {
  try {
    await ElMessageBox.confirm(`确定将「${row.semesterName}」设为当前学期吗？`, '提示', { type: 'warning' })
  } catch {
    return
  }
  try {
    await setCurrentSemester(row.id)
    ElMessage.success('已设为当前学期')
    loadData()
    await refreshCurrentSemester()
  } catch {
    // 选课进行中时后端会拒绝切换，具体原因（请先关闭抢课通道）由请求拦截器提示
  }
}

function handleDelete(row) {
  ElMessageBox.confirm(`确定删除学期「${row.semesterName}」吗？`, '删除确认', { type: 'warning' })
    .then(async () => {
      await deleteSemester(row.id)
      ElMessage.success('删除成功')
      loadData()
    })
    .catch(() => {})
}

// ---------------- 批量操作 ----------------

function handleSelectionChange(rows) {
  selection.value = rows || []
}

async function handleBatchDelete() {
  const ids = selection.value.map((row) => row.id)
  try {
    await confirmBatch(
      `确定删除选中的 ${ids.length} 个学期吗？当前学期与已有课程数据的学期会自动跳过并列出原因。`,
      '批量删除确认'
    )
  } catch {
    return
  }
  const { data, message } = await batchDeleteSemesters(ids)
  notifyBatchResult(data, message)
  loadData()
}
</script>

<style lang="scss" scoped>
/* 列表数据统一居中 */
:deep(.el-table .cell) {
  text-align: center;
}

/* 起止时间必须单行展示，不允许折行 */
:deep(.nowrap-cell .cell) {
  white-space: nowrap;
}

/**
 * 日期时间面板兜底：视口较矮时（如 1366x768）面板整体高度可能超出可视区，
 * 底部「确定」按钮会落在屏幕外；限制最大高度并允许面板内部滚动，按钮始终可达。
 */
:deep(.semester-picker-panel) {
  max-height: 72vh;
  overflow-y: auto;
}

.search-bar__spacer {
  flex: 1;
}

.form-tip {
  width: 100%;
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.4;
  color: var(--el-text-color-secondary);
}
</style>
