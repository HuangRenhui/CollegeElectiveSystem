<template>
  <el-dialog v-model="visible" :title="`批量导入${title}`" width="660px" @closed="reset">
    <el-alert
      type="info"
      :closable="false"
      show-icon
      title="请先下载模板，按「填写说明」填写后再上传；单次最多 500 行，每行独立入库，失败行不影响其它行。"
    />

    <div class="import-ops">
      <el-button :icon="Download" @click="handleTemplate">下载模板</el-button>
      <el-upload
        :auto-upload="false"
        :limit="1"
        accept=".xlsx,.xls"
        :file-list="fileList"
        :on-change="handleFileChange"
        :on-remove="handleFileRemove"
        :on-exceed="handleExceed"
      >
        <el-button :icon="Upload">选择 Excel 文件</el-button>
        <template #tip>
          <div class="el-upload__tip">仅支持 .xlsx / .xls，大小不超过 5MB</div>
        </template>
      </el-upload>
    </div>

    <div v-if="result" class="import-result">
      <el-divider content-position="left">导入结果</el-divider>
      <div class="summary">
        <el-tag type="success">成功 {{ result.success }} 条</el-tag>
        <el-tag v-if="result.failed" type="danger">失败 {{ result.failed }} 条</el-tag>
        <span class="text-muted">共 {{ result.total }} 条</span>
      </div>
      <el-table v-if="result.failed" :data="result.errors" size="small" max-height="240" border>
        <el-table-column prop="rowNum" label="行号" width="85" />
        <el-table-column prop="reason" label="失败原因" show-overflow-tooltip />
      </el-table>
    </div>

    <template #footer>
      <el-button @click="visible = false">关闭</el-button>
      <el-button type="primary" :loading="loading" :disabled="!file" @click="handleImport">
        开始导入
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Download, Upload } from '@element-plus/icons-vue'
import { downloadImportTemplate, importExcel } from '@/api/admin'
import { downloadBlob } from '@/utils/download'

defineOptions({ name: 'ExcelImportDialog' })
const props = defineProps({
  modelValue: { type: Boolean, default: false },
  /** 后端模块标识：course / student / teacher / department / major / classroom */
  module: { type: String, required: true },
  /** 中文名，用于标题与兜底文件名 */
  title: { type: String, required: true }
})
const emit = defineEmits(['update:modelValue', 'imported'])

const visible = computed({
  get: () => props.modelValue,
  set: (value) => emit('update:modelValue', value)
})

const file = ref(null)
const fileList = ref([])
const loading = ref(false)
const result = ref(null)

async function handleTemplate() {
  const response = await downloadImportTemplate(props.module)
  downloadBlob(response, `${props.title}导入模板.xlsx`)
}

function handleFileChange(uploadFile, uploadFiles) {
  // limit=1 时 el-upload 仍会保留上一次的文件，这里以最新选择为准
  file.value = uploadFile.raw
  fileList.value = uploadFiles.slice(-1)
  result.value = null
}

function handleFileRemove() {
  file.value = null
  fileList.value = []
}

function handleExceed(files) {
  // 已有文件时再次选择：替换而不是追加，避免上传到旧文件
  file.value = files[0]
  fileList.value = [{ name: files[0].name, raw: files[0], uid: Date.now() }]
  result.value = null
}

async function handleImport() {
  if (!file.value) return
  loading.value = true
  try {
    const { data, message } = await importExcel(props.module, file.value)
    result.value = data
    emit('imported')
    if (data.failed) {
      ElMessage.warning(message || '导入完成，存在失败行，请查看明细')
    } else {
      ElMessage.success(message || '导入成功')
    }
  } catch {
    // 失败提示已由请求拦截器统一处理
  } finally {
    loading.value = false
  }
}

function reset() {
  file.value = null
  fileList.value = []
  result.value = null
  loading.value = false
}
</script>

<style scoped>
.import-ops {
  display: flex;
  align-items: flex-start;
  gap: 16px;
  margin-top: 16px;
}

.import-result {
  margin-top: 8px;
}

.summary {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
}

.text-muted {
  color: #909399;
  font-size: 12.5px;
}
</style>
