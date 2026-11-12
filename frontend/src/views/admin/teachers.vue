<template>
  <div class="page-container">
    <div class="search-bar">
      <el-input v-model="query.keyword" placeholder="工号 / 姓名" clearable style="width: 200px" @keyup.enter="handleSearch" />
      <el-select v-model="query.deptId" placeholder="院系" clearable style="width: 190px" @change="handleSearch">
        <el-option v-for="d in departments" :key="d.id" :label="d.deptName" :value="d.id" />
      </el-select>
      <el-select v-model="query.title" placeholder="职称" clearable style="width: 140px" @change="handleSearch">
        <el-option v-for="item in TITLE_OPTIONS" :key="item.value" v-bind="item" />
      </el-select>
      <el-button type="primary" @click="handleSearch">查询</el-button>
      <el-button @click="handleReset">重置</el-button>
    </div>

    <el-card shadow="never">
      <div class="table-toolbar">
        <div class="toolbar-left">
          <el-button type="primary" :icon="Plus" @click="openForm()">新增教师</el-button>
          <el-button :icon="Upload" @click="importVisible = true">批量导入</el-button>
          <ExcelExportButton
            module="teacher"
            title="教师"
            :selected-ids="selection.map((item) => item.id)"
            :params="exportParams"
          />
          <el-divider direction="vertical" />
          <el-button :disabled="!selection.length" @click="handleBatchStatus(1)">批量启用</el-button>
          <el-button :disabled="!selection.length" @click="handleBatchStatus(0)">批量禁用</el-button>
          <el-button :disabled="!selection.length" @click="handleBatchResetPassword">批量重置密码</el-button>
          <el-button type="danger" plain :disabled="!selection.length" @click="handleBatchDelete">
            批量删除
          </el-button>
          <span v-if="selection.length" class="text-muted">已选 {{ selection.length }} 项</span>
          <!-- 初始密码说明收进提示图标，悬停查看，避免占用工具栏空间 -->
          <el-tooltip v-else content="新建账号的初始密码为 123456" placement="top">
            <el-icon class="toolbar-hint"><InfoFilled /></el-icon>
          </el-tooltip>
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
        <el-table-column prop="teacherNo" label="工号" width="130" />
        <el-table-column prop="realName" label="姓名" width="110" />
        <el-table-column label="性别" width="80">
          <template #default="{ row }">{{ genderText(row.gender) }}</template>
        </el-table-column>
        <el-table-column prop="deptName" label="所属院系" width="200" show-overflow-tooltip />
        <el-table-column prop="title" label="职称" width="100" />
        <el-table-column prop="researchArea" label="研究方向" min-width="180" show-overflow-tooltip />
        <el-table-column prop="phone" label="手机号" width="130" />
        <el-table-column prop="email" label="邮箱" min-width="180" show-overflow-tooltip />
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="userStatusTag(row.status)" size="small">
              {{ userStatusText(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="270" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="openForm(row)">编辑</el-button>
            <el-button link type="warning" @click="handleResetPassword(row)">重置密码</el-button>
            <el-button link :type="row.status === 1 ? 'warning' : 'success'" @click="toggleStatus(row)">
              {{ row.status === 1 ? '禁用' : '启用' }}
            </el-button>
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

    <el-dialog v-model="formVisible" :title="form.id ? '编辑教师' : '新增教师'" width="600px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="工号" prop="teacherNo">
              <el-input v-model="form.teacherNo" placeholder="同时作为登录账号" :disabled="!!form.id" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="姓名" prop="realName">
              <el-input v-model="form.realName" placeholder="请输入姓名" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="性别" prop="gender">
              <el-radio-group v-model="form.gender">
                <el-radio v-for="item in GENDER_OPTIONS" :key="item.value" :value="item.value">
                  {{ item.label }}
                </el-radio>
              </el-radio-group>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="院系" prop="deptId">
              <el-select v-model="form.deptId" placeholder="请选择院系" style="width: 100%">
                <el-option v-for="d in departments" :key="d.id" :label="d.deptName" :value="d.id" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="职称" prop="title">
              <el-select v-model="form.title" placeholder="请选择职称" clearable style="width: 100%">
                <el-option v-for="item in TITLE_OPTIONS" :key="item.value" v-bind="item" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="手机号" prop="phone">
              <el-input v-model="form.phone" placeholder="请输入手机号" maxlength="11" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="邮箱" prop="email">
              <el-input v-model="form.email" placeholder="请输入邮箱" />
            </el-form-item>
          </el-col>
          <el-col :span="24">
            <el-form-item label="研究方向" prop="researchArea">
              <el-input v-model="form.researchArea" type="textarea" :rows="2" maxlength="200" show-word-limit />
            </el-form-item>
          </el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="formVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitForm">保存</el-button>
      </template>
    </el-dialog>

    <!-- 重置密码 -->
    <el-dialog v-model="pwdVisible" title="重置登录密码" width="520px" :close-on-click-modal="false">
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        title="重置说明"
        description="重置后该教师当前登录状态会立即失效，需使用新密码重新登录。请通过安全渠道将新密码告知教师本人。"
      />

      <el-form label-width="90px" class="mt-16">
        <el-form-item label="教师">
          <span>{{ pwdTarget.realName }}（工号：{{ pwdTarget.teacherNo }}）</span>
        </el-form-item>
        <el-form-item label="重置方式">
          <el-radio-group v-model="pwdMode">
            <el-radio value="default">重置为初始密码</el-radio>
            <el-radio value="custom">自定义新密码</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="pwdMode === 'default'" label="初始密码">
          <el-tag type="info" size="large">{{ DEFAULT_PASSWORD }}</el-tag>
          <div class="form-tip">与新建账号时下发的初始密码一致。</div>
        </el-form-item>
        <el-form-item v-else label="新密码">
          <el-input
            v-model="pwdForm.newPassword"
            type="password"
            show-password
            placeholder="请输入 6-20 位新密码"
            maxlength="20"
          />
          <div class="form-tip">长度 6-20 位，建议包含字母与数字组合。</div>
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="pwdVisible = false">取消</el-button>
        <el-button type="primary" :loading="resetting" @click="submitResetPassword">确定重置</el-button>
      </template>
    </el-dialog>

    <ExcelImportDialog v-model="importVisible" module="teacher" title="教师" @imported="loadData" />
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Upload, InfoFilled } from '@element-plus/icons-vue'
import {
  pageTeachers, createTeacher, updateTeacher, deleteTeacher, updateTeacherStatus, listDepartments,
  resetUserPassword, batchTeacherStatus, batchResetTeacherPassword, batchDeleteTeachers
} from '@/api/admin'
import { confirmBatch, notifyBatchResult } from '@/utils/batch'
import ExcelImportDialog from '@/components/ExcelImportDialog.vue'
import ExcelExportButton from '@/components/ExcelExportButton.vue'
import { genderText, userStatusText, userStatusTag, GENDER_OPTIONS, TITLE_OPTIONS } from '@/utils/dict'

defineOptions({ name: 'AdminTeachers' })

/** 新建账号与重置时使用的初始密码 */
const DEFAULT_PASSWORD = '123456'

const loading = ref(false)
const submitting = ref(false)
const resetting = ref(false)
const formVisible = ref(false)

const pwdVisible = ref(false)
const pwdMode = ref('default')
const pwdTarget = reactive({})
const pwdForm = reactive({ newPassword: '' })

const importVisible = ref(false)
const selection = ref([])

const list = ref([])
const total = ref(0)
const departments = ref([])

const query = reactive({ pageNum: 1, pageSize: 10, keyword: '', deptId: null, title: '' })

/** 导出用的筛选条件：与列表查询同源，不含分页参数 */
const exportParams = computed(() => ({
  keyword: query.keyword,
  deptId: query.deptId,
  title: query.title
}))

const formRef = ref()
const form = reactive({
  id: null,
  teacherNo: '',
  realName: '',
  gender: 1,
  phone: '',
  email: '',
  deptId: null,
  title: '',
  researchArea: ''
})

const rules = {
  teacherNo: [{ required: true, message: '请输入工号', trigger: 'blur' }],
  realName: [{ required: true, message: '请输入姓名', trigger: 'blur' }],
  deptId: [{ required: true, message: '请选择院系', trigger: 'change' }],
  phone: [{ pattern: /^$|^1[3-9]\d{9}$/, message: '手机号格式不正确', trigger: 'blur' }],
  email: [{ type: 'email', message: '邮箱格式不正确', trigger: 'blur' }]
}

onMounted(async () => {
  try {
    const { data } = await listDepartments({})
    departments.value = data || []
  } catch {
    departments.value = []
  }
  loadData()
})

async function loadData() {
  loading.value = true
  try {
    const { data } = await pageTeachers(query)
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
  Object.assign(query, { pageNum: 1, keyword: '', deptId: null, title: '' })
  loadData()
}

function openForm(row) {
  formVisible.value = true
  if (row) {
    Object.assign(form, {
      id: row.id,
      teacherNo: row.teacherNo,
      realName: row.realName,
      gender: row.gender ?? 1,
      phone: row.phone || '',
      email: row.email || '',
      deptId: row.deptId,
      title: row.title || '',
      researchArea: row.researchArea || ''
    })
  } else {
    Object.assign(form, {
      id: null,
      teacherNo: '',
      realName: '',
      gender: 1,
      phone: '',
      email: '',
      deptId: null,
      title: '',
      researchArea: ''
    })
  }
}

async function submitForm() {
  await formRef.value.validate()
  submitting.value = true
  try {
    if (form.id) {
      await updateTeacher(form)
      ElMessage.success('教师信息修改成功')
    } else {
      await createTeacher(form)
      ElMessage.success('教师创建成功，初始密码 123456')
    }
    formVisible.value = false
    loadData()
  } finally {
    submitting.value = false
  }
}

async function toggleStatus(row) {
  const next = row.status === 1 ? 0 : 1
  await updateTeacherStatus(row.id, next)
  ElMessage.success(next === 1 ? '账号已启用' : '账号已禁用')
  loadData()
}

// ---------------- 批量操作 ----------------

function handleSelectionChange(rows) {
  selection.value = rows || []
}

async function handleBatchStatus(status) {
  const ids = selection.value.map((row) => row.id)
  const action = status === 1 ? '启用' : '禁用'
  try {
    await confirmBatch(
      `确定${action}选中的 ${ids.length} 名教师账号吗？${status === 0 ? '禁用后教师将立即被踢下线。' : ''}`
    )
  } catch {
    return
  }
  const { data, message } = await batchTeacherStatus(ids, status)
  notifyBatchResult(data, message)
  loadData()
}

async function handleBatchResetPassword() {
  const ids = selection.value.map((row) => row.id)
  try {
    await confirmBatch(
      `确定把选中的 ${ids.length} 名教师密码重置为初始密码 ${DEFAULT_PASSWORD} 吗？`,
      '批量重置密码'
    )
  } catch {
    return
  }
  const { data, message } = await batchResetTeacherPassword(ids)
  notifyBatchResult(data, message)
}

async function handleBatchDelete() {
  const ids = selection.value.map((row) => row.id)
  try {
    await confirmBatch(
      `确定删除选中的 ${ids.length} 名教师吗？仍有授课任务的教师会被跳过并返回原因。`,
      '批量删除确认'
    )
  } catch {
    return
  }
  const { data, message } = await batchDeleteTeachers(ids)
  notifyBatchResult(data, message)
  loadData()
}

function handleResetPassword(row) {
  if (!row.userId) {
    ElMessage.warning('该教师未关联登录账号，无法重置密码')
    return
  }
  Object.assign(pwdTarget, row)
  pwdMode.value = 'default'
  pwdForm.newPassword = ''
  pwdVisible.value = true
}

async function submitResetPassword() {
  const newPassword = pwdMode.value === 'default' ? DEFAULT_PASSWORD : pwdForm.newPassword.trim()

  if (newPassword.length < 6 || newPassword.length > 20) {
    ElMessage.warning('密码长度需为 6-20 位')
    return
  }

  resetting.value = true
  try {
    await resetUserPassword(pwdTarget.userId, newPassword)
    pwdVisible.value = false
    ElMessage.success(
      pwdMode.value === 'default'
        ? `已重置为初始密码 ${DEFAULT_PASSWORD}，请告知教师及时修改`
        : '密码重置成功，请告知教师及时修改'
    )
  } catch {
    // 错误已由请求拦截器提示
  } finally {
    resetting.value = false
  }
}

function handleDelete(row) {
  ElMessageBox.confirm(`确定要删除教师「${row.realName}」吗？`, '删除确认', { type: 'warning' })
    .then(async () => {
      await deleteTeacher(row.id)
      ElMessage.success('删除成功')
      loadData()
    })
    .catch(() => {})
}
</script>

<style lang="scss" scoped>
/* 列表数据统一居中 */
:deep(.el-table .cell) {
  text-align: center;
}

/* 工具栏提示图标：鼠标悬停显示初始密码说明 */
.toolbar-hint {
  color: #909399;
  cursor: help;

  &:hover {
    color: var(--el-color-primary);
  }
}

.form-tip {
  font-size: 12px;
  color: #909399;
  line-height: 1.6;
}
</style>
