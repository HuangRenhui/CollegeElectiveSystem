<template>
  <div class="page-container">
    <div class="search-bar">
      <el-input v-model="query.keyword" placeholder="搜索学期名称" clearable style="width: 220px" @keyup.enter="handleSearch" />
      <el-button type="primary" @click="handleSearch">查询</el-button>
      <div class="search-bar__spacer"></div>
      <el-button type="primary" :icon="Plus" @click="openForm()">新增学期</el-button>
    </div>

    <el-card shadow="never">
      <div class="table-toolbar">
        <div class="toolbar-left">
          <el-button type="danger" plain :disabled="!selection.length" @click="handleBatchDelete">
            批量删除
          </el-button>
          <span v-if="selection.length" class="text-muted">已选 {{ selection.length }} 个学期</span>
        </div>
      </div>

      <el-table
        v-loading="loading"
        :data="list"
        stripe
        border
        scrollbar-always-on
        height="calc(100vh - 310px)"
        @selection-change="handleSelectionChange"
      >
        <el-table-column type="selection" width="45" fixed="left" />
        <el-table-column prop="semesterCode" label="学期编码" width="140" />
        <el-table-column prop="semesterName" label="学期名称" min-width="240">
          <template #default="{ row }">
            <span>{{ row.semesterName }}</span>
            <!-- 标识直接跟在名称后：原「当前学期」列在横向滚动后不可见，用户看不到设置结果 -->
            <el-tag v-if="row.isCurrent === 1" type="success" effect="dark" size="small" class="current-tag">
              当前学期
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="起止日期" width="230">
          <template #default="{ row }">
            {{ row.startDate }} ~ {{ row.endDate }}
          </template>
        </el-table-column>
        <el-table-column label="志愿填报时间" min-width="280">
          <template #default="{ row }">
            <span v-if="row.wishStartTime || row.selectStartTime">
              {{ formatDateTime(row.wishStartTime || row.selectStartTime) }}
              ~
              {{ formatDateTime(row.wishEndTime || row.selectEndTime) }}
            </span>
            <span v-else class="text-muted">未设置</span>
          </template>
        </el-table-column>
        <el-table-column label="评价时间" width="295">
          <template #default="{ row }">
            <span v-if="row.reviewStartTime">
              {{ formatDateTime(row.reviewStartTime) }} ~ {{ formatDateTime(row.reviewEndTime) }}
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
        <el-table-column label="操作" width="220" fixed="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button link type="primary" @click="openForm(row)">编辑</el-button>
              <el-button v-if="row.isCurrent !== 1" link type="success" @click="setCurrent(row)">设为当前</el-button>
              <el-button link type="danger" @click="handleDelete(row)">删除</el-button>
            </div>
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

    <el-dialog v-model="formVisible" :title="form.id ? '编辑学期' : '新增学期'" width="600px">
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
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="志愿填报时间" prop="wishRange" required>
          <el-date-picker
            v-model="wishRange"
            type="datetimerange"
            :clearable="false"
            value-format="YYYY-MM-DD HH:mm:ss"
            range-separator="至"
            start-placeholder="开放时间"
            end-placeholder="截止时间"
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
import {
  pageSemesters, saveSemester, setCurrentSemester, deleteSemester, batchDeleteSemesters
} from '@/api/admin'
import { confirmBatch, notifyBatchResult } from '@/utils/batch'
import { formatDateTime } from '@/utils/datetime'
import { semesterStatusText, semesterStatusTag, SEMESTER_STATUS_OPTIONS } from '@/utils/dict'

defineOptions({ name: 'AdminSemesters' })

const loading = ref(false)
const submitting = ref(false)
const formVisible = ref(false)

const selection = ref([])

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
  wishStartTime: '',
  wishEndTime: '',
  reviewStartTime: '',
  reviewEndTime: '',
  totalWeeks: 20,
  status: 0,
  isCurrent: 0
})

const dateRange = ref([])
const wishRange = ref([])
const reviewRange = ref([])

const rules = {
  semesterCode: [{ required: true, message: '请输入学期编码', trigger: 'blur' }],
  semesterName: [{ required: true, message: '请输入学期名称', trigger: 'blur' }]
}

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
      wishStartTime: row.wishStartTime,
      wishEndTime: row.wishEndTime,
      reviewStartTime: row.reviewStartTime,
      reviewEndTime: row.reviewEndTime,
      totalWeeks: row.totalWeeks ?? 20,
      status: row.status ?? 0,
      isCurrent: row.isCurrent ?? 0
    })
    dateRange.value = row.startDate && row.endDate ? [row.startDate, row.endDate] : []
    const wishStart = row.wishStartTime || row.selectStartTime
    const wishEnd = row.wishEndTime || row.selectEndTime
    wishRange.value = wishStart && wishEnd ? [wishStart, wishEnd] : []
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
      wishStartTime: '',
      wishEndTime: '',
      reviewStartTime: '',
      reviewEndTime: '',
      totalWeeks: 20,
      status: 0,
      isCurrent: 0
    })
    dateRange.value = []
    wishRange.value = []
    reviewRange.value = []
  }
}

async function submitForm() {
  await formRef.value.validate()

  if (!dateRange.value?.length) {
    ElMessage.error('请选择学期起止日期')
    return
  }

  // 填报窗口为抽签的必要条件：截止时刻同时用于自动出结果的触发判断，故必填
  if (!wishRange.value?.length) {
    ElMessage.error('请选择志愿填报时间')
    return
  }
  // 后端统一返回/提交 yyyy-MM-dd HH:mm:ss，同格式可直接比较；相等会写出零长度窗口
  const [wishStart, wishEnd] = wishRange.value
  if (wishStart && wishEnd && wishEnd <= wishStart) {
    ElMessage.error('志愿填报截止时间必须晚于开始时间')
    return
  }

  const payload = {
    ...form,
    startDate: dateRange.value[0],
    endDate: dateRange.value[1],
    wishStartTime: wishRange.value?.[0] || null,
    wishEndTime: wishRange.value?.[1] || null,
    // 兼容旧字段：历史报表/导出仍读取 select_* 两列
    selectStartTime: wishRange.value?.[0] || null,
    selectEndTime: wishRange.value?.[1] || null,
    reviewStartTime: reviewRange.value?.[0] || null,
    reviewEndTime: reviewRange.value?.[1] || null
  }

  submitting.value = true
  try {
    await saveSemester(payload)
    ElMessage.success('保存成功')
    formVisible.value = false
    loadData()
  } finally {
    submitting.value = false
  }
}

async function setCurrent(row) {
  await ElMessageBox.confirm(`确定将「${row.semesterName}」设为当前学期吗？`, '提示', { type: 'warning' })
  await setCurrentSemester(row.id)
  ElMessage.success('已设为当前学期')
  loadData()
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
      `确定删除选中的 ${ids.length} 个学期吗？当前学期、以及已有课程或选课数据的学期会被跳过并返回原因。`,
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

.row-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  white-space: nowrap;

  :deep(.el-button) {
    margin-left: 0;
    flex: 0 0 auto;
  }
}

/* 当前学期标识：跟在学期名称后，不依赖横向滚动即可看到 */
.current-tag {
  margin-left: 8px;
  vertical-align: middle;
}
</style>
