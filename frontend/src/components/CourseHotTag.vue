<template>
  <el-tooltip v-if="level && level !== 'UNKNOWN'" :content="tooltip" placement="top">
    <span class="hot-tag" :class="`hot-tag--${level.toLowerCase()}`">
      <i class="hot-tag__bar"></i>
      <span class="hot-tag__text">{{ levelText }}</span>
      <span class="hot-tag__count">已填报 {{ wishCount ?? 0 }} / 名额 {{ capacity ?? 0 }}</span>
    </span>
  </el-tooltip>
</template>

<script setup>
import { computed } from 'vue'

/**
 * 行内热度标签。
 *
 * <p>只给「原始数字 + 分档」，不给排名、不给中签率、不给百分比概率——
 * 一旦给出"精确概率"，就会被读成承诺；一旦给出榜单，就会引发集体避开同一批课。</p>
 */
const props = defineProps({
  level: { type: String, default: 'UNKNOWN' },
  wishCount: { type: Number, default: 0 },
  capacity: { type: Number, default: 0 },
  ratio: { type: Number, default: null }
})

const LEVEL_TEXT = {
  LOW: '名额充裕',
  MEDIUM: '名额适中',
  HIGH: '名额紧张',
  EXTREME: '竞争激烈'
}

const levelText = computed(() => LEVEL_TEXT[props.level] || '')
const tooltip = computed(() => {
  const ratio = props.ratio == null ? '—' : props.ratio
  return `竞争比 ${ratio} 倍（仅供参考，实际结果取决于志愿序与抽签权重）`
})
</script>

<style scoped>
.hot-tag {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 1px 8px 1px 6px;
  border-radius: 10px;
  font-size: 12px;
  line-height: 18px;
  background: #f4f4f5;
  color: #606266;
}

.hot-tag__bar {
  width: 4px;
  height: 12px;
  border-radius: 2px;
  background: currentColor;
}

.hot-tag__count {
  color: #909399;
}

.hot-tag--low {
  background: rgba(103, 194, 58, 0.12);
  color: #529b2e;
}

.hot-tag--medium {
  background: rgba(230, 162, 60, 0.14);
  color: #b88230;
}

.hot-tag--high {
  background: rgba(245, 108, 108, 0.12);
  color: #c45656;
}

.hot-tag--extreme {
  background: rgba(196, 86, 86, 0.16);
  color: #a33a3a;
}
</style>
