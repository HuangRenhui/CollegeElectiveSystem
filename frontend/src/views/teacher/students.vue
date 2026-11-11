<template>
  <div class="page-container">
    <el-card shadow="never">
      <template #header>
        <div class="card-header">
          <div class="card-header__left">
            <el-page-header @back="$router.push('/teacher/workbench')" />
            <el-input v-model="query.keyword" placeholder="搜索姓名/学号" clearable size="small" style="width: 200px" @keyup.enter="handleSearch" />
            <el-select v-model="query.status" placeholder="状态" clearable size="small" style="width: 110px" @change="handleSearch">
              <el-option v-for="item in SELECTION_STATUS_OPTIONS" :key="item.value" v-bind="item" />
            </el-select>
            <el-select v-model="query.scoreEntered" placeholder="成绩" clearable size="small" style="width: 110px" @change="handleSearch">
              <el-option label="已录入" :value="true" />
              <el-option label="未录入" :value="false" />
            </el-select>
            <el-button type="primary" size="small" @click="handleSearch">查询</el-button>
            <el-button size="small" @click="handleReset">重置</el-button>
            <!-- 导出的是完整名单，不受上方关键字筛选影响 -->
            <el-button size="small" :loading="exporting" @click="handleExport">导出名单</el-button>
          </div>
        </div>
      </template>

      <!-- height="100%" + flex 撑满卡片剩余高度：页面不滚动，表头固定、数据区内部滚动 -->
      <el-table
        v-loading="loading"
        :data="list"
        class="students-table"
        stripe
        border
        scrollbar-always-on
        height="100%"
        empty-text="暂无学生选课"
      >
        <el-table-column type="index" label="#" width="56" />
        <el-table-column prop="stuNo" label="学号" width="140" />
        <el-table-column prop="studentName" label="姓名" width="120" />
        <el-table-column prop="className" label="行政班级" width="140" />
        <el-table-column prop="credit" label="学分" width="90" />
        <el-table-column prop="selectTime" label="选课时间" width="170" />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="selectionStatusTag(row.status)" size="small">
              {{ selectionStatusText(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="成绩" width="100" align="center">
          <template #default="{ row }">
            <span v-if="row.score !== null && row.score !== undefined" :style="{ color: scoreColor(row.score), fontWeight: 600 }">
              {{ row.score }}
            </span>
            <span v-else class="text-muted">未录入</span>
          </template>
        </el-table-column>
      </el-table>

      <div class="pagination-wrapper">
        <el-pagination
          v-model:current-page="query.pageNum"
          v-model:page-size="query.pageSize"
          :page-sizes="[20, 50, 100]"
          :total="total"
          layout="total, sizes, prev, pager, next"
          @size-change="loadData"
          @current-change="loadData"
        />
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { listCourseStudents, exportCourseSelections } from '@/api/teacher'
import { selectionStatusText, selectionStatusTag, scoreColor, SELECTION_STATUS_OPTIONS } from '@/utils/dict'
import { downloadBlob } from '@/utils/download'

defineOptions({ name: 'TeacherStudents' })

const route = useRoute()
const courseId = Number(route.params.courseId)

const loading = ref(false)
const exporting = ref(false)
const list = ref([])
const total = ref(0)

const query = reactive({ pageNum: 1, pageSize: 20, keyword: '', status: null, scoreEntered: null })

onMounted(loadData)

/** 筛选条件变化后回到第一页，避免停留在超出结果范围的页码 */
function handleSearch() {
  query.pageNum = 1
  loadData()
}

/** 清空全部筛选条件后重新查询 */
function handleReset() {
  query.keyword = ''
  query.status = null
  query.scoreEntered = null
  handleSearch()
}

async function loadData() {
  loading.value = true
  try {
    const { data } = await listCourseStudents(courseId, query)
    list.value = data.records || []
    total.value = Number(data.total || 0)
  } catch {
    list.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

/** 导出本课程完整选课名单（不受页面关键字筛选影响） */
async function handleExport() {
  exporting.value = true
  try {
    const response = await exportCourseSelections(courseId)
    downloadBlob(response, '选课名单.xlsx')
  } catch {
    // 错误已由请求拦截器提示
  } finally {
    exporting.value = false
  }
}
</script>

<style scoped>
/* 返回键与筛选操作并排靠左，整行不再分列两端 */
.card-header__left {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

/* 表格吃满卡片剩余高度，表头固定，滚动条只出现在表格内部 */
.page-container .students-table {
  flex: 1 1 auto;
  min-height: 0;
}
</style>
