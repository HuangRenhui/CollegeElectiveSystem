<template>
  <div class="page-container">
    <el-card shadow="never">
      <div class="table-toolbar">
        <div class="toolbar-left">
          <el-button type="primary" :icon="Refresh" :loading="loading" @click="loadData">刷新</el-button>
          <el-divider direction="vertical" />
          <el-input
            v-model="keyword"
            placeholder="搜索账号 / 来源 IP"
            clearable
            :prefix-icon="Search"
            style="width: 220px"
          />
          <el-button type="danger" plain :disabled="!list.length" @click="handleUnlockAll">
            清除全部锁定
          </el-button>
          <span class="text-muted">每 30 秒自动刷新</span>
          <!-- 锁定规则改为悬浮提示：默认不占版面，鼠标移到图标上再展开 -->
          <el-tooltip placement="bottom-start" :show-after="200">
            <template #content>
              <div style="max-width: 360px; line-height: 1.7;">
                同一「账号 + 来源 IP」连续失败 5 次、或同一来源 IP 累计失败 30 次会被临时锁定 15 分钟；
                解锁会立即清除失败计数，用户可马上重新登录。计数存于 Redis，不涉及数据库。
              </div>
            </template>
            <el-icon class="lock-tip-icon" aria-label="锁定规则与解锁说明"><InfoFilled /></el-icon>
          </el-tooltip>
        </div>
      </div>

      <el-table
        v-loading="loading"
        :data="pagedList"
        :empty-text="emptyText"
        class="locks-table"
        stripe
        border
        scrollbar-always-on
        height="100%"
      >
        <el-table-column label="类型" width="110">
          <template #default="{ row }">
            <el-tag :type="row.type === 'IP' ? 'warning' : 'primary'" size="small" effect="plain">
              {{ row.type === 'IP' ? '来源 IP' : '账号 + IP' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="账号" min-width="140">
          <template #default="{ row }">
            <span v-if="row.username">{{ row.username }}</span>
            <span v-else class="text-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column prop="ip" label="来源 IP" min-width="150" />
        <el-table-column label="失败次数" width="120" align="center">
          <template #default="{ row }">
            <span :class="{ 'is-locked': row.locked }">{{ row.failCount }} / {{ row.threshold }}</span>
          </template>
        </el-table-column>
        <el-table-column label="剩余时间" width="130">
          <template #default="{ row }">{{ formatRemain(row.remainSeconds) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.locked ? 'danger' : 'warning'" size="small">
              {{ row.locked ? '已锁定' : '计数中' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="110" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="handleUnlock(row)">解锁</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pagination-wrapper">
        <el-pagination
          v-model:current-page="page.pageNum"
          v-model:page-size="page.pageSize"
          :page-sizes="[10, 20, 50]"
          :total="filteredList.length"
          layout="total, sizes, prev, pager, next, jumper"
        />
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { InfoFilled, Refresh, Search } from '@element-plus/icons-vue'
import {
  listLoginLocks, unlockLoginAccount, unlockLoginIp, unlockAllLoginLocks
} from '@/api/admin'

defineOptions({ name: 'AdminLoginLocks' })

const loading = ref(false)
const list = ref([])
/** 搜索关键字：同时匹配账号与来源 IP，前端过滤避免为几十条数据增加一次请求 */
const keyword = ref('')
let timer = null

const filteredList = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return list.value
  return list.value.filter((item) =>
    (item.username || '').toLowerCase().includes(kw)
    || (item.ip || '').toLowerCase().includes(kw)
  )
})

// 空状态由表格自身展示，避免「暂无数据」与额外空状态重复
const emptyText = computed(() => (list.value.length
  ? `没有匹配「${keyword.value.trim()}」的账号或 IP`
  : '当前没有被锁定的账号或来源 IP'))

// 前端分页：接口一次返回全部锁定记录，筛选后按页切片
const page = reactive({ pageNum: 1, pageSize: 10 })

const pagedList = computed(() => {
  const start = (page.pageNum - 1) * page.pageSize
  return filteredList.value.slice(start, start + page.pageSize)
})

function clampPage() {
  const maxPage = Math.max(1, Math.ceil(filteredList.value.length / page.pageSize))
  if (page.pageNum > maxPage) page.pageNum = maxPage
}

watch(keyword, () => {
  page.pageNum = 1
})

onMounted(() => {
  loadData()
  // 锁定计数会随 TTL 自动消失，定时刷新避免管理员对着过期数据操作
  timer = setInterval(loadData, 30000)
})

onUnmounted(() => {
  if (timer) {
    clearInterval(timer)
    timer = null
  }
})

async function loadData() {
  loading.value = true
  try {
    const { data } = await listLoginLocks()
    list.value = Array.isArray(data) ? data : []
    // 定时刷新或解锁后条数会减少，当前页可能越界
    clampPage()
  } catch {
    // 请求层已统一提示，这里保留上次结果，避免表格突然清空造成误解
  } finally {
    loading.value = false
  }
}

function formatRemain(seconds) {
  const total = Number(seconds || 0)
  if (total <= 0) return '即将过期'
  const minutes = Math.floor(total / 60)
  const rest = total % 60
  return minutes > 0 ? `${minutes} 分 ${rest} 秒` : `${rest} 秒`
}

async function handleUnlock(row) {
  try {
    const { data } = row.type === 'IP'
      ? await unlockLoginIp(row.ip)
      : await unlockLoginAccount(row.username)
    const removed = Number(data || 0)
    ElMessage.success(removed > 0
      ? `已解除锁定（清理 ${removed} 条失败计数）`
      : '该记录已过期，无需解锁')
    await loadData()
  } catch {
    // 请求层已提示
  }
}

async function handleUnlockAll() {
  try {
    await ElMessageBox.confirm(
      '将清除所有账号与来源 IP 的登录失败计数，被锁定的用户可立即重新登录。确定继续吗？',
      '清除全部锁定',
      { type: 'warning', confirmButtonText: '确定清除' }
    )
  } catch {
    return
  }
  try {
    const { data } = await unlockAllLoginLocks()
    ElMessage.success(`已清除全部失败计数（${Number(data || 0)} 条）`)
    await loadData()
  } catch {
    // 请求层已提示
  }
}
</script>

<style scoped lang="scss">
/* 列表数据统一居中 */
:deep(.el-table .cell) {
  text-align: center;
}

/* 表格吃满卡片剩余高度，分页贴底 */
.page-container .locks-table {
  flex: 1 1 auto;
  min-height: 0;
}

/* 「锁定规则」悬浮提示入口 */
.lock-tip-icon {
  font-size: 16px;
  color: var(--el-text-color-secondary);
  cursor: help;
  vertical-align: middle;

  &:hover {
    color: var(--el-color-primary);
  }
}

.is-locked {
  color: var(--el-color-danger);
  font-weight: 600;
}
</style>
