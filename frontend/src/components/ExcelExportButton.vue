<template>
  <el-dropdown
    split-button
    :size="size"
    :disabled="loading"
    trigger="click"
    class="excel-export"
    @click="handleExport(primaryScope)"
    @command="handleExport"
  >
    {{ primaryLabel }}
    <template #dropdown>
      <el-dropdown-menu>
        <el-dropdown-item command="selected" :disabled="!selectedIds.length">
          导出选中{{ selectedIds.length ? `（${selectedIds.length} 条）` : '（未勾选）' }}
        </el-dropdown-item>
        <el-dropdown-item command="filtered" :disabled="!hasFilter">
          导出当前筛选结果{{ hasFilter ? '' : '（未设置筛选）' }}
        </el-dropdown-item>
        <el-dropdown-item command="all" divided>导出全部（忽略筛选条件）</el-dropdown-item>
      </el-dropdown-menu>
    </template>
  </el-dropdown>
</template>

<script setup>
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { exportExcel } from '@/api/admin'
import { downloadBlob } from '@/utils/download'

/**
 * 通用「按模块导出」按钮（主按钮 + 下拉，明确三种导出范围）。
 *
 * <p><b>为什么不再是一个「导出全部」按钮</b>：原来按钮在勾选后才变成「导出选中」，
 * 业务人员不知道可以先选行，且「全部」到底是全部数据还是当前筛选结果全凭猜测。</p>
 *
 * <p><b>范围优先级</b>（与后端一致）：</p>
 * <ol>
 *   <li>导出选中：只导勾选行，忽略筛选；</li>
 *   <li>导出当前筛选结果：用列表页同一套筛选条件；</li>
 *   <li>导出全部：不带任何条件，导出整表。</li>
 * </ol>
 *
 * <p>主按钮按上下文给出最可能的范围：有勾选 → 选中；有筛选 → 筛选结果；否则 → 全部。
 * 其余范围通过右侧下拉显式选择。</p>
 */
defineOptions({ name: 'ExcelExportButton' })

const props = defineProps({
  /** 后端模块标识：course / student / teacher / department / major / classroom */
  module: { type: String, required: true },
  /** 中文名，用于文件名 */
  title: { type: String, required: true },
  /** 当前表格勾选行的 ID 列表，为空表示未勾选 */
  selectedIds: { type: Array, default: () => [] },
  /** 列表页当前筛选条件，字段名与后端查询参数一致；全空表示无筛选 */
  params: { type: Object, default: () => ({}) },
  /** 与所在工具栏的按钮尺寸保持一致 */
  size: { type: String, default: 'default' }
})

const loading = ref(false)

/** 是否设置了至少一个筛选条件（空串、null、undefined 均视为未设置） */
const hasFilter = computed(() =>
  Object.values(props.params || {}).some((value) =>
    value !== null && value !== undefined && String(value).trim() !== ''
  )
)

/** 主按钮默认走哪个范围：勾选 > 筛选 > 全部 */
const primaryScope = computed(() => {
  if (props.selectedIds.length) return 'selected'
  return hasFilter.value ? 'filtered' : 'all'
})

const primaryLabel = computed(() => {
  if (primaryScope.value === 'selected') return `导出选中(${props.selectedIds.length})`
  return hasFilter.value ? '导出筛选结果' : '导出全部'
})

/**
 * 执行导出。
 *
 * @param scope selected-勾选行 / filtered-当前筛选结果 / all-整表
 */
async function handleExport(scope) {
  if (scope === 'selected' && !props.selectedIds.length) return
  if (scope === 'filtered' && !hasFilter.value) return

  loading.value = true
  try {
    const ids = scope === 'selected' ? props.selectedIds : []
    // 只有「筛选结果」才带条件；「全部」显式清空，避免沿用页面上的筛选
    const filters = scope === 'filtered' ? props.params : {}
    const response = await exportExcel(props.module, ids, filters)
    downloadBlob(response, `${props.title}数据导出.xlsx`)
    if (scope === 'selected') {
      ElMessage.success(`已导出选中 ${props.selectedIds.length} 条`)
    } else if (scope === 'filtered') {
      ElMessage.success('已按当前筛选条件导出')
    } else {
      ElMessage.success('已开始下载全部数据')
    }
  } catch {
    // 失败提示已由请求拦截器统一处理
  } finally {
    loading.value = false
  }
}
</script>
