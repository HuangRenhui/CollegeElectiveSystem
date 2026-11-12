<template>
  <div class="page-container">
    <el-tabs v-model="activeTab" type="border-card" class="base-tabs">
      <!-- 院系 -->
      <el-tab-pane label="院系管理" name="department">
        <div class="table-toolbar">
          <div class="toolbar-left">
            <el-input v-model="deptKeyword" placeholder="搜索院系" clearable style="width: 200px" @keyup.enter="searchDepartments" />
            <el-button type="primary" :icon="Plus" @click="openDeptForm()">新增院系</el-button>
            <el-button :icon="Upload" @click="deptImportVisible = true">批量导入</el-button>
            <ExcelExportButton
              module="department"
              title="院系"
              :selected-ids="deptSelection.map((item) => item.id)"
              :params="deptExportParams"
            />
            <el-button type="danger" plain :disabled="!deptSelection.length" @click="handleBatchDeleteDept">
              批量删除
            </el-button>
            <span v-if="deptSelection.length" class="text-muted">已选 {{ deptSelection.length }} 项</span>
          </div>
        </div>
        <div ref="deptTableWrapRef" class="table-fill">
          <el-table v-loading="loading" :data="deptPaged" stripe border scrollbar-always-on :height="deptTableHeight" @selection-change="handleDeptSelection">
            <el-table-column type="selection" width="45" />
            <el-table-column prop="deptCode" label="院系编码" width="120" />
            <el-table-column prop="deptName" label="院系名称" min-width="200" />
            <el-table-column prop="deanName" label="负责人" width="120" />
            <el-table-column prop="contactPhone" label="联系电话" width="150" />
            <el-table-column prop="description" label="简介" min-width="200" show-overflow-tooltip />
            <el-table-column prop="sort" label="排序" width="80" />
            <el-table-column label="操作" width="150" fixed="right" align="center">
              <template #default="{ row }">
                <div class="row-actions">
                  <el-button link type="primary" @click="openDeptForm(row)">编辑</el-button>
                  <el-button link type="danger" @click="handleDeleteDept(row)">删除</el-button>
                </div>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <div class="pagination-wrapper">
          <el-pagination
            v-model:current-page="deptPage.pageNum"
            v-model:page-size="deptPage.pageSize"
            :page-sizes="[10, 20, 50]"
            :total="departments.length"
            layout="total, sizes, prev, pager, next, jumper"
          />
        </div>
      </el-tab-pane>

      <!-- 专业 -->
      <el-tab-pane label="专业管理" name="major">
        <div class="table-toolbar">
          <div class="toolbar-left">
            <el-select v-model="majorDeptId" placeholder="按院系筛选" clearable style="width: 200px" @change="searchMajors">
              <el-option v-for="d in departments" :key="d.id" :label="d.deptName" :value="d.id" />
            </el-select>
            <el-input v-model="majorKeyword" placeholder="搜索专业" clearable style="width: 200px" @keyup.enter="searchMajors" />
            <el-button type="primary" :icon="Plus" @click="openMajorForm()">新增专业</el-button>
            <el-button :icon="Upload" @click="majorImportVisible = true">批量导入</el-button>
            <ExcelExportButton
              module="major"
              title="专业"
              :selected-ids="majorSelection.map((item) => item.id)"
              :params="majorExportParams"
            />
            <el-button type="danger" plain :disabled="!majorSelection.length" @click="handleBatchDeleteMajor">
              批量删除
            </el-button>
            <span v-if="majorSelection.length" class="text-muted">已选 {{ majorSelection.length }} 项</span>
          </div>
        </div>
        <div ref="majorTableWrapRef" class="table-fill">
          <el-table v-loading="loading" :data="majorPaged" stripe border scrollbar-always-on :height="majorTableHeight" @selection-change="handleMajorSelection">
            <el-table-column type="selection" width="45" />
            <el-table-column prop="majorCode" label="专业编码" width="120" />
            <el-table-column prop="majorName" label="专业名称" min-width="180" />
            <el-table-column label="所属院系" min-width="180">
              <template #default="{ row }">{{ deptName(row.deptId) }}</template>
            </el-table-column>
            <el-table-column prop="degreeType" label="培养层次" width="110" />
            <el-table-column prop="duration" label="学制(年)" width="100" />
            <el-table-column prop="description" label="简介" min-width="200" show-overflow-tooltip />
            <el-table-column label="操作" width="150" fixed="right" align="center">
              <template #default="{ row }">
                <div class="row-actions">
                  <el-button link type="primary" @click="openMajorForm(row)">编辑</el-button>
                  <el-button link type="danger" @click="handleDeleteMajor(row)">删除</el-button>
                </div>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <div class="pagination-wrapper">
          <el-pagination
            v-model:current-page="majorPage.pageNum"
            v-model:page-size="majorPage.pageSize"
            :page-sizes="[10, 20, 50]"
            :total="majors.length"
            layout="total, sizes, prev, pager, next, jumper"
          />
        </div>
      </el-tab-pane>

      <!-- 教室 -->
      <el-tab-pane label="教室管理" name="classroom">
        <div class="table-toolbar">
          <div class="toolbar-left">
            <el-input v-model="roomKeyword" placeholder="搜索教室/教学楼" clearable style="width: 220px" @keyup.enter="searchClassrooms" />
            <el-button type="primary" :icon="Plus" @click="openRoomForm()">新增教室</el-button>
            <el-button :icon="Upload" @click="roomImportVisible = true">批量导入</el-button>
            <ExcelExportButton
              module="classroom"
              title="教室"
              :selected-ids="roomSelection.map((item) => item.id)"
              :params="roomExportParams"
            />
            <el-button type="danger" plain :disabled="!roomSelection.length" @click="handleBatchDeleteRoom">
              批量删除
            </el-button>
            <span v-if="roomSelection.length" class="text-muted">已选 {{ roomSelection.length }} 项</span>
          </div>
        </div>
        <div ref="roomTableWrapRef" class="table-fill">
          <el-table v-loading="loading" :data="roomPaged" stripe border scrollbar-always-on :height="roomTableHeight" @selection-change="handleRoomSelection">
            <el-table-column type="selection" width="45" />
            <el-table-column prop="roomNo" label="教室编号" width="130" />
            <el-table-column prop="building" label="教学楼" min-width="150" />
            <el-table-column prop="capacity" label="容纳人数" width="110" />
            <el-table-column label="类型" width="130">
              <template #default="{ row }">
                <el-tag :type="roomTypeTag(row.roomType)" size="small">{{ roomTypeText(row.roomType) }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">
                  {{ row.status === 1 ? '可用' : '停用' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="150" fixed="right" align="center">
              <template #default="{ row }">
                <div class="row-actions">
                  <el-button link type="primary" @click="openRoomForm(row)">编辑</el-button>
                  <el-button link type="danger" @click="handleDeleteRoom(row)">删除</el-button>
                </div>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <div class="pagination-wrapper">
          <el-pagination
            v-model:current-page="roomPage.pageNum"
            v-model:page-size="roomPage.pageSize"
            :page-sizes="[10, 20, 50]"
            :total="classrooms.length"
            layout="total, sizes, prev, pager, next, jumper"
          />
        </div>
      </el-tab-pane>
    </el-tabs>

    <!-- 院系表单 -->
    <el-dialog v-model="deptFormVisible" :title="deptForm.id ? '编辑院系' : '新增院系'" width="520px">
      <el-form ref="deptFormRef" :model="deptForm" :rules="deptRules" label-width="90px">
        <el-form-item label="院系编码" prop="deptCode">
          <el-input v-model="deptForm.deptCode" placeholder="如 CS" />
        </el-form-item>
        <el-form-item label="院系名称" prop="deptName">
          <el-input v-model="deptForm.deptName" placeholder="请输入院系名称" />
        </el-form-item>
        <el-form-item label="负责人" prop="deanName">
          <el-input v-model="deptForm.deanName" />
        </el-form-item>
        <el-form-item label="联系电话" prop="contactPhone">
          <el-input v-model="deptForm.contactPhone" />
        </el-form-item>
        <el-form-item label="排序" prop="sort">
          <el-input-number v-model="deptForm.sort" :min="0" :max="999" />
        </el-form-item>
        <el-form-item label="简介" prop="description">
          <el-input v-model="deptForm.description" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="deptFormVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitDept">保存</el-button>
      </template>
    </el-dialog>

    <!-- 专业表单 -->
    <el-dialog v-model="majorFormVisible" :title="majorForm.id ? '编辑专业' : '新增专业'" width="520px">
      <el-form ref="majorFormRef" :model="majorForm" :rules="majorRules" label-width="90px">
        <el-form-item label="专业编码" prop="majorCode">
          <el-input v-model="majorForm.majorCode" placeholder="如 CS01" />
        </el-form-item>
        <el-form-item label="专业名称" prop="majorName">
          <el-input v-model="majorForm.majorName" />
        </el-form-item>
        <el-form-item label="所属院系" prop="deptId">
          <el-select v-model="majorForm.deptId" style="width: 100%">
            <el-option v-for="d in departments" :key="d.id" :label="d.deptName" :value="d.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="培养层次" prop="degreeType">
          <el-select v-model="majorForm.degreeType" style="width: 100%">
            <el-option label="本科" value="本科" />
            <el-option label="专科" value="专科" />
            <el-option label="研究生" value="研究生" />
          </el-select>
        </el-form-item>
        <el-form-item label="学制(年)" prop="duration">
          <el-input-number v-model="majorForm.duration" :min="1" :max="8" />
        </el-form-item>
        <el-form-item label="简介" prop="description">
          <el-input v-model="majorForm.description" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="majorFormVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitMajor">保存</el-button>
      </template>
    </el-dialog>

    <!-- 教室表单 -->
    <el-dialog v-model="roomFormVisible" :title="roomForm.id ? '编辑教室' : '新增教室'" width="520px">
      <el-form ref="roomFormRef" :model="roomForm" :rules="roomRules" label-width="90px">
        <el-form-item label="教室编号" prop="roomNo">
          <el-input v-model="roomForm.roomNo" placeholder="如 A101" />
        </el-form-item>
        <el-form-item label="教学楼" prop="building">
          <el-input v-model="roomForm.building" placeholder="如 第一教学楼" />
        </el-form-item>
        <el-form-item label="容纳人数" prop="capacity">
          <el-input-number v-model="roomForm.capacity" :min="1" :max="1000" />
        </el-form-item>
        <el-form-item label="教室类型" prop="roomType">
          <el-select v-model="roomForm.roomType" style="width: 100%">
            <el-option v-for="item in ROOM_TYPE_OPTIONS" :key="item.value" v-bind="item" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态" prop="status">
          <el-radio-group v-model="roomForm.status">
            <el-radio :value="1">可用</el-radio>
            <el-radio :value="0">停用</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="roomFormVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submitRoom">保存</el-button>
      </template>
    </el-dialog>

    <ExcelImportDialog v-model="deptImportVisible" module="department" title="院系" @imported="loadDepartments" />
    <ExcelImportDialog v-model="majorImportVisible" module="major" title="专业" @imported="loadMajors" />
    <ExcelImportDialog v-model="roomImportVisible" module="classroom" title="教室" @imported="loadClassrooms" />
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Upload } from '@element-plus/icons-vue'
import {
  listDepartments, saveDepartment, deleteDepartment,
  listMajors, saveMajor, deleteMajor,
  listClassrooms, saveClassroom, deleteClassroom,
  batchDeleteDepartments, batchDeleteMajors, batchDeleteClassrooms
} from '@/api/admin'
import { confirmBatch, notifyBatchResult } from '@/utils/batch'
import ExcelImportDialog from '@/components/ExcelImportDialog.vue'
import ExcelExportButton from '@/components/ExcelExportButton.vue'
import { roomTypeText, roomTypeTag, ROOM_TYPE_OPTIONS } from '@/utils/dict'

defineOptions({ name: 'AdminBaseInfo' })

const activeTab = ref('department')
const loading = ref(false)
const submitting = ref(false)

const departments = ref([])
const majors = ref([])
const classrooms = ref([])

const deptImportVisible = ref(false)
const majorImportVisible = ref(false)
const roomImportVisible = ref(false)

const deptSelection = ref([])
const majorSelection = ref([])
const roomSelection = ref([])

const deptKeyword = ref('')
const majorKeyword = ref('')
const majorDeptId = ref(null)
const roomKeyword = ref('')

/** 三个页签各自的导出筛选条件，与页面上的搜索框保持同源 */
const deptExportParams = computed(() => ({ keyword: deptKeyword.value }))
const majorExportParams = computed(() => ({ keyword: majorKeyword.value, deptId: majorDeptId.value }))
const roomExportParams = computed(() => ({ keyword: roomKeyword.value }))

// 三个页签各自前端分页：接口返回全量列表，这里按页切片展示
const deptPage = reactive({ pageNum: 1, pageSize: 10 })
const majorPage = reactive({ pageNum: 1, pageSize: 10 })
const roomPage = reactive({ pageNum: 1, pageSize: 10 })

function pageSlice(list, page) {
  const start = (page.pageNum - 1) * page.pageSize
  return list.slice(start, start + page.pageSize)
}

/** 删除后当前页可能越界，回退到最后一页 */
function clampPage(page, total) {
  const maxPage = Math.max(1, Math.ceil(total / page.pageSize))
  if (page.pageNum > maxPage) page.pageNum = maxPage
}

const deptPaged = computed(() => pageSlice(departments.value, deptPage))
const majorPaged = computed(() => pageSlice(majors.value, majorPage))
const roomPaged = computed(() => pageSlice(classrooms.value, roomPage))

// 三个页签的表格按面板剩余高度撑满，分页条贴底，页面不出现纵向滚动条
const deptTableWrapRef = ref()
const majorTableWrapRef = ref()
const roomTableWrapRef = ref()
const deptTableHeight = ref(300)
const majorTableHeight = ref(300)
const roomTableHeight = ref(300)

function measureTabTable(wrapRef, heightRef) {
  const el = wrapRef.value
  // 未激活的页签是 display:none，高度为 0，跳过
  if (!el || !el.clientHeight) return
  heightRef.value = Math.max(120, el.clientHeight)
}

function measureTabTables() {
  measureTabTable(deptTableWrapRef, deptTableHeight)
  measureTabTable(majorTableWrapRef, majorTableHeight)
  measureTabTable(roomTableWrapRef, roomTableHeight)
}

const deptFormVisible = ref(false)
const deptFormRef = ref()
const deptForm = reactive({ id: null, deptCode: '', deptName: '', deanName: '', contactPhone: '', sort: 0, description: '' })
const deptRules = {
  deptCode: [{ required: true, message: '请输入院系编码', trigger: 'blur' }],
  deptName: [{ required: true, message: '请输入院系名称', trigger: 'blur' }]
}

const majorFormVisible = ref(false)
const majorFormRef = ref()
const majorForm = reactive({ id: null, majorCode: '', majorName: '', deptId: null, degreeType: '本科', duration: 4, description: '' })
const majorRules = {
  majorCode: [{ required: true, message: '请输入专业编码', trigger: 'blur' }],
  majorName: [{ required: true, message: '请输入专业名称', trigger: 'blur' }],
  deptId: [{ required: true, message: '请选择所属院系', trigger: 'change' }]
}

const roomFormVisible = ref(false)
const roomFormRef = ref()
const roomForm = reactive({ id: null, roomNo: '', building: '', capacity: 60, roomType: 'NORMAL', status: 1 })
const roomRules = {
  roomNo: [{ required: true, message: '请输入教室编号', trigger: 'blur' }],
  building: [{ required: true, message: '请输入教学楼', trigger: 'blur' }]
}

onMounted(async () => {
  await loadDepartments()
  await Promise.all([loadMajors(), loadClassrooms()])
  await nextTick()
  measureTabTables()
  window.addEventListener('resize', measureTabTables)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', measureTabTables)
})

watch(activeTab, async () => {
  await nextTick()
  measureTabTables()
})

async function loadDepartments() {
  loading.value = true
  try {
    const { data } = await listDepartments({ keyword: deptKeyword.value })
    departments.value = data || []
    clampPage(deptPage, departments.value.length)
  } finally {
    loading.value = false
  }
}

async function loadMajors() {
  loading.value = true
  try {
    const { data } = await listMajors({ deptId: majorDeptId.value, keyword: majorKeyword.value })
    majors.value = data || []
    clampPage(majorPage, majors.value.length)
  } finally {
    loading.value = false
  }
}

async function loadClassrooms() {
  loading.value = true
  try {
    const { data } = await listClassrooms({ keyword: roomKeyword.value })
    classrooms.value = data || []
    clampPage(roomPage, classrooms.value.length)
  } finally {
    loading.value = false
  }
}

// 搜索条件变化时回到第一页，避免停留在越界页码
function searchDepartments() {
  deptPage.pageNum = 1
  loadDepartments()
}

function searchMajors() {
  majorPage.pageNum = 1
  loadMajors()
}

function searchClassrooms() {
  roomPage.pageNum = 1
  loadClassrooms()
}

function deptName(deptId) {
  return departments.value.find((d) => d.id === deptId)?.deptName || '-'
}



// ---------------------------- 院系 ----------------------------
function openDeptForm(row) {
  deptFormVisible.value = true
  Object.assign(deptForm, row
    ? { ...row }
    : { id: null, deptCode: '', deptName: '', deanName: '', contactPhone: '', sort: 0, description: '' })
}

async function submitDept() {
  await deptFormRef.value.validate()
  submitting.value = true
  try {
    await saveDepartment(deptForm)
    ElMessage.success('保存成功')
    deptFormVisible.value = false
    await loadDepartments()
  } finally {
    submitting.value = false
  }
}

function handleDeleteDept(row) {
  ElMessageBox.confirm(`确定删除院系「${row.deptName}」吗？`, '删除确认', { type: 'warning' })
    .then(async () => {
      await deleteDepartment(row.id)
      ElMessage.success('删除成功')
      await loadDepartments()
    })
    .catch(() => {})
}

// ---------------------------- 专业 ----------------------------
function openMajorForm(row) {
  majorFormVisible.value = true
  Object.assign(majorForm, row
    ? { ...row }
    : { id: null, majorCode: '', majorName: '', deptId: null, degreeType: '本科', duration: 4, description: '' })
}

async function submitMajor() {
  await majorFormRef.value.validate()
  submitting.value = true
  try {
    await saveMajor(majorForm)
    ElMessage.success('保存成功')
    majorFormVisible.value = false
    await loadMajors()
  } finally {
    submitting.value = false
  }
}

function handleDeleteMajor(row) {
  ElMessageBox.confirm(`确定删除专业「${row.majorName}」吗？`, '删除确认', { type: 'warning' })
    .then(async () => {
      await deleteMajor(row.id)
      ElMessage.success('删除成功')
      await loadMajors()
    })
    .catch(() => {})
}

// ---------------------------- 教室 ----------------------------
function openRoomForm(row) {
  roomFormVisible.value = true
  Object.assign(roomForm, row
    ? { ...row }
    : { id: null, roomNo: '', building: '', capacity: 60, roomType: 'NORMAL', status: 1 })
}

async function submitRoom() {
  await roomFormRef.value.validate()
  submitting.value = true
  try {
    await saveClassroom(roomForm)
    ElMessage.success('保存成功')
    roomFormVisible.value = false
    await loadClassrooms()
  } finally {
    submitting.value = false
  }
}

function handleDeleteRoom(row) {
  ElMessageBox.confirm(`确定删除教室「${row.building}${row.roomNo}」吗？`, '删除确认', { type: 'warning' })
    .then(async () => {
      await deleteClassroom(row.id)
      ElMessage.success('删除成功')
      await loadClassrooms()
    })
    .catch(() => {})
}

// ---------------------------- 批量删除 ----------------------------

function handleDeptSelection(rows) {
  deptSelection.value = rows || []
}

function handleMajorSelection(rows) {
  majorSelection.value = rows || []
}

function handleRoomSelection(rows) {
  roomSelection.value = rows || []
}

async function handleBatchDeleteDept() {
  const ids = deptSelection.value.map((row) => row.id)
  try {
    await confirmBatch(
      `确定删除选中的 ${ids.length} 个院系吗？院系下还有专业/学生/教师的会被跳过并返回原因。`,
      '批量删除确认'
    )
  } catch {
    return
  }
  const { data, message } = await batchDeleteDepartments(ids)
  notifyBatchResult(data, message)
  await loadDepartments()
  await loadMajors()
}

async function handleBatchDeleteMajor() {
  const ids = majorSelection.value.map((row) => row.id)
  try {
    await confirmBatch(
      `确定删除选中的 ${ids.length} 个专业吗？专业下还有学生的会被跳过并返回原因。`,
      '批量删除确认'
    )
  } catch {
    return
  }
  const { data, message } = await batchDeleteMajors(ids)
  notifyBatchResult(data, message)
  await loadMajors()
}

async function handleBatchDeleteRoom() {
  const ids = roomSelection.value.map((row) => row.id)
  try {
    await confirmBatch(`确定删除选中的 ${ids.length} 间教室吗？`, '批量删除确认')
  } catch {
    return
  }
  const { data, message } = await batchDeleteClassrooms(ids)
  notifyBatchResult(data, message)
  await loadClassrooms()
}
</script>

<style lang="scss" scoped>
/* 列表数据统一居中 */
:deep(.el-table .cell) {
  text-align: center;
}

/* 页签占满视口，激活面板内部纵向排列：工具栏固定 + 表格撑满 + 分页贴底 */
.base-tabs {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;

  :deep(.el-tabs__header) {
    flex-shrink: 0;
  }

  :deep(.el-tabs__content) {
    flex: 1;
    min-height: 0;
  }

  :deep(.el-tab-pane) {
    height: 100%;
    display: flex;
    flex-direction: column;
  }
}

.table-fill {
  flex: 1;
  min-height: 0;
}

/* 操作列：按钮单行并排、垂直居中，窄窗口下也不折行 */
.row-actions {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12px;
  white-space: nowrap;

  :deep(.el-button) {
    margin-left: 0;
    flex: 0 0 auto;
  }
}

/* 工具栏：输入框/下拉/按钮按内容宽度排列，不互相挤压，"已选 N 项"不换行 */
.table-toolbar {
  :deep(.el-input),
  :deep(.el-select),
  :deep(.el-button) {
    flex: 0 0 auto;
  }

  .text-muted {
    white-space: nowrap;
  }
}
</style>
