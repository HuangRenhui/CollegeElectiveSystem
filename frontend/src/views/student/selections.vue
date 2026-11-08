<template>
  <div class="page-container">
    <div class="search-bar">
      <el-select v-model="query.semesterId" placeholder="选择学期" clearable style="width: 220px" @change="loadData">
        <el-option v-for="s in semesters" :key="s.id" :label="s.semesterName" :value="s.id" />
      </el-select>
      <el-select v-model="query.status" placeholder="选课状态" clearable style="width: 150px" @change="loadData">
        <el-option v-for="item in SELECTION_STATUS_OPTIONS" :key="item.value" v-bind="item" />
      </el-select>
      <el-button type="primary" @click="loadData">查询</el-button>
      <div class="search-bar__spacer"></div>
      <el-statistic title="当前筛选学分合计" :value="totalCredit" :precision="1" />
    </div>

    <el-card shadow="never">
      <el-table
        v-loading="loading"
        :data="list"
        stripe
        border
        scrollbar-always-on
        height="calc(100vh - 272px)"
      >
        <el-table-column type="index" label="#" width="56" />
        <el-table-column prop="courseCode" label="课程编号" width="110" />
        <el-table-column prop="courseName" label="课程名称" min-width="160" show-overflow-tooltip />
        <el-table-column label="学期" min-width="190" show-overflow-tooltip>
          <template #default="{ row }">{{ semesterText(row.semesterId) }}</template>
        </el-table-column>
        <el-table-column label="类型" width="90">
          <template #default="{ row }">
            <el-tag :type="courseTypeTag(row.courseType)" size="small">{{ courseTypeText(row.courseType) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="teacherName" label="授课教师" width="100" />
        <el-table-column prop="credit" label="学分" width="80" />
        <el-table-column prop="scheduleText" label="上课时间" min-width="180" show-overflow-tooltip />
        <el-table-column prop="selectTime" label="选课时间" width="165" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="selectionStatusTag(row.status)" size="small">
              {{ selectionStatusText(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="成绩" width="90">
          <template #default="{ row }">
            <span v-if="row.score !== null && row.score !== undefined" :style="{ color: scoreColor(row.score), fontWeight: 600 }">
              {{ row.score }}
            </span>
            <span v-else class="text-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{ row }">
            <!-- 可退选与否由后端按 dropCourse 的闸门计算（dropAllowed / dropBlockReason），
                 前端不再自行拼「status===1 就能退」的条件，避免与接口判定不一致 -->
            <el-tooltip
              v-if="row.status === 1 && row.dropAllowed === false"
              :content="row.dropBlockReason || '当前不可退课'"
              placement="top"
            >
              <span>
                <el-button link type="danger" disabled>退课</el-button>
              </span>
            </el-tooltip>
            <el-button
              v-else-if="row.status === 1"
              link
              type="danger"
              :loading="droppingId === row.courseId"
              @click="handleDrop(row)"
            >
              退课
            </el-button>
            <el-button
              v-if="row.status === 2 && !row.reviewed"
              link
              type="primary"
              @click="$router.push('/student/reviews')"
            >
              去评价
            </el-button>
            <el-tag v-if="row.status === 2 && row.reviewed" type="success" size="small" effect="plain">
              已评价
            </el-tag>
            <span v-if="row.status === 0" class="text-muted">-</span>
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
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listMySelections, dropCourse } from '@/api/student'
import { listSemesterOptions } from '@/api/common'
import {
  SELECTION_STATUS_OPTIONS, courseTypeText, courseTypeTag,
  selectionStatusText, selectionStatusTag, scoreColor
} from '@/utils/dict'

defineOptions({ name: 'StudentSelections' })

const loading = ref(false)
const droppingId = ref(null)
const list = ref([])
const total = ref(0)
const semesters = ref([])

const query = reactive({ pageNum: 1, pageSize: 10, semesterId: null, status: null })

const totalCredit = computed(() =>
  list.value
    .filter((item) => item.status === 1 || item.status === 2)
    .reduce((sum, item) => sum + Number(item.credit || 0), 0)
)

/**
 * semesterId → 学期名称。
 *
 * 选课记录接口只返回 semesterId，不带学期名；
 * 这里复用页面已经加载的学期下拉数据做映射，避免为了一列去改后端接口。
 */
const semesterNameMap = computed(() => {
  const map = {}
  semesters.value.forEach((item) => {
    map[item.id] = item.semesterName
  })
  return map
})

function semesterText(semesterId) {
  if (semesterId === null || semesterId === undefined) return '-'
  return semesterNameMap.value[semesterId] || `学期 #${semesterId}`
}

onMounted(async () => {
  try {
    const { data } = await listSemesterOptions()
    semesters.value = data || []
  } catch {
    semesters.value = []
  }
  loadData()
})

async function loadData() {
  loading.value = true
  try {
    const { data } = await listMySelections(query)
    list.value = data.records || []
    total.value = Number(data.total || 0)
  } catch {
    list.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

async function handleDrop(row) {
  await ElMessageBox.confirm(
    `确定要退选《${row.courseName}》吗？退课后学分将不再计入。`,
    '退课确认',
    { type: 'warning', confirmButtonText: '确定退课' }
  )
  droppingId.value = row.courseId
  try {
    await dropCourse(row.courseId)
    ElMessage.success('退课成功')
    await loadData()
  } finally {
    droppingId.value = null
  }
}
</script>

<style lang="scss" scoped>
.search-bar__spacer {
  flex: 1;
}
</style>
