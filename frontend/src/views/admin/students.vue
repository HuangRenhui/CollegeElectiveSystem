<template>
  <div class="page-container">
    <div class="search-bar">
      <el-input v-model="query.keyword" placeholder="学号 / 姓名 / 班级" clearable style="width: 200px" @keyup.enter="handleSearch" />
      <el-select v-model="query.deptId" placeholder="院系" clearable style="width: 180px" @change="onDeptChange">
        <el-option v-for="d in departments" :key="d.id" :label="d.deptName" :value="d.id" />
      </el-select>
      <el-select v-model="query.majorId" placeholder="专业" clearable style="width: 180px" @change="handleSearch">
        <el-option v-for="m in majors" :key="m.id" :label="m.majorName" :value="m.id" />
      </el-select>
      <el-select v-model="query.gradeYear" placeholder="年级" clearable style="width: 110px" @change="handleSearch">
        <el-option v-for="year in [1, 2, 3, 4]" :key="year" :label="`${year}年级`" :value="year" />
      </el-select>
      <el-button type="primary" @click="handleSearch">查询</el-button>
      <el-button @click="handleReset">重置</el-button>
    </div>

    <el-card shadow="never">
      <div class="table-toolbar">
        <div class="toolbar-left">
          <el-button type="primary" :icon="Plus" @click="openForm()">新增学生</el-button>
          <el-button :icon="Upload" @click="importVisible = true">批量导入</el-button>
          <ExcelExportButton
            module="student"
            title="学生"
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
        <el-table-column type="selection" width="45" fixed="left" align="center" />
        <el-table-column prop="stuNo" label="学号" width="105" align="center" />
        <el-table-column prop="realName" label="姓名" width="80" align="center" />
        <el-table-column label="性别" width="56" align="center">
          <template #default="{ row }">{{ genderText(row.gender) }}</template>
        </el-table-column>
        <el-table-column prop="deptName" label="院系" min-width="100" align="center" show-overflow-tooltip />
        <el-table-column prop="majorName" label="专业" min-width="95" align="center" show-overflow-tooltip />
        <el-table-column prop="className" label="班级" width="95" align="center" show-overflow-tooltip />
        <el-table-column prop="gradeYear" label="年级" width="70" align="center">
          <template #default="{ row }">{{ row.gradeYear }}年级</template>
        </el-table-column>
        <!-- 学分上限：个人值为空表示跟随系统默认，这里直接显示默认值的具体数字，
             鼠标悬停再说明「未单独设置」，避免管理员看到「默认」却不知道是多少 -->
        <el-table-column label="学分上限" width="95" align="center">
          <template #default="{ row }">
            <el-tooltip
              v-if="row.creditLimit == null"
              :content="`未单独设置，跟随系统默认 ${defaultCreditLimit ?? '-'} 学分`"
              placement="top"
            >
              <span class="text-muted">{{ defaultCreditLimit ?? '-' }}</span>
            </el-tooltip>
            <span v-else>{{ row.creditLimit }}</span>
          </template>
        </el-table-column>
        <!-- 已修学分 = student.total_credit，由「成绩发布/撤回」链路维护（已修完且及格） -->
        <el-table-column label="已修学分" width="95" align="center">
          <template #default="{ row }">
            <span v-if="row.totalCredit != null" class="earned-credit">{{ row.totalCredit }}</span>
            <span v-else class="text-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column prop="phone" label="手机号" width="130" align="center" />
        <el-table-column label="状态" width="70" align="center">
          <template #default="{ row }">
            <el-tag :type="userStatusTag(row.status)" size="small">
              {{ userStatusText(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="185" fixed="right" align="center">
          <template #default="{ row }">
            <el-button link type="primary" @click="openForm(row)">编辑</el-button>
            <el-button link type="success" @click="openSelection(row)">代选课程</el-button>
            <el-dropdown>
              <el-button link type="primary">更多<el-icon><ArrowDown /></el-icon></el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item @click="handleResetPassword(row)">重置密码</el-dropdown-item>
                  <el-dropdown-item @click="toggleStatus(row)">
                    {{ row.status === 1 ? '禁用' : '启用' }}
                  </el-dropdown-item>
                  <el-dropdown-item divided @click="handleDelete(row)">删除</el-dropdown-item>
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

    <el-dialog v-model="formVisible" :title="form.id ? '编辑学生' : '新增学生'" width="640px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="学号" prop="stuNo">
              <el-input v-model="form.stuNo" placeholder="同时作为登录账号" :disabled="!!form.id" />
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
            <el-form-item label="手机号" prop="phone">
              <el-input v-model="form.phone" placeholder="请输入手机号" maxlength="11" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="院系" prop="deptId">
              <el-select v-model="form.deptId" placeholder="请选择院系" style="width: 100%" @change="onFormDeptChange">
                <el-option v-for="d in departments" :key="d.id" :label="d.deptName" :value="d.id" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="专业" prop="majorId">
              <el-select v-model="form.majorId" placeholder="请选择专业" style="width: 100%">
                <el-option v-for="m in formMajors" :key="m.id" :label="m.majorName" :value="m.id" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="行政班级" prop="className">
              <el-input v-model="form.className" placeholder="如 计科2601" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="年级" prop="gradeYear">
              <el-select v-model="form.gradeYear" style="width: 100%">
                <el-option v-for="year in [1, 2, 3, 4]" :key="year" :label="`${year}年级`" :value="year" />
              </el-select>
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="入学年份" prop="enrollYear">
              <el-input-number v-model="form.enrollYear" :min="2000" :max="2100" style="width: 100%" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="邮箱" prop="email">
              <el-input v-model="form.email" placeholder="请输入邮箱" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="学分上限" prop="creditLimit">
              <!-- 留空表示跟随系统默认上限，输入后只对当前学生生效 -->
              <el-input-number
                v-model="form.creditLimit"
                :min="0"
                :max="100"
                :precision="1"
                :step="1"
                :value-on-clear="null"
                controls-position="right"
                :placeholder="`留空则用系统默认（${defaultCreditLimit ?? '-'}）`"
                style="width: 100%"
              />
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
        description="重置后该学生当前登录状态会立即失效，需使用新密码重新登录。请通过安全渠道将新密码告知学生本人。"
      />

      <el-form label-width="90px" class="mt-16">
        <el-form-item label="学生">
          <span>{{ pwdTarget.realName }}（学号：{{ pwdTarget.stuNo }}）</span>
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
        <el-form-item v-else label="新密码" prop="newPassword">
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

    <!-- 教务代选 -->
    <el-dialog
      v-model="selectionVisible"
      width="900px"
      :close-on-click-modal="false"
    >
      <!-- 说明改为悬浮提示：默认不占版面，鼠标移到图标上再展开 -->
      <template #header>
        <div class="selection-dialog-header">
          <span class="selection-dialog-title">代选课程 - {{ selectionTarget.realName || '' }}</span>
          <el-tooltip placement="bottom-start" :show-after="200">
            <template #content>
              <div style="max-width: 380px; line-height: 1.7">
                代选用于处理学生错过选课时间、重修插班等特殊情况，不受选课时间窗口限制，但仍会校验学分上限、上课时间冲突、课程容量与重复选课（已选或已修完的课程不可再代选）。代选记录标记为「管理员代选」以便审计，请如实填写代选原因；退选仅对「已选课」且未录入成绩的课程开放。
              </div>
            </template>
            <el-icon class="selection-tip-icon" aria-label="教务代选说明"><InfoFilled /></el-icon>
          </el-tooltip>
        </div>
      </template>

      <el-descriptions :column="3" border class="mt-16">
        <el-descriptions-item label="学号">{{ selectionTarget.stuNo }}</el-descriptions-item>
        <el-descriptions-item label="姓名">{{ selectionTarget.realName }}</el-descriptions-item>
        <el-descriptions-item label="班级">{{ selectionTarget.className || '-' }}</el-descriptions-item>
        <el-descriptions-item label="当前学期">{{ currentSemesterName }}</el-descriptions-item>
        <el-descriptions-item label="已选学分">
          <span :class="{ 'text-danger': creditLimit > 0 && selectionSummary.credit > creditLimit }">
            {{ selectionSummary.credit }} / {{ creditLimit || '系统默认' }}
          </span>
        </el-descriptions-item>
        <el-descriptions-item label="已选门数">{{ selectionSummary.count }}</el-descriptions-item>
      </el-descriptions>

      <el-tabs v-model="selectionTab" class="mt-16">
        <!-- 已选课程 -->
        <el-tab-pane :label="`已选课程（${selectionSummary.count}）`" name="selected">
          <div class="selection-toolbar">
            <el-input
              v-model="selectionQuery.keyword"
              placeholder="课程名称 / 编号"
              clearable
              size="small"
              style="width: 200px"
              @keyup.enter="searchSelections"
            />
            <el-select
              v-model="selectionQuery.status"
              placeholder="选课状态"
              clearable
              size="small"
              style="width: 130px"
              @change="searchSelections"
            >
              <el-option v-for="o in SELECTION_STATUS_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
            </el-select>
            <el-select
              v-model="selectionQuery.selectType"
              placeholder="选课方式"
              clearable
              size="small"
              style="width: 140px"
              @change="searchSelections"
            >
              <el-option v-for="o in SELECT_TYPE_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
            </el-select>
            <el-button size="small" type="primary" @click="searchSelections">查询</el-button>
            <el-button size="small" @click="resetSelectionQuery">重置</el-button>
            <span class="text-muted" style="margin-left: auto">共 {{ selectionTotal }} 条记录</span>
          </div>

          <el-table :data="mySelections" size="small" v-loading="selectionLoading" empty-text="没有符合条件的选课记录">
            <el-table-column prop="courseCode" label="课程编号" width="110" />
            <el-table-column prop="courseName" label="课程名称" min-width="150" show-overflow-tooltip />
            <el-table-column prop="teacherName" label="教师" width="90" />
            <el-table-column prop="credit" label="学分" width="70" />
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag :type="selectionStatusTag(row.status)" size="small">
                  {{ selectionStatusText(row.status) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="选课方式" width="110">
              <template #default="{ row }">
                <el-tag :type="selectTypeTag(row.selectType)" size="small" effect="plain">
                  {{ selectTypeText(row.selectType) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="成绩" width="80" align="center">
              <template #default="{ row }">
                <span v-if="row.score !== null && row.score !== undefined">{{ row.score }}</span>
                <span v-else class="text-muted">-</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="90" fixed="right">
              <template #default="{ row }">
                <el-tooltip
                  v-if="row.status === 1"
                  :content="dropBlockReason(row)"
                  :disabled="!dropBlockReason(row)"
                  placement="top"
                >
                  <span>
                    <el-button
                      link
                      type="danger"
                      :disabled="!!dropBlockReason(row)"
                      :loading="operatingId === `drop-${row.courseId}`"
                      @click="handleAdminDrop(row)"
                    >
                      退选
                    </el-button>
                  </span>
                </el-tooltip>
                <el-tooltip v-else-if="row.status === 2" content="已修完的课程不可退选" placement="top">
                  <span class="text-muted">-</span>
                </el-tooltip>
                <span v-else class="text-muted">-</span>
              </template>
            </el-table-column>
          </el-table>

          <div class="pagination-wrapper">
            <el-pagination
              v-model:current-page="selectionQuery.pageNum"
              v-model:page-size="selectionQuery.pageSize"
              :page-sizes="[10, 20, 50]"
              :total="selectionTotal"
              layout="total, sizes, prev, pager, next"
              @size-change="loadMySelections"
              @current-change="loadMySelections"
            />
          </div>
        </el-tab-pane>

        <!-- 可选课程 -->
        <el-tab-pane :label="`代选课程（${availableCourses.length}）`" name="available">
          <div class="selection-toolbar">
            <el-input
              v-model="courseKeyword"
              placeholder="课程名称 / 编号"
              clearable
              size="small"
              style="width: 200px"
              @keyup.enter="loadAvailableCourses"
            />
            <el-select v-model="courseDeptId" placeholder="开课院系" clearable size="small" style="width: 180px" @change="loadAvailableCourses">
              <el-option v-for="d in departments" :key="d.id" :label="d.deptName" :value="d.id" />
            </el-select>
            <el-checkbox v-model="onlyAvailable" @change="loadAvailableCourses">仅看有余量</el-checkbox>
            <el-button size="small" type="primary" @click="loadAvailableCourses">查询</el-button>
            <el-button size="small" @click="resetCourseQuery">重置</el-button>
            <span class="text-muted" style="margin-left: auto">共 {{ availableTotal }} 门可选</span>
          </div>

          <el-table :data="availableCourses" size="small" v-loading="courseLoading" empty-text="没有符合条件的课程">
            <el-table-column prop="courseCode" label="课程编号" width="110" />
            <el-table-column prop="courseName" label="课程名称" min-width="140" show-overflow-tooltip />
            <el-table-column prop="teacherName" label="教师" width="90" />
            <el-table-column prop="credit" label="学分" width="70" />
            <el-table-column label="类型" width="90">
              <template #default="{ row }">
                <el-tag :type="courseTypeTag(row.courseType)" size="small">
                  {{ courseTypeText(row.courseType) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="余量" width="100">
              <template #default="{ row }">
                <span :class="{ 'text-danger': isFull(row) }">
                  {{ row.remainingCapacity ?? '-' }} / {{ row.maxCapacity }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <el-tag v-if="row.selected" type="success" size="small" effect="plain">已选</el-tag>
                <el-tag v-else-if="isFull(row)" type="danger" size="small" effect="plain">已满</el-tag>
                <el-tag v-else type="info" size="small" effect="plain">可选</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="100" fixed="right">
              <template #default="{ row }">
                <el-tooltip :content="addBlockReason(row)" :disabled="!addBlockReason(row)" placement="top">
                  <span>
                    <el-button
                      link
                      type="primary"
                      :disabled="!!addBlockReason(row)"
                      :loading="operatingId === `add-${row.id}`"
                      @click="handleAdminAdd(row)"
                    >
                      代选
                    </el-button>
                  </span>
                </el-tooltip>
              </template>
            </el-table-column>
          </el-table>

          <div class="pagination-wrapper">
            <el-pagination
              v-model:current-page="courseQuery.pageNum"
              v-model:page-size="courseQuery.pageSize"
              :page-sizes="[10, 20, 50]"
              :total="availableTotal"
              layout="total, sizes, prev, pager, next"
              @size-change="loadAvailableCourses"
              @current-change="loadAvailableCourses"
            />
          </div>
        </el-tab-pane>
      </el-tabs>

      <template #footer>
        <el-button @click="selectionVisible = false">关闭</el-button>
      </template>
    </el-dialog>

    <ExcelImportDialog v-model="importVisible" module="student" title="学生" @imported="loadData" />
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Upload, InfoFilled } from '@element-plus/icons-vue'
import {
  pageStudents, createStudent, updateStudent, deleteStudent, updateStudentStatus,
  listDepartments, listMajors, resetUserPassword,
  listStudentSelections, addSelectionForStudent, removeSelectionForStudent,
  listAvailableCoursesForStudent, batchStudentStatus, batchResetStudentPassword, batchDeleteStudents
} from '@/api/admin'
import { confirmBatch, notifyBatchResult } from '@/utils/batch'
import ExcelImportDialog from '@/components/ExcelImportDialog.vue'
import ExcelExportButton from '@/components/ExcelExportButton.vue'
import { getCurrentSemester } from '@/api/common'
import {
  genderText, userStatusText, userStatusTag, GENDER_OPTIONS,
  selectionStatusText, selectionStatusTag, selectTypeText, selectTypeTag, courseTypeText, courseTypeTag,
  SELECTION_STATUS_OPTIONS, SELECT_TYPE_OPTIONS
} from '@/utils/dict'

defineOptions({ name: 'AdminStudents' })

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

// ---------------- 教务代选 ----------------
const selectionVisible = ref(false)
const selectionTab = ref('selected')
const selectionLoading = ref(false)
const courseLoading = ref(false)
const operatingId = ref(null)
const selectionTarget = reactive({})
const mySelections = ref([])
const availableCourses = ref([])
const availableTotal = ref(0)
const creditLimit = ref(0)
const currentSemesterName = ref('-')
const courseKeyword = ref('')
const courseDeptId = ref(null)
const onlyAvailable = ref(true)

const courseQuery = reactive({ pageNum: 1, pageSize: 10 })

/** 已选课程列表的筛选与分页条件：全部下推后端，前端过滤会让分页 total 失真 */
const selectionQuery = reactive({ pageNum: 1, pageSize: 10, status: null, selectType: null, keyword: '' })
/** 筛选后的记录总数（后端 total），供分页组件使用 */
const selectionTotal = ref(0)
/** 已选门数与已选学分：独立统计，不随列表筛选变化 */
const selectionSummary = reactive({ count: 0, credit: 0 })

const importVisible = ref(false)
const selection = ref([])

const list = ref([])
const total = ref(0)
const departments = ref([])
const majors = ref([])
const formMajors = ref([])

/**
 * 系统默认学分上限。
 *
 * <p>学生个人 creditLimit 为空时表示「跟随系统默认」，列表若只显示「默认」，
 * 管理员看不到实际生效数值。该值随学生分页接口一起返回（defaultCreditLimit），
 * 不额外发请求。</p>
 */
const defaultCreditLimit = ref(null)

const query = reactive({ pageNum: 1, pageSize: 10, keyword: '', deptId: null, majorId: null, gradeYear: null })

/** 导出用的筛选条件：与列表查询同源，不含分页参数 */
const exportParams = computed(() => ({
  keyword: query.keyword,
  deptId: query.deptId,
  majorId: query.majorId,
  gradeYear: query.gradeYear
}))

const formRef = ref()
const form = reactive({
  id: null,
  stuNo: '',
  realName: '',
  gender: 1,
  phone: '',
  email: '',
  deptId: null,
  majorId: null,
  className: '',
  gradeYear: 1,
  enrollYear: new Date().getFullYear(),
  /** 个人选课学分上限，null 表示跟随系统默认 */
  creditLimit: null
})

const rules = {
  stuNo: [{ required: true, message: '请输入学号', trigger: 'blur' }],
  realName: [{ required: true, message: '请输入姓名', trigger: 'blur' }],
  deptId: [{ required: true, message: '请选择院系', trigger: 'change' }],
  majorId: [{ required: true, message: '请选择专业', trigger: 'change' }],
  phone: [{ pattern: /^$|^1[3-9]\d{9}$/, message: '手机号格式不正确', trigger: 'blur' }],
  email: [{ type: 'email', message: '邮箱格式不正确', trigger: 'blur' }],
  // 学分上限可留空（跟随系统默认），填了才校验范围
  creditLimit: [{
    validator: (_rule, value, callback) => {
      if (value === null || value === undefined || value === '') {
        callback()
        return
      }
      const num = Number(value)
      if (Number.isNaN(num) || num < 0) {
        callback(new Error('学分上限不能为负数'))
        return
      }
      if (num > 100) {
        callback(new Error('学分上限不能超过 100'))
        return
      }
      callback()
    },
    trigger: 'change'
  }]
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
    const { data } = await pageStudents(query)
    list.value = data.records || []
    total.value = Number(data.total || 0)
    // 默认学分上限随列表一起返回：一次请求即可把「默认」翻译成具体数值
    defaultCreditLimit.value = data.defaultCreditLimit == null
      ? null
      : Number(data.defaultCreditLimit)
  } catch {
    list.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

async function onDeptChange() {
  query.majorId = null
  if (query.deptId) {
    const { data } = await listMajors({ deptId: query.deptId })
    majors.value = data || []
  } else {
    majors.value = []
  }
  handleSearch()
}

async function onFormDeptChange() {
  form.majorId = null
  if (form.deptId) {
    const { data } = await listMajors({ deptId: form.deptId })
    formMajors.value = data || []
  } else {
    formMajors.value = []
  }
}

function handleSearch() {
  query.pageNum = 1
  loadData()
}

function handleReset() {
  Object.assign(query, { pageNum: 1, keyword: '', deptId: null, majorId: null, gradeYear: null })
  majors.value = []
  loadData()
}

async function openForm(row) {
  formVisible.value = true
  if (!formMajors.value.length || form.deptId !== row?.deptId) {
    const deptId = row?.deptId || form.deptId
    if (deptId) {
      const { data } = await listMajors({ deptId })
      formMajors.value = data || []
    }
  }

  if (row) {
    Object.assign(form, {
      id: row.id,
      stuNo: row.stuNo,
      realName: row.realName,
      gender: row.gender ?? 1,
      phone: row.phone || '',
      email: row.email || '',
      deptId: row.deptId,
      majorId: row.majorId,
      className: row.className,
      gradeYear: row.gradeYear ?? 1,
      enrollYear: row.enrollYear ?? new Date().getFullYear(),
      // 未单独设置时用系统默认值回填，管理员能直接看到当前生效的数值
      creditLimit: row.creditLimit ?? defaultCreditLimit.value
    })
  } else {
    Object.assign(form, {
      id: null,
      stuNo: '',
      realName: '',
      gender: 1,
      phone: '',
      email: '',
      deptId: null,
      majorId: null,
      className: '',
      gradeYear: 1,
      enrollYear: new Date().getFullYear(),
      // 新增学生同样回填系统默认值，避免输入框空着让人误以为必须手填
      creditLimit: defaultCreditLimit.value
    })
    formMajors.value = []
  }
}

async function submitForm() {
  await formRef.value.validate()
  submitting.value = true
  try {
    const payload = { ...form }
    // 填的就是系统默认值 → 仍按「跟随默认」提交，避免日后调整默认上限时这个学生被固定在旧值
    if (defaultCreditLimit.value != null
      && Number(payload.creditLimit) === Number(defaultCreditLimit.value)) {
      payload.creditLimit = null
    }
    if (payload.id) {
      await updateStudent(payload)
      ElMessage.success('学生信息修改成功')
    } else {
      await createStudent(payload)
      ElMessage.success('学生创建成功，初始密码 123456')
    }
    formVisible.value = false
    loadData()
  } finally {
    submitting.value = false
  }
}

async function toggleStatus(row) {
  const next = row.status === 1 ? 0 : 1
  await updateStudentStatus(row.id, next)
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
      `确定${action}选中的 ${ids.length} 名学生账号吗？${status === 0 ? '禁用后学生将立即被踢下线。' : ''}`
    )
  } catch {
    return
  }
  const { data, message } = await batchStudentStatus(ids, status)
  notifyBatchResult(data, message)
  loadData()
}

async function handleBatchResetPassword() {
  const ids = selection.value.map((row) => row.id)
  try {
    await confirmBatch(
      `确定把选中的 ${ids.length} 名学生密码重置为初始密码 ${DEFAULT_PASSWORD} 吗？`,
      '批量重置密码'
    )
  } catch {
    return
  }
  const { data, message } = await batchResetStudentPassword(ids)
  notifyBatchResult(data, message)
}

async function handleBatchDelete() {
  const ids = selection.value.map((row) => row.id)
  try {
    await confirmBatch(
      `确定删除选中的 ${ids.length} 名学生吗？存在有效选课记录的学生会被跳过并返回原因。`,
      '批量删除确认'
    )
  } catch {
    return
  }
  const { data, message } = await batchDeleteStudents(ids)
  notifyBatchResult(data, message)
  loadData()
}

function handleResetPassword(row) {
  if (!row.userId) {
    ElMessage.warning('该学生未关联登录账号，无法重置密码')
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
        ? `已重置为初始密码 ${DEFAULT_PASSWORD}，请告知学生及时修改`
        : '密码重置成功，请告知学生及时修改'
    )
  } catch {
    // 错误已由请求拦截器提示
  } finally {
    resetting.value = false
  }
}

// ============================ 教务代选 ============================

/**
 * 已选门数与已选学分。
 *
 * 必须独立于列表筛选：否则筛「已退选」时头部门数会跟着变，语义就错了。
 * 只统计在修（status=1）与已修完（status=2）的记录，已退选不计入。
 */
async function loadSelectionSummary() {
  try {
    const { data } = await listStudentSelections(selectionTarget.id, {
      pageNum: 1,
      pageSize: 500,
      semesterId: courseQuery.semesterId
    })
    const records = data?.records || data || []
    const active = records.filter((item) => item.status === 1 || item.status === 2)
    selectionSummary.count = active.length
    selectionSummary.credit = active.reduce((sum, item) => sum + Number(item.credit || 0), 0)
  } catch {
    selectionSummary.count = 0
    selectionSummary.credit = 0
  }
}

async function loadSemesterInfo() {
  try {
    const { data } = await getCurrentSemester()
    currentSemesterName.value = data?.semesterName || '-'
    courseQuery.semesterId = data?.id || null
  } catch {
    currentSemesterName.value = '-'
  }
}

async function openSelection(row) {
  Object.assign(selectionTarget, row)
  // 未单独设置上限时用系统默认值展示，代选同样受此上限约束
  creditLimit.value = Number(row.creditLimit || defaultCreditLimit.value || 0)
  selectionTab.value = 'selected'
  courseKeyword.value = ''
  courseDeptId.value = null
  courseQuery.pageNum = 1
  selectionQuery.pageNum = 1
  selectionQuery.status = null
  selectionQuery.selectType = null
  selectionQuery.keyword = ''
  // 清掉上一次弹窗残留的列表，避免「第二次进来显示旧数据」的错觉
  availableCourses.value = []
  availableTotal.value = 0
  selectionVisible.value = true
  // 先等学期信息就位再查列表：semesterId 是可选课程查询的关键参数
  await loadSemesterInfo()
  loadSelectionSummary()
  loadMySelections()
  loadAvailableCourses()
}

async function loadMySelections() {
  selectionLoading.value = true
  try {
    // 筛选与分页全部下推 SQL：状态、选课方式、课程名/编号关键字都由后端处理，
    // 前端过滤会让分页 total 失真
    const { data } = await listStudentSelections(selectionTarget.id, {
      pageNum: selectionQuery.pageNum,
      pageSize: selectionQuery.pageSize,
      status: selectionQuery.status,
      selectType: selectionQuery.selectType,
      keyword: selectionQuery.keyword || undefined,
      semesterId: courseQuery.semesterId
    })
    mySelections.value = data?.records || data || []
    selectionTotal.value = Number(data?.total || 0)
  } catch {
    mySelections.value = []
    selectionTotal.value = 0
  } finally {
    selectionLoading.value = false
  }
}

/** 筛选条件变化后回到第一页再查，避免停在越界页码上出现空白页 */
function searchSelections() {
  selectionQuery.pageNum = 1
  loadMySelections()
}

/** 清空筛选条件并重新加载 */
function resetSelectionQuery() {
  selectionQuery.status = null
  selectionQuery.selectType = null
  selectionQuery.keyword = ''
  searchSelections()
}

async function loadAvailableCourses() {
  courseLoading.value = true
  try {
    // 专用接口 /admin/students/{id}/available-courses：按学生视角查询，
    // 后端排除该生本学期已选修课程并回填余量；通用 /admin/courses 无学生上下文做不到。
    // 只看 status=1（可选中）课程：已下架/已结课的课代选必被后端拦截，列表里展示没有意义
    const { data } = await listAvailableCoursesForStudent(selectionTarget.id, {
      ...courseQuery,
      courseName: courseKeyword.value,
      deptId: courseDeptId.value,
      onlyAvailable: onlyAvailable.value,
      status: 1,
      semesterId: courseQuery.semesterId
    })
    availableCourses.value = data?.records || []
    availableTotal.value = Number(data?.total || 0)
  } catch {
    availableCourses.value = []
    availableTotal.value = 0
  } finally {
    courseLoading.value = false
  }
}

/** 清空代选课程的筛选条件并回到第一页重新查询 */
function resetCourseQuery() {
  courseKeyword.value = ''
  courseDeptId.value = null
  onlyAvailable.value = true
  courseQuery.pageNum = 1
  loadAvailableCourses()
}

function isFull(course) {
  const remaining = course.remainingCapacity
  return remaining !== null && remaining !== undefined ? remaining <= 0 : false
}

/** 退选按钮禁用原因；返回空串表示可点。校验项与后端 adminRemoveSelection 一一对应 */
function dropBlockReason(row) {
  if (row.status !== 1) return '仅「已选课」状态可退选'
  if (row.score !== null && row.score !== undefined) return '该课程已录入成绩，无法退课'
  return ''
}

/** 代选按钮禁用原因；返回空串表示可点。校验项与后端 adminAddSelection 一一对应 */
function addBlockReason(course) {
  if (course.selected) return '该学生已选修此课程，不可重复代选'
  if (isFull(course)) return '课程容量已满，无法代选'
  return ''
}

/**
 * 代选课程。先请求冲突预检，有冲突则要求管理员二次确认后再提交。
 */
async function handleAdminAdd(course) {
  let reason
  try {
    const result = await ElMessageBox.prompt(
      `即将为「${selectionTarget.realName}」代选《${course.courseName}》（${course.credit} 学分）。\n请填写代选原因，该信息将记入操作日志以便审计。`,
      '代选原因',
      {
        inputPlaceholder: '如：学生错过选课时间，已提交书面申请',
        inputValidator: (value) => (value && value.trim().length >= 2) || '请填写不少于 2 个字的代选原因',
        confirmButtonText: '提交代选',
        type: 'warning',
        inputType: 'textarea'
      }
    )
    reason = result.value.trim()
  } catch {
    return
  }

  operatingId.value = `add-${course.id}`
  try {
    await addSelectionForStudent(selectionTarget.id, course.id, reason)
    ElMessage.success(`已为 ${selectionTarget.realName} 代选《${course.courseName}》`)
    await Promise.all([loadSelectionSummary(), loadMySelections(), loadAvailableCourses()])
    selectionTab.value = 'selected'
  } catch {
    // 学分超限、时间冲突、容量已满等错误已由拦截器提示
    await Promise.all([loadSelectionSummary(), loadMySelections(), loadAvailableCourses()])
  } finally {
    operatingId.value = null
  }
}

/**
 * 代退选。已录入成绩的课程不可退选。
 */
async function handleAdminDrop(row) {
  if (row.score !== null && row.score !== undefined) {
    ElMessage.warning('该课程已录入成绩，无法代退选')
    return
  }

  let reason
  try {
    const result = await ElMessageBox.prompt(
      `即将为「${selectionTarget.realName}」退选《${row.courseName}》。\n退选不删除记录，将保留痕迹以便审计。`,
      '代退选原因',
      {
        inputPlaceholder: '如：学生申请退课，已提交书面材料',
        inputValidator: (value) => (value && value.trim().length >= 2) || '请填写不少于 2 个字的退选原因',
        confirmButtonText: '确认退选',
        type: 'warning',
        inputType: 'textarea'
      }
    )
    reason = result.value.trim()
  } catch {
    return
  }

  operatingId.value = `drop-${row.courseId}`
  try {
    await removeSelectionForStudent(selectionTarget.id, row.courseId, reason)
    ElMessage.success(`已退选《${row.courseName}》`)
    await Promise.all([loadSelectionSummary(), loadMySelections(), loadAvailableCourses()])
  } catch {
    // 错误已由请求拦截器提示
  } finally {
    operatingId.value = null
  }
}

function handleDelete(row) {
  ElMessageBox.confirm(`确定要删除学生「${row.realName}」吗？删除后该账号将无法登录。`, '删除确认', {
    type: 'warning'
  })
    .then(async () => {
      await deleteStudent(row.id)
      ElMessage.success('删除成功')
      loadData()
    })
    .catch(() => {})
}
</script>

<style lang="scss" scoped>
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

/* 已修学分：与「学分上限」区分，弱化但可读 */
.earned-credit {
  font-weight: 600;
  color: #67c23a;
}

.selection-toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
  flex-wrap: wrap;
}

/* 说明文案改为悬浮提示：标题与图标同一行 */
.selection-dialog-header {
  display: flex;
  align-items: center;
  gap: 6px;
}

.selection-dialog-title {
  font-size: 16px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}

.selection-tip-icon {
  font-size: 15px;
  color: var(--el-text-color-secondary);
  cursor: help;
  vertical-align: middle;

  &:hover {
    color: var(--el-color-primary);
  }
}

.text-danger {
  color: #f56c6c;
  font-weight: 600;
}
</style>
