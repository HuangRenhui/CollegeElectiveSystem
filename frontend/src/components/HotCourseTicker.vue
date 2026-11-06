<template>
  <div v-if="visible" class="hot-ticker" role="status">
    <el-icon class="hot-ticker__icon"><Bell /></el-icon>
    <div class="hot-ticker__viewport">
      <div class="hot-ticker__track" :class="{ 'hot-ticker__track--static': reduced }">
        <span v-for="(text, index) in messages" :key="index" class="hot-ticker__item">
          {{ text }}
        </span>
      </div>
    </div>
    <el-button link size="small" class="hot-ticker__close" @click="close">关闭</el-button>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { Bell } from '@element-plus/icons-vue'
import { getLotteryHot, getLotteryStatus } from '@/api/lottery'
import { formatMoment } from '@/utils/datetime'
import { useUserStore } from '@/store/modules/user'

/**
 * 中性聚合滚动公告。
 *
 * <p><b>硬性约束</b>：不出现具体课程名、不出现「建议/避开」等引导动词、
 * 不出现中签率或概率。数据来自 2 小时滞后快照，进一步压制羊群效应。</p>
 */
const CLOSED_KEY = 'elective-lottery-ticker-closed'
const userStore = useUserStore()

const phase = ref('')
const hot = ref(null)
const closed = ref(false)
const reduced = ref(false)
let timer = null

const isStudent = computed(() => userStore.isStudent)
const collecting = computed(() => ['R1_COLLECTING', 'R2_COLLECTING'].includes(phase.value))
const visible = computed(() => isStudent.value && collecting.value && !closed.value && hot.value != null)

const messages = computed(() => {
  const summary = hot.value?.summary
  if (!summary) return []
  const list = [
    `名额紧张课程 ${summary.high ?? 0} 门 ｜ 名额适中 ${summary.medium ?? 0} 门 ｜ 名额充裕 ${summary.low ?? 0} 门`,
    `近 1 小时新增填报 ${summary.newWishLastHour ?? 0} 人次，当前共 ${summary.totalWishCount ?? 0} 人次`
  ]
  if (hot.value?.deadline) {
    list.push(`志愿填报将于 ${formatMoment(hot.value.deadline)} 截止，结果公布时间以教务通知为准`)
  }
  return list
})

onMounted(async () => {
  if (!isStudent.value) return
  closed.value = localStorage.getItem(CLOSED_KEY) === '1'
  reduced.value = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ?? false

  try {
    const { data } = await getLotteryStatus()
    phase.value = data?.phase || ''
  } catch {
    return
  }
  if (!collecting.value) return

  await loadHot()
  // 60 秒轮询：热度是小时级变化，高频刷新没有收益，只会增加无谓压力
  timer = setInterval(loadHot, 60000)
})

onBeforeUnmount(() => {
  if (timer) clearInterval(timer)
})

async function loadHot() {
  try {
    const { data } = await getLotteryHot({})
    hot.value = data
  } catch {
    // 接口失败 → 隐藏滚动条，不影响填报主流程
    hot.value = null
  }
}

function close() {
  closed.value = true
  localStorage.setItem(CLOSED_KEY, '1')
}

</script>

<style scoped>
.hot-ticker {
  display: flex;
  align-items: center;
  gap: 8px;
  height: 34px;
  padding: 0 16px;
  background: #fdf6ec;
  border-bottom: 1px solid #faecd8;
  font-size: 13px;
  color: #b88230;
}

.hot-ticker__icon {
  flex-shrink: 0;
}

.hot-ticker__viewport {
  flex: 1;
  overflow: hidden;
  white-space: nowrap;
}

.hot-ticker__track {
  display: inline-flex;
  gap: 48px;
  animation: hot-ticker-scroll 24s linear infinite;
}

.hot-ticker__track--static {
  animation: none;
  gap: 24px;
  white-space: normal;
}

.hot-ticker__item {
  display: inline-block;
}

.hot-ticker__close {
  flex-shrink: 0;
  color: #b88230;
}

@keyframes hot-ticker-scroll {
  from {
    transform: translateX(0);
  }
  to {
    transform: translateX(-50%);
  }
}

@media (prefers-reduced-motion: reduce) {
  .hot-ticker__track {
    animation: none;
    white-space: normal;
  }
}
</style>
