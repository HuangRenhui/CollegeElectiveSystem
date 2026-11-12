<template>
  <div class="page-container">
    <!-- 标题与面包屑重复，去掉；筛选、统计与阅读操作合并为同一行 -->
    <div class="search-bar notice-toolbar">
      <!-- 筛选：阅读状态 / 类型 / 标题关键字 -->
      <div class="notice-toolbar__filters">
        <el-radio-group v-model="readFilter">
          <el-radio-button value="all">全部公告</el-radio-button>
          <el-radio-button value="unread">仅未读</el-radio-button>
        </el-radio-group>

        <el-select v-model="typeFilter" placeholder="公告类型" clearable style="width: 150px">
          <el-option
            v-for="item in typeOptions"
            :key="item.value"
            :label="item.label"
            :value="item.value"
          />
        </el-select>

        <el-input
          v-model="keyword"
          placeholder="搜索公告标题"
          clearable
          :prefix-icon="Search"
          style="width: 220px"
        />
      </div>

      <div class="notice-toolbar__meta">
        <span class="text-muted">
          共 {{ appStore.notices.length }} 条可见公告，其中未读
          <span :class="{ 'text-danger': appStore.unreadNoticeCount > 0 }">
            {{ appStore.unreadNoticeCount }}
          </span>
          条
        </span>
        <el-button :icon="Refresh" circle :loading="loading" @click="loadNotices" />
        <el-button
          type="primary"
          plain
          :disabled="!appStore.unreadNoticeCount"
          @click="markAllRead"
        >
          全部标为已读
        </el-button>
      </div>
    </div>

    <!-- 公告列表 -->
    <div v-loading="loading" class="page-card notice-card">
      <el-empty v-if="!filteredNotices.length" description="暂无公告" />
      <ul v-else class="notice-list">
        <li
          v-for="item in pagedNotices"
          :key="item.id"
          class="notice-item"
          :class="{ 'is-read': appStore.isNoticeRead(item.id) }"
          @click="openDetail(item)"
        >
          <div class="notice-item__main">
            <span
              class="notice-item__dot"
              :class="{ 'is-unread': !appStore.isNoticeRead(item.id) }"
            />
            <el-tag v-if="item.topFlag === 1" size="small" type="danger" effect="plain">置顶</el-tag>
            <el-tag size="small" :type="noticeTypeTag(item.noticeType)" effect="plain">
              {{ noticeTypeText(item.noticeType) }}
            </el-tag>
            <span class="notice-item__title">{{ item.title }}</span>
            <el-tag
              size="small"
              :type="appStore.isNoticeRead(item.id) ? 'info' : 'danger'"
              effect="plain"
            >
              {{ appStore.isNoticeRead(item.id) ? '已读' : '未读' }}
            </el-tag>
          </div>

          <div class="notice-item__meta text-muted">
            <span>{{ formatTime(item.publishTime) }}</span>
            <span>浏览 {{ item.viewCount || 0 }}</span>
          </div>
        </li>
      </ul>

      <!-- 公告列表分页：数据已全量加载，前端分页即可 -->
      <div v-if="filteredNotices.length" class="pagination-wrapper">
        <el-pagination
          v-model:current-page="pageNum"
          v-model:page-size="pageSize"
          :page-sizes="[10, 20, 50]"
          :total="filteredNotices.length"
          layout="total, sizes, prev, pager, next, jumper"
          @size-change="pageNum = 1"
        />
      </div>
    </div>

    <!-- 公告详情 -->
    <el-dialog v-model="detailVisible" :title="detail.title" width="680px">
      <div class="notice-detail__meta">
        <el-tag size="small" :type="noticeTypeTag(detail.noticeType)" effect="plain">
          {{ noticeTypeText(detail.noticeType) }}
        </el-tag>
        <span class="text-muted">
          {{ formatTime(detail.publishTime) }} · 浏览 {{ detail.viewCount || 0 }}
        </span>
      </div>
      <div class="notice-detail__content">{{ detail.content }}</div>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { Refresh, Search } from '@element-plus/icons-vue'
import dayjs from 'dayjs'
import { useAppStore } from '@/store/modules/app'
import { useUserStore } from '@/store/modules/user'
import { getNoticeDetail, listNotices } from '@/api/common'
import { NOTICE_TYPE_OPTIONS, noticeTypeTag, noticeTypeText } from '@/utils/dict'

const appStore = useAppStore()
const userStore = useUserStore()

// 教师端不提供「选课」类型筛选：选课类公告面向学生发布，
// 教师关注的是系统通知与考试安排。学生端保持三类全量。
const typeOptions = computed(() =>
  userStore.isTeacher
    ? NOTICE_TYPE_OPTIONS.filter((item) => item.value !== 'SELECTION')
    : NOTICE_TYPE_OPTIONS
)

const loading = ref(false)
const readFilter = ref('all')
const typeFilter = ref('')
const keyword = ref('')

const detailVisible = ref(false)
const detail = ref({})

// 公告列表分页（前端分页，筛选结果变化时回到第一页）
const pageNum = ref(1)
const pageSize = ref(10)

/** 前端二次筛选：阅读状态 + 公告类型 + 标题关键字 */
const filteredNotices = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return appStore.notices.filter((item) => {
    if (readFilter.value === 'unread' && appStore.isNoticeRead(item.id)) {
      return false
    }
    if (typeFilter.value && item.noticeType !== typeFilter.value) {
      return false
    }
    if (kw && !String(item.title || '').toLowerCase().includes(kw)) {
      return false
    }
    return true
  })
})

/** 当前页公告：先按条件筛选，再按页码切片 */
const pagedNotices = computed(() => {
  const start = (pageNum.value - 1) * pageSize.value
  return filteredNotices.value.slice(start, start + pageSize.value)
})

// 筛选条件变化后回到第一页；数据变少时把页码收回到有效范围
watch([readFilter, typeFilter, keyword], () => {
  pageNum.value = 1
})

watch(
  () => filteredNotices.value.length,
  (total) => {
    const maxPage = Math.max(1, Math.ceil(total / pageSize.value))
    if (pageNum.value > maxPage) {
      pageNum.value = maxPage
    }
  }
)

onMounted(loadNotices)

/**
 * 拉取全部可见公告并写回 store。
 * 与顶部铃铛共用同一份数据，因此这里刷新后角标也会同步。
 */
async function loadNotices() {
  loading.value = true
  try {
    const { data } = await listNotices({ limit: 50 })
    appStore.setNotices(data)
  } finally {
    loading.value = false
  }
}

/**
 * 打开公告详情：先落地「已读」（角标与列表状态立即更新），再拉取详情。
 * 详情接口会累加浏览量；失败时降级展示列表里已有的内容。
 */
async function openDetail(item) {
  appStore.markNoticeRead(item.id)
  detail.value = { ...item }
  detailVisible.value = true

  try {
    const { data } = await getNoticeDetail(item.id)
    if (data) {
      detail.value = data
    }
  } catch {
    // 忽略：列表数据已可展示
  }
}

function markAllRead() {
  appStore.markAllNoticesRead()
}

function formatTime(value) {
  return value ? dayjs(value).format('YYYY-MM-DD HH:mm') : '-'
}
</script>

<style lang="scss" scoped>
/* 筛选、统计、操作合并为一行，两端对齐 */
.notice-toolbar {
  justify-content: space-between;
  gap: 12px;

  &__filters,
  &__meta {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 12px;
  }

  &__meta {
    flex-shrink: 0;
  }
}

.notice-card {
  padding: 8px 16px;
}

.notice-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.notice-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 14px 4px;
  border-bottom: 1px dashed #f0f0f0;
  cursor: pointer;

  &:last-child {
    border-bottom: none;
  }

  &:hover {
    background: #f5f7fa;
  }

  // 已读条目弱化标题，方便一眼扫出未读
  &.is-read .notice-item__title {
    color: #909399;
  }

  &__main {
    display: flex;
    align-items: center;
    gap: 8px;
    min-width: 0;
  }

  &__title {
    overflow: hidden;
    font-size: 14px;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__meta {
    display: flex;
    flex-shrink: 0;
    gap: 14px;
    font-size: 12px;
  }

  &__dot {
    flex-shrink: 0;
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: transparent;

    &.is-unread {
      background: $danger-color;
    }
  }
}

.notice-detail {
  &__meta {
    display: flex;
    align-items: center;
    gap: 10px;
    margin-bottom: 12px;
    font-size: 13px;
  }

  &__content {
    line-height: 1.9;
    white-space: pre-wrap;
  }
}
</style>
