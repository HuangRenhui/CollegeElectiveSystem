<template>
  <div class="page-container">
    <!-- 学期与阶段 -->
    <el-card shadow="never" class="phase-card">
      <template #header>
        <div class="card-header">
          <div class="card-header__left">
            <span>抽签控制台</span>
            <el-select
              v-model="semesterId"
              placeholder="选择学期"
              style="width: 220px"
              @change="handleSemesterChange"
            >
              <el-option
                v-for="item in semesterOptions"
                :key="item.id"
                :label="`${item.semesterName}${item.isCurrent === 1 ? '（当前学期）' : ''}`"
                :value="item.id"
              />
            </el-select>
          </div>
          <el-button link type="primary" :icon="Refresh" @click="loadAll">刷新</el-button>
        </div>
      </template>

      <el-alert v-if="!semester" type="info" :closable="false" title="请选择学期" />

      <template v-else>
        <el-alert
          v-if="readOnly"
          class="readonly-alert"
          type="info"
          :closable="false"
          show-icon
          :title="readOnlyTip"
          description="仅可查看既往抽签批次与报告，不能再开启填报、执行抽签、回滚或恢复流程。"
        />

        <!-- 已结束时后续轮次是「未开始」而不是「进行中」，因此把 process 状态改为 wait，
             否则 R1 结束后 R2 填报会被渲染成蓝色进行中 -->
        <el-steps
          :active="stepActive"
          :process-status="phase === 'CLOSED' ? 'wait' : 'process'"
          align-center
          finish-status="success"
          class="phase-steps"
        >
          <el-step title="R1 填报" />
          <el-step title="R1 抽签" />
          <el-step title="R1 公布" />
          <el-step title="R2 填报" />
          <el-step title="R2 抽签" />
          <el-step title="R2 公布" />
        </el-steps>

        <div class="phase-meta">
          <el-tag :type="phaseTag" effect="dark">{{ phaseText }}</el-tag>
          <span>执行方式：</span>
          <el-radio-group v-model="drawMode" size="small" :disabled="readOnly" @change="handleDrawModeChange">
            <el-radio-button label="AUTO">自动</el-radio-button>
            <el-radio-button label="MANUAL">手动</el-radio-button>
          </el-radio-group>
          <span class="text-muted">
            {{ drawMode === 'AUTO'
              ? '填报截止后，下一次打开或被访问时自动出结果'
              : '由管理员依次点击「截止 → 抽签 → 公布」' }}
          </span>
          <span v-if="semester.wishStartTime">填报开始：{{ formatDateTime(semester.wishStartTime) }}</span>
          <span v-if="semester.wishEndTime">填报截止：{{ formatDateTime(semester.wishEndTime) }}</span>
          <el-button v-if="canEditWishEnd" link type="primary" size="small" @click="openTimeEdit">
            修改
          </el-button>
          <span v-if="semester.publishTime">结果公布：{{ formatDateTime(semester.publishTime) }}</span>
          <span v-if="semester.r1DropDeadline">R1 退选截止：{{ formatDateTime(semester.r1DropDeadline) }}</span>
          <el-tag size="small" :type="semester.forceAdjust === 1 ? 'warning' : 'info'" effect="plain">
            {{ semester.forceAdjust === 1 ? '强制接受调剂' : '学生可拒绝调剂' }}
          </el-tag>
        </div>

        <div v-if="!readOnly" class="phase-actions">
          <!-- 与概览页一致的选课开关与重算入口，便于在抽签控制台直接处理 -->
          <el-button
            :type="channelOpen ? 'danger' : 'success'"
            :loading="switchLoading"
            :disabled="switchLoading"
            @click="toggleSwitch"
          >
            {{ channelOpen ? '关闭选课' : '开启选课' }}
          </el-button>
          <el-button @click="openSync">重算选课人数</el-button>
          <el-tooltip placement="top" :show-after="200">
            <template #content>
              <div style="max-width: 320px; line-height: 1.6;">
                本系统采用「志愿填报 + 抽签」分配名额，名额在抽签时一次性写定；
                如发现页面显示的名额与实际人数不一致，可执行「重算选课人数」进行校正。
              </div>
            </template>
            <el-icon class="op-tip" aria-label="操作说明"><InfoFilled /></el-icon>
          </el-tooltip>

          <el-button
            v-if="canOpenR1"
            type="primary"
            :icon="VideoPlay"
            :disabled="actionLoading || !channelOpen"
            @click="openDialog('r1')"
          >
            开启 R1 填报
          </el-button>

          <!-- R1 公布后误点「结束本轮选课」的补救：R2 还没执行时可直接续上第二轮机 -->
          <el-button
            v-if="canResumeR2"
            type="success"
            :icon="Refresh"
            :disabled="actionLoading"
            @click="openDialog('resume-r2')"
          >
            恢复 R2 流程
          </el-button>

          <el-button
            v-if="isCollecting"
            type="warning"
            :icon="Lock"
            :loading="actionLoading"
            :disabled="actionLoading"
            @click="handleLock"
          >
            截止填报
          </el-button>

          <el-button
            v-if="isLocked"
            type="danger"
            :icon="MagicStick"
            :loading="actionLoading"
            :disabled="actionLoading"
            @click="handleDraw"
          >
            执行抽签
          </el-button>

          <el-button
            v-if="isLocked"
            type="warning"
            plain
            :icon="EditPen"
            :disabled="actionLoading"
            @click="openDialog('reopen')"
          >
            重新开放填报
          </el-button>

          <el-button
            v-if="isDrawing"
            type="success"
            :icon="Promotion"
            :loading="actionLoading"
            :disabled="actionLoading"
            @click="handlePublish"
          >
            公布本轮结果
          </el-button>

          <el-button
            v-if="isDrawing"
            type="info"
            plain
            :icon="RefreshLeft"
            :loading="actionLoading"
            :disabled="actionLoading"
            @click="handleRevert"
          >
            回滚本轮结果
          </el-button>

          <el-button
            v-if="isR1Published"
            type="primary"
            :icon="VideoPlay"
            :disabled="actionLoading || !channelOpen"
            @click="openDialog('r2')"
          >
            开启 R2 填报
          </el-button>

          <el-button
            v-if="isPublished"
            type="info"
            plain
            :icon="CircleCheck"
            :loading="actionLoading"
            :disabled="actionLoading"
            @click="handleClose"
          >
            结束本轮选课
          </el-button>

          <span class="phase-actions__hint">
            {{ drawMode === 'AUTO'
              ? '自动模式：填报截止后由定时任务自动完成截止 → 抽签 → 公布，也可在此提前执行'
              : '手动模式：按「截止 → 抽签 → 公布」逐步执行，便于先核对停开课程与数据' }}
          </span>
        </div>
      </template>
    </el-card>

    <!-- 批次 -->
    <el-card shadow="never" class="batch-card">
      <template #header>
        <div class="card-header">
          <span>抽签批次</span>
          <div class="card-header__extra">
            <span class="card-header__hint">每次抽签均留档，seed / 输入快照可用于复算核验</span>
            <el-switch
              v-model="showHistory"
              size="small"
              active-text="显示历史留档"
              @change="loadBatches"
            />
          </div>
        </div>
      </template>

      <el-table
        v-loading="loadingBatches"
        :data="batches"
        stripe
        border
        scrollbar-always-on
      >
        <el-table-column label="轮次" width="70" align="center">
          <template #default="{ row }">
            <el-tag :type="row.roundNo === 2 ? 'warning' : 'primary'">R{{ row.roundNo }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="次数" width="80" align="center">
          <template #default="{ row }">第 {{ row.attemptNo ?? 1 }} 次</template>
        </el-table-column>
        <el-table-column label="参与学生" width="95" align="center" prop="participantCount" />
        <el-table-column label="志愿数" width="85" align="center" prop="wishCount" />
        <el-table-column label="中签数" width="85" align="center" prop="hitCount" />
        <el-table-column label="满足率" width="95" align="center">
          <template #default="{ row }">{{ row.satisfyRate == null ? '—' : `${row.satisfyRate}%` }}</template>
        </el-table-column>
        <el-table-column label="权重策略" width="105" align="center" prop="weightStrategy" />
        <el-table-column label="执行时间" width="130" align="center">
          <template #default="{ row }">{{ formatMoment(row.endTime || row.startTime) || '—' }}</template>
        </el-table-column>
        <el-table-column label="公布时间" width="130" align="center">
          <template #default="{ row }">{{ formatMoment(row.publishTime) || '未公布' }}</template>
        </el-table-column>
        <el-table-column label="seed" min-width="110" align="center">
          <template #default="{ row }">
            <span class="seed-text" :title="row.seed">{{ row.seed }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110" align="center">
          <template #default="{ row }">
            <el-tooltip
              :disabled="!row.voidReason"
              :content="row.voidReason ? `作废原因：${row.voidReason}` : ''"
              placement="top"
            >
              <el-tag size="small" :type="batchStatusTag(row.status)" effect="plain">
                {{ batchStatusText(row.status) }}
              </el-tag>
            </el-tooltip>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="95" align="center" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="showReport(row)">查看报告</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-empty
        v-if="!loadingBatches && !batches.length"
        :description="showHistory
          ? '暂无批次记录'
          : '暂无有效批次；如需追溯重跑/回滚记录，请打开「显示历史留档」'"
      />
    </el-card>

    <!-- 开启填报弹窗 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="480px">
      <el-form label-width="110px">
        <el-form-item v-if="dialogType === 'r1'" label="填报开始">
          <el-date-picker
            v-model="form.wishStart"
            type="datetime"
            placeholder="默认立即开始"
            :disabled-date="disablePastDate"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="填报截止" required>
          <el-date-picker
            v-model="form.wishEnd"
            type="datetime"
            placeholder="请选择截止时间（必填）"
            :default-time="defaultWishTime"
            :disabled-date="disablePastDate"
            style="width: 100%"
          />
        </el-form-item>
        <!-- 已有官方结果的学期重开一轮会作废旧批次，必须留书面原因供审计 -->
        <el-form-item v-if="dialogType === 'r1' && phase === 'CLOSED'" label="重开原因" required>
          <el-input
            v-model="form.reason"
            type="textarea"
            :rows="2"
            maxlength="200"
            show-word-limit
            placeholder="例如：补录转专业学生，需重新执行一轮抽签"
          />
        </el-form-item>
        <el-alert
          v-if="dialogType === 'r2'"
          type="warning"
          :closable="false"
          show-icon
          title="开启 R2 会同时关闭 R1 退选窗口"
          description="R2 只面向仍有剩余名额的课程，第二轮结果为最终结果，不可退选。"
        />
        <el-alert
          v-if="dialogType === 'reopen'"
          type="warning"
          :closable="false"
          show-icon
          title="仅「已截止待抽签」的轮次可重新开放"
          description="开放后学生可补填或修改志愿；到新的截止时间后，自动模式会再次执行「截止 → 抽签 → 公布」。若到时仍无有效志愿，系统会生成空批次直接收尾，不再卡住。"
        />
        <el-alert
          v-if="dialogType === 'resume-r2'"
          type="warning"
          :closable="false"
          show-icon
          title="恢复后继续第二轮机"
          description="会把学期状态从「已结束」拉回「填报中」，重新开放 R2 填报；到达截止时间后仍按当前执行方式完成「截止 → 抽签 → 公布」。"
        />
        <!-- 自动模式下「截止 → 抽签 → 公布」由访问触发，不会等管理员逐轮点击，
             提前说明可以避免事后误以为是「结束本轮选课」改动了后续轮次 -->
        <el-alert
          v-if="drawMode === 'AUTO'"
          style="margin-top: 8px"
          type="info"
          :closable="false"
          show-icon
          title="当前为自动执行方式"
          description="到了填报截止时间，系统会自动完成「截止 → 抽签 → 公布」，不会等待手动确认。若希望逐轮确认，请先切换为「手动」。"
        />
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" :disabled="!form.wishEnd" @click="handleOpen">确定</el-button>
      </template>
    </el-dialog>

    <!-- 修改填报截止时间：与概览页同一能力，填报中可直接顺延/提前 -->
    <el-dialog v-model="timeVisible" title="修改填报截止时间" width="440px" :close-on-click-modal="false">
      <el-form label-width="96px">
        <el-form-item label="填报开始">
          <span>{{ formatDateTime(semester?.wishStartTime) || '—' }}</span>
        </el-form-item>
        <el-form-item label="填报截止" required>
          <el-date-picker
            v-model="timeEnd"
            type="datetime"
            placeholder="请选择截止时间"
            :disabled-date="disablePastDate"
            :default-time="defaultWishTime"
            style="width: 100%"
          />
        </el-form-item>
      </el-form>
      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="开始时间不可修改；截止时间更新后，自动模式会按新时间完成「截止 → 抽签 → 公布」。"
      />
      <template #footer>
        <el-button @click="timeVisible = false">取消</el-button>
        <el-button type="primary" :loading="timeSaving" :disabled="!timeEnd" @click="saveTimeEdit">
          保存
        </el-button>
      </template>
    </el-dialog>

    <!-- 重算选课人数弹窗 -->
    <el-dialog v-model="syncVisible" title="重算选课人数" width="520px" :close-on-click-modal="false">
      <el-alert
        type="warning"
        :closable="false"
        show-icon
        title="重算说明"
        description="将按选课记录重新统计各课程的已选人数，并写回课程的已选人数字段。当页面显示的名额与实际人数不一致时使用。"
      />
      <p class="text-muted mt-16">重算过程可能耗时较长，请勿重复提交。</p>

      <template #footer>
        <el-button @click="syncVisible = false">取消</el-button>
        <el-button type="primary" :loading="syncing" @click="doSync">确定重算</el-button>
      </template>
    </el-dialog>

    <!-- 报告抽屉：快照状态与口径说明收进标题栏悬浮提示，正文不再占用纵向空间 -->
    <el-drawer v-model="reportVisible" size="760px">
      <template #header>
        <div class="report-header">
          <span class="report-header__title">抽签报告</span>
          <div v-if="report" class="report-header__tips">
            <!-- 无快照时不显示该图标：这种情况已由下方的口径说明提示覆盖，避免出现「输入快照 无」的空状态 -->
            <el-popover v-if="report.snapshotAvailable" placement="bottom" :width="320" trigger="hover">
              <template #reference>
                <el-icon class="report-tip" aria-label="输入快照"><Files /></el-icon>
              </template>
              <div class="report-tip__panel">
                <div class="report-tip__row">
                  <span>输入快照</span>
                  <el-tag size="small" effect="plain" type="success">已留档</el-tag>
                </div>
                <div v-if="report.snapshotHash" class="report-tip__hash" :title="report.snapshotHash">
                  SHA-256 {{ report.snapshotHash.slice(0, 16) }}…
                </div>
                <div v-if="report.snapshotSize" class="report-tip__row">
                  {{ formatSize(report.snapshotSize) }}
                </div>
                <el-button link type="primary" @click="downloadSnapshot(report.batch.id)">
                  下载快照 JSON
                </el-button>
              </div>
            </el-popover>
            <el-tooltip v-if="report.seatBasis === 'CURRENT'" placement="bottom" :show-after="200">
              <template #content>
                <div style="max-width: 320px; line-height: 1.6">
                  该批次没有输入快照：剩余名额与志愿数按当前选课数据计算，无法还原抽签时刻口径（批次产生于留档升级之前）。
                </div>
              </template>
              <el-icon class="report-tip report-tip--warning" aria-label="名额口径说明">
                <WarningFilled />
              </el-icon>
            </el-tooltip>
          </div>
        </div>
      </template>
      <template v-if="report">
        <el-descriptions :column="2" border class="report-desc">
          <el-descriptions-item label="轮次">
            R{{ report.batch?.roundNo }}（第 {{ report.batch?.attemptNo ?? 1 }} 次）
          </el-descriptions-item>
          <el-descriptions-item label="批次状态">
            <el-tag size="small" :type="batchStatusTag(report.batch?.status)" effect="plain">
              {{ batchStatusText(report.batch?.status) }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="参与学生">{{ report.batch?.participantCount }}</el-descriptions-item>
          <el-descriptions-item label="志愿总数">{{ report.batch?.wishCount }}</el-descriptions-item>
          <el-descriptions-item label="中签总数">{{ report.batch?.hitCount }}</el-descriptions-item>
          <el-descriptions-item label="学生满足率">{{ report.batch?.satisfyRate }}%</el-descriptions-item>
          <el-descriptions-item label="零中签学生">
            <el-tag :type="report.zeroHitStudents > 0 ? 'warning' : 'success'">
              {{ report.zeroHitStudents }} 人
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="结果公布">
            {{ formatMoment(report.batch?.publishTime) || '未公布' }}
          </el-descriptions-item>
          <el-descriptions-item label="公布人">{{ operatorText(report.batch?.publishBy) }}</el-descriptions-item>
          <el-descriptions-item label="随机种子" :span="2">
            <span class="seed-text">{{ report.batch?.seed }}</span>
          </el-descriptions-item>
        </el-descriptions>

        <el-alert
          v-if="report.batch && report.batch.status !== 'EFFECTIVE'"
          class="report-alert"
          type="info"
          :closable="false"
          show-icon
          title="历史批次"
          description="该批次已被重跑覆盖或已回滚，不再是当前有效结果；报表口径优先按抽签时快照还原。"
        />

        <el-alert
          v-if="report.zeroHitStudents > 0"
          class="report-alert"
          type="warning"
          :closable="false"
          show-icon
          :title="`${report.zeroHitStudents} 名学生本轮零中签，建议在教务端人工补选，不要让其无课可上`"
        />

        <el-table :data="report.courses" stripe max-height="480">
          <el-table-column prop="courseName" label="课程" min-width="150" />
          <el-table-column label="类型" width="80" align="center">
            <template #default="{ row }">
              <el-tag size="small" :type="courseTypeTag(row.courseType)" effect="plain">
                {{ courseTypeText(row.courseType) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="capacity" label="名额" width="80" align="center" />
          <el-table-column prop="wishCount" label="志愿数" width="80" align="center" />
          <el-table-column prop="hitCount" label="中签" width="80" align="center" />
          <el-table-column prop="adjustCount" label="调剂" width="80" align="center" />
          <el-table-column prop="remainingSeat" label="剩余" width="80" align="center" />
        </el-table>
        <el-empty v-if="!report.courses?.length" description="该批次没有课程数据" />
      </template>
    </el-drawer>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { CircleCheck, EditPen, Files, InfoFilled, Lock, MagicStick, Promotion, Refresh, RefreshLeft, VideoPlay, WarningFilled } from '@element-plus/icons-vue'
import { getSelectionSwitch, listSemesterOptions, switchSelection, syncSelectionCount } from '@/api/admin'
import { formatDateTime, formatMoment } from '@/utils/datetime'
import { downloadBlob } from '@/utils/download'
import {
  closeLottery,
  drawLottery,
  getAdminLotteryStatus,
  getLotteryReport,
  getLotterySnapshot,
  listLotteryBatches,
  lockLottery,
  openLotteryR1,
  openLotteryR2,
  publishLottery,
  reopenLottery,
  resumeLotteryR2,
  revertLottery,
  updateLotteryDrawMode,
  updateLotteryWishEnd
} from '@/api/lottery'
import { courseTypeTag, courseTypeText } from '@/utils/dict'

defineOptions({ name: 'AdminLottery' })

const semesterOptions = ref([])
const semesterId = ref(null)
const batches = ref([])
// 审计视图：默认只显示当前有效批次，避免日常操作误选历史
const showHistory = ref(false)
const loadingBatches = ref(false)
const submitting = ref(false)
// 阶段操作（截止/抽签/公布/回滚/结束）的全局防重：
// 抽签批算耗时可达数秒，重复点击会重复发起请求，界面也只应反映一次结果
const actionLoading = ref(false)
// AUTO：填报截止后自动出结果（默认）；MANUAL：管理员逐步执行
const drawMode = ref('AUTO')
// 历史学期只读：接口返回前先用「是否当前学期」兜底，避免首帧闪现操作按钮
const readOnlyFromApi = ref(null)
const readOnlyReason = ref('')

// 选课通道总闸：关闭时学生无法保存志愿，也不允许开启新一轮填报
const channelOpen = ref(true)
const switchLoading = ref(false)

/** 读取通道状态；接口异常时按「开」处理，避免误禁用把管理员挡在门外 */
async function loadChannelSwitch() {
  try {
    const { data } = await getSelectionSwitch()
    channelOpen.value = data !== 'off'
  } catch {
    channelOpen.value = true
  }
}

/** 开启 / 关闭填报通道：二次确认后再提交，避免误触导致学生无法提交志愿 */
async function toggleSwitch() {
  const next = channelOpen.value ? 'off' : 'on'
  try {
    await ElMessageBox.confirm(
      next === 'on'
        ? '开启后学生即可提交志愿，确定开启填报通道吗？'
        : '关闭后学生将无法提交志愿，确定关闭填报通道吗？',
      next === 'on' ? '开启填报确认' : '关闭填报确认',
      { type: 'warning', confirmButtonText: next === 'on' ? '确定开启' : '确定关闭' }
    )
  } catch {
    // 用户取消
    return
  }
  switchLoading.value = true
  try {
    await switchSelection(next)
    channelOpen.value = next === 'on'
    ElMessage.success(next === 'on' ? '填报通道已开启' : '填报通道已关闭')
  } finally {
    switchLoading.value = false
  }
}

const syncVisible = ref(false)
const syncing = ref(false)

function openSync() {
  syncVisible.value = true
}

async function doSync() {
  syncing.value = true
  try {
    await syncSelectionCount()
    syncVisible.value = false
    ElMessage.success('选课人数重算完成')
  } catch {
    // 执行失败已由拦截器提示
  } finally {
    syncing.value = false
  }
}

const dialogVisible = ref(false)
const dialogType = ref('r1')
const form = reactive({ wishStart: null, wishEnd: null, reason: '' })

const reportVisible = ref(false)
const report = ref(null)
// 填报截止时间选择器选中日期后的默认时刻（取打开弹窗那一刻）
const defaultWishTime = ref(new Date())

// 修改填报截止时间
const timeVisible = ref(false)
const timeSaving = ref(false)
const timeEnd = ref(null)

const PHASE_TEXT = {
  IDLE: '未开启志愿填报',
  R1_COLLECTING: 'R1 志愿填报中',
  R1_LOCKED: 'R1 已截止（待抽签）',
  R1_DRAWING: 'R1 抽签完成（待公布）',
  R1_PUBLISHED: 'R1 结果已公布',
  R2_COLLECTING: 'R2 志愿填报中',
  R2_LOCKED: 'R2 已截止（待抽签）',
  R2_DRAWING: 'R2 抽签完成（待公布）',
  R2_PUBLISHED: 'R2 结果已公布（最终）',
  CLOSED: '本轮选课已结束'
}

const BATCH_STATUS = {
  EFFECTIVE: { text: '已生效', tag: 'success' },
  SUPERSEDED: { text: '已被覆盖', tag: 'info' },
  REVERTED: { text: '已回滚', tag: 'danger' }
}

function batchStatusText(status) {
  return (BATCH_STATUS[status] || BATCH_STATUS.EFFECTIVE).text
}

function batchStatusTag(status) {
  return (BATCH_STATUS[status] || BATCH_STATUS.EFFECTIVE).tag
}

const PHASE_STEP = {
  IDLE: 0,
  R1_COLLECTING: 0,
  R1_LOCKED: 1,
  R1_DRAWING: 2,
  R1_PUBLISHED: 3,
  R2_COLLECTING: 3,
  R2_LOCKED: 4,
  R2_DRAWING: 5,
  R2_PUBLISHED: 6,
  // CLOSED 是两轮共用的终态，不能固定映射为「全部完成」；
  // 实际停在哪一步由 closedStep 按批次推算
  CLOSED: 6
}

const semester = computed(() => semesterOptions.value.find((item) => item.id === semesterId.value) || null)
const phase = computed(() => semester.value?.lotteryPhase || 'IDLE')

/** 历史学期只读：以接口判定为准，接口未返回时按「非当前学期」兜底 */
const readOnly = computed(() => {
  if (readOnlyFromApi.value !== null) return readOnlyFromApi.value
  return semester.value ? semester.value.isCurrent !== 1 : false
})
const readOnlyTip = computed(() =>
  readOnly.value ? readOnlyReason.value || '非当前学期，仅可查看历史记录' : ''
)

/**
 * 已结束的学期实际走到第几步。
 *
 * <p>{@code CLOSED} 本身不记录「从哪一轮结束」，这里以<b>最后一次有效批次</b>
 * （{@code status = EFFECTIVE}）为准：最新是 R1 → 停在「R1 公布」（3）；
 * 最新是 R2 → 两轮走完（6）。被覆盖或已回滚的历史批次不参与判断。</p>
 *
 * <p>为什么不能取「最大轮次」：重开 R1 时，上一轮遗留的 R2 批次仍在库里，
 * 按最大轮次会把 R1 后结束的学期误判成两轮都完成——正是「结束本轮选课后 R2 变成已完成」的来源。</p>
 *
 * <p>时间字段是 {@code yyyy-MM-dd HH:mm:ss} 的定长格式，可直接按字符串比较，避免时区解析差异。</p>
 */
const effectiveBatches = computed(() =>
  batches.value.filter((item) => (item.status || 'EFFECTIVE') === 'EFFECTIVE')
)

const closedStep = computed(() => {
  if (!effectiveBatches.value.length) {
    // 一个有效批次都没有：这套流程从未执行过（或结果已全部回滚），不能假装走到了 R1 公布
    return 0
  }
  const timeKey = (item) => item.createTime || item.endTime || ''
  const latest = effectiveBatches.value.reduce((prev, curr) =>
    (timeKey(curr) > timeKey(prev) ? curr : prev))
  return Number(latest.roundNo) >= 2 ? 6 : 3
})

const phaseText = computed(() => {
  if (phase.value === 'CLOSED') {
    if (closedStep.value >= 6) return '本轮选课已结束（两轮均已完成）'
    if (closedStep.value === 3) return '本轮选课已结束（R1 后结束，未开启 R2）'
    return '本轮选课已结束（未执行抽签）'
  }
  return PHASE_TEXT[phase.value] || phase.value
})

const stepActive = computed(() =>
  phase.value === 'CLOSED' ? closedStep.value : (PHASE_STEP[phase.value] ?? 0)
)

const phaseTag = computed(() => {
  if (phase.value.includes('PUBLISHED')) return 'success'
  if (phase.value.includes('DRAWING')) return 'warning'
  if (phase.value.includes('LOCKED')) return 'danger'
  if (phase.value.includes('COLLECTING')) return 'primary'
  return 'info'
})

const canOpenR1 = computed(() => ['IDLE', 'CLOSED'].includes(phase.value))

/**
 * 是否可恢复 R2：学期已结束，且最后一次执行的是 R1（R2 还没跑）。
 * 最新批次已是 R2 时说明两轮都完成，只能回滚，不能「恢复」。
 */
const canResumeR2 = computed(() => phase.value === 'CLOSED' && closedStep.value === 3)
const isCollecting = computed(() => phase.value.endsWith('_COLLECTING'))
const isLocked = computed(() => phase.value.endsWith('_LOCKED'))

const dialogTitle = computed(() => {
  if (dialogType.value === 'r1') return '开启 R1 志愿填报'
  if (dialogType.value === 'r2') return '开启 R2 志愿填报'
  if (dialogType.value === 'resume-r2') return '恢复 R2 填报流程'
  return phase.value.startsWith('R2') ? '重新开放 R2 填报' : '重新开放 R1 填报'
})
const isDrawing = computed(() => phase.value.endsWith('_DRAWING'))
const isR1Published = computed(() => phase.value === 'R1_PUBLISHED')
const isPublished = computed(() => phase.value.endsWith('_PUBLISHED'))

/** 仅「填报中」的当前学期可直接改截止时间；其余阶段走截止/重开/开启新一轮 */
const canEditWishEnd = computed(() => isCollecting.value && !readOnly.value)

function openTimeEdit() {
  const nextMinute = new Date(Math.ceil(Date.now() / 60000) * 60000)
  // 预填现有截止时间；旧学期可能没有该字段，退回下一个整分钟
  const existing = semester.value?.wishEndTime
  timeEnd.value = existing ? new Date(String(existing).replace(' ', 'T')) : nextMinute
  defaultWishTime.value = nextMinute
  timeVisible.value = true
}

async function saveTimeEdit() {
  if (!timeEnd.value) {
    ElMessage.warning('请选择填报截止时间')
    return
  }
  if (new Date(timeEnd.value).getTime() <= Date.now()) {
    ElMessage.warning('填报截止时间必须晚于当前时间')
    return
  }
  timeSaving.value = true
  try {
    await updateLotteryWishEnd(semesterId.value, { wishEnd: toIso(timeEnd.value) })
    ElMessage.success('填报截止时间已更新')
    timeVisible.value = false
    // 后端已按新截止时间重排自动任务，这里只需刷新阶段与时间展示
    await loadAll()
  } finally {
    timeSaving.value = false
  }
}

onMounted(() => {
  loadSemesters()
  loadChannelSwitch()
})
onBeforeUnmount(clearDeadlineTimer)

async function loadSemesters() {
  const { data } = await listSemesterOptions()
  semesterOptions.value = data || []
  if (!semesterId.value) {
    const current = semesterOptions.value.find((item) => item.isCurrent === 1)
    semesterId.value = current?.id ?? semesterOptions.value[0]?.id ?? null
  }
  if (semesterId.value) {
    applyHistoryDefault()
    await syncStatus()
    await loadBatches()
  }
}

/** 历史学期默认展开留档（只读场景就是要看旧记录）；当前学期默认只看有效批次 */
function applyHistoryDefault() {
  const target = semesterOptions.value.find((item) => item.id === semesterId.value)
  showHistory.value = !!target && target.isCurrent !== 1
}

async function loadAll() {
  await loadSemesters()
  if (semesterId.value) {
    await syncStatus()
    await loadBatches()
  }
}

function handleSemesterChange() {
  report.value = null
  // 先清掉上一个学期的只读判定，避免切换瞬间沿用旧状态
  readOnlyFromApi.value = null
  readOnlyReason.value = ''
  applyHistoryDefault()
  syncStatus().then(loadBatches)
}

/**
 * 截止时刻自动刷新。
 *
 * <p>自动推进在后台按截止时间完成，页面不刷新会一直停在「填报中」，
 * 此时再点「截止填报」只会收到「当前不在填报阶段」的报错。</p>
 */
let deadlineTimer = null
/** 已过截止但仍停留在填报阶段的复查次数，最多追 1 分钟 */
let deadlineProbe = 0

function clearDeadlineTimer() {
  if (deadlineTimer) {
    clearTimeout(deadlineTimer)
    deadlineTimer = null
  }
}

function scheduleDeadlineRefresh(status) {
  clearDeadlineTimer()
  // 仅填报阶段需要盯：阶段一旦变化就停止
  if (!phase.value.endsWith('_COLLECTING')) return
  const end = status?.autoDrawAt || status?.wishEndTime || semester.value?.wishEndTime
  if (!end) return
  const at = new Date(end).getTime()
  if (Number.isNaN(at)) return
  let delay
  if (at <= Date.now()) {
    // 已过截止：后端 1 秒内推进、抽签落库需几秒，5 秒后复查；
    // 每轮复查都基于最新阶段重排，阶段变了自动停
    if (deadlineProbe >= 12) return
    deadlineProbe += 1
    delay = 5000
  } else {
    deadlineProbe = 0
    delay = at - Date.now() + 10000
  }
  deadlineTimer = setTimeout(async () => {
    deadlineTimer = null
    await syncStatus()
    await loadBatches()
  }, delay)
}

/**
 * 拉取管理端抽签状态。
 *
 * <p>自动模式下这次请求会让后端检查「是否已过填报截止」，
 * 满足条件时直接完成 截止 → 抽签 → 公布，并把最新阶段写回学期选项。</p>
 */
async function syncStatus() {
  if (!semesterId.value) return
  try {
    const { data } = await getAdminLotteryStatus(semesterId.value)
    if (!data) return
    drawMode.value = data.drawMode || 'AUTO'
    // 接口未返回该字段时保持 null，继续用「是否当前学期」兜底
    readOnlyFromApi.value = data.readOnly === true ? true : (data.readOnly === false ? false : null)
    readOnlyReason.value = data.readOnlyReason || ''
    // 只读学期（含「当前学期但已过结束日期」）默认展开历史留档
    if (data.readOnly === true) showHistory.value = true
    const target = semesterOptions.value.find((item) => item.id === semesterId.value)
    if (target) {
      target.lotteryPhase = data.phase
      target.publishTime = data.publishTime
      target.r1DropDeadline = data.r1DropDeadline
      if (data.autoDrawAt) target.wishEndTime = data.autoDrawAt
    }
    // 到了截止时刻自动刷新：避免停留在过期阶段上误点按钮
    scheduleDeadlineRefresh(data)
  } catch {
    // 状态探测失败时沿用学期列表里的阶段，不打断页面
  }
}

async function handleDrawModeChange(mode) {
  try {
    await updateLotteryDrawMode(semesterId.value, mode)
    ElMessage.success(mode === 'AUTO' ? '已切换为自动出结果' : '已切换为手动执行')
  } catch {
    // 失败回滚选中项，避免界面与实际配置不一致
    drawMode.value = mode === 'AUTO' ? 'MANUAL' : 'AUTO'
  }
}

async function loadBatches() {
  if (!semesterId.value) return
  loadingBatches.value = true
  try {
    const { data } = await listLotteryBatches(semesterId.value, {
      includeHistory: showHistory.value
    })
    batches.value = data || []
  } catch {
    batches.value = []
  } finally {
    loadingBatches.value = false
  }
}

function openDialog(type) {
  dialogType.value = type
  form.wishStart = null
  // 默认预填此刻（向上取整到下一分钟），避免选择器打开是空白
  const now = new Date(Math.ceil(Date.now() / 60000) * 60000)
  form.wishEnd = now
  form.reason = ''
  // 选日期时默认带上打开弹窗的当前时刻，而不是落到 00:00:00
  defaultWishTime.value = now
  dialogVisible.value = true
}

async function handleOpen() {
  // 截止时间是本轮填报的结束依据（自动模式下也是出结果时刻），必须明确选择
  if (!form.wishEnd) {
    ElMessage.warning('请先选择填报截止时间')
    return
  }
  // 开始时间早于当前会写出「昨天开始」的填报窗口：阶段已切换为填报中，
  // 学生端也只能看到一个已经过去的开始时间，事后无法解释
  if (form.wishStart && new Date(form.wishStart).getTime() < Date.now()) {
    ElMessage.warning('填报开始时间不能早于当前时间')
    return
  }
  if (new Date(form.wishEnd).getTime() <= Date.now()) {
    ElMessage.warning('填报截止时间必须晚于当前时间')
    return
  }
  // 开始与截止相等会得到零长度填报窗口：学生端倒计时立刻结束，阶段却仍停在填报中
  if (form.wishStart && new Date(form.wishEnd).getTime() <= new Date(form.wishStart).getTime()) {
    ElMessage.warning('填报截止时间必须晚于开始时间')
    return
  }
  // 已结束学期重开一轮会作废旧官方结果，后端强制要求原因，这里先拦住空提交
  if (dialogType.value === 'r1' && phase.value === 'CLOSED' && form.reason.trim().length < 2) {
    ElMessage.warning('请填写重开原因（不少于 2 个字符），将写入批次留档')
    return
  }
  submitting.value = true
  try {
    const params = {}
    if (dialogType.value === 'r1' && form.wishStart) params.wishStart = toIso(form.wishStart)
    if (form.wishEnd) params.wishEnd = toIso(form.wishEnd)
    if (dialogType.value === 'r1' && form.reason.trim()) params.reason = form.reason.trim()

    if (dialogType.value === 'r1') {
      await openLotteryR1(semesterId.value, params)
      ElMessage.success('已开启 R1 志愿填报')
    } else if (dialogType.value === 'reopen') {
      await reopenLottery(semesterId.value, params)
      ElMessage.success('已重新开放填报')
    } else if (dialogType.value === 'resume-r2') {
      await resumeLotteryR2(semesterId.value, params)
      ElMessage.success('已恢复 R2 填报流程，可继续「截止 → 抽签 → 公布」')
    } else {
      await openLotteryR2(semesterId.value, params)
      ElMessage.success('已开启 R2 志愿填报')
    }
    dialogVisible.value = false
    await loadAll()
  } finally {
    submitting.value = false
  }
}

/**
 * 执行一次阶段操作：统一做防重、确认取消处理与 loading 收口。
 * 错误提示由 axios 拦截器统一给出，这里不再重复弹窗。
 */
async function runPhaseAction(confirmOptions, action, successMessage) {
  if (actionLoading.value) return
  try {
    await ElMessageBox.confirm(...confirmOptions)
  } catch {
    // 用户取消：保持原状态
    return
  }
  actionLoading.value = true
  try {
    await action()
    if (successMessage) ElMessage.success(successMessage)
    await loadAll()
  } finally {
    actionLoading.value = false
  }
}

function handleLock() {
  return runPhaseAction(
    ['截止后学生将无法再修改志愿，确定截止本轮填报？', '截止填报', { type: 'warning' }],
    () => lockLottery(semesterId.value),
    '已截止填报'
  )
}

async function handleDraw() {
  if (actionLoading.value) return
  try {
    await ElMessageBox.confirm(
      `将基于当前志愿快照执行 R${phase.value.startsWith('R2') ? 2 : 1} 抽签。执行期间学生看到「抽签中」，确定继续？`,
      '执行抽签',
      { type: 'warning', confirmButtonText: '开始抽签' }
    )
  } catch {
    return
  }
  actionLoading.value = true
  try {
    const { data } = await drawLottery(semesterId.value)
    if (!data.wishCount) {
      // 零志愿不再报错：后端已生成空批次，公布后本轮即收尾
      ElMessage.warning('本轮没有有效志愿，已生成空批次，直接公布即可结束本轮')
    } else {
      ElMessage.success(
        `抽签完成：中签 ${data.hitCount} 条，学生满足率 ${data.satisfyRate}%，请核对后公布`
      )
    }
    await loadAll()
  } finally {
    actionLoading.value = false
  }
}

function handlePublish() {
  return runPhaseAction(
    ['公布后学生即可查看结果，R1 将同时开放退选窗口，确定公布？', '公布结果', { type: 'warning' }],
    () => publishLottery(semesterId.value),
    '结果已公布'
  )
}

async function handleRevert() {
  if (actionLoading.value) return
  let reason
  try {
    const { value } = await ElMessageBox.prompt(
      '回滚会作废本轮抽签结果并撤销已写入的选课记录。请填写回滚原因，原因将写入批次留档，供审计追溯。',
      '回滚本轮结果',
      {
        type: 'error',
        confirmButtonText: '确认回滚',
        inputType: 'textarea',
        inputPlaceholder: '例如：排课数据导入错误，需修正后重跑',
        inputValidator: (val) => (val && val.trim().length >= 2) || '请填写至少 2 个字符的原因'
      }
    )
    reason = value.trim()
  } catch {
    // 用户取消：保持原状态
    return
  }
  actionLoading.value = true
  try {
    await revertLottery(semesterId.value, reason)
    ElMessage.success('已回滚，可修正数据后重新抽签')
    await loadAll()
  } finally {
    actionLoading.value = false
  }
}

function handleClose() {
  // 明确告诉管理员结束后会停在哪一轮：R1 后结束不会再有 R2，
  // 否则事后看到步骤条只剩 R1 会以为流程漏跑了
  const stoppedAtR1 = phase.value.startsWith('R1')
  const tip = stoppedAtR1
    ? '结束后不再开启 R2：步骤条会停在「R1 公布」，R2 三个节点保持未开始。'
    : '结束后两轮流程全部完成：'
  return runPhaseAction(
    [`${tip}学生将无法再填报或退选，学期状态会置为「已结束」。确定结束？`,
      '结束本轮选课', { type: 'warning', confirmButtonText: '确认结束' }],
    () => closeLottery(semesterId.value),
    '本轮选课已结束'
  )
}

async function showReport(row) {
  const { data } = await getLotteryReport(row.id)
  report.value = data
  reportVisible.value = true
}

/** 下载抽签输入快照：审计复算时与 seed 一起交给第三方 */
async function downloadSnapshot(batchId) {
  const response = await getLotterySnapshot(batchId)
  downloadBlob(response, `lottery-batch-${batchId}-snapshot.json`)
}

function formatSize(bytes) {
  if (bytes == null) return ''
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

/** 填报时间不能选到过去：今天之前的日期直接禁用，今天内的时刻由提交校验兜底 */
function disablePastDate(date) {
  const today = new Date()
  today.setHours(0, 0, 0, 0)
  return date.getTime() < today.getTime()
}

function toIso(date) {
  const d = new Date(date)
  const pad = (n) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`
}

/** 操作人展示：自动推进链路落库为 system，界面上应显示「系统」 */
function operatorText(name) {
  if (!name) return '—'
  return String(name).toLowerCase() === 'system' ? '系统' : name
}

</script>

<style scoped>
.phase-card {
  margin-bottom: 16px;
  /* 内容高于视口时保持自身高度，让页面滚动，而不是被压缩裁切 */
  flex-shrink: 0;
}

.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.card-header__left {
  display: flex;
  align-items: center;
  gap: 12px;
}

.card-header__hint {
  font-size: 12px;
  color: #909399;
}

.card-header__extra {
  display: flex;
  align-items: center;
  gap: 16px;
  font-weight: 400;
}

/* 报告抽屉标题栏：快照状态 / 口径说明的悬浮提示入口 */
.report-header {
  display: flex;
  align-items: center;
  gap: 12px;
}

.report-header__title {
  font-size: 16px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}

.report-header__tips {
  display: flex;
  align-items: center;
  gap: 10px;
}

.report-tip {
  font-size: 16px;
  color: var(--el-text-color-secondary);
  cursor: help;

  &:hover {
    color: var(--el-color-primary);
  }
}

.report-tip--warning {
  color: var(--el-color-warning);

  &:hover {
    color: var(--el-color-warning);
    filter: brightness(1.15);
  }
}

.report-tip__panel {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 12px;
}

.report-tip__row {
  display: flex;
  align-items: center;
  gap: 8px;
  color: var(--el-text-color-secondary);
}

.report-tip__hash {
  overflow: hidden;
  font-family: Consolas, Monaco, monospace;
  color: var(--el-text-color-secondary);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.phase-steps {
  margin: 8px 0 16px;
}

.readonly-alert {
  margin-bottom: 16px;
}

.phase-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 14px;
  font-size: 12px;
  color: #606266;
}

.phase-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin-top: 16px;
  padding-top: 14px;
  border-top: 1px dashed #ebeef5;
}

.phase-actions__hint {
  font-size: 12px;
  color: #909399;
}

/* 「操作说明」悬浮提示入口 */
.op-tip {
  font-size: 16px;
  color: var(--el-text-color-secondary);
  cursor: help;
  vertical-align: middle;

  &:hover {
    color: var(--el-color-primary);
  }
}

.batch-card {
  margin-top: 16px;
}

/* 批次卡片含表格，需压过全局「含表格卡片自动 flex:1」的规则，保持内容高度并让页面滚动 */
.page-container > .el-card.batch-card {
  flex: 0 0 auto;
}

.seed-text {
  display: inline-block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
  color: #606266;
}

.report-desc {
  margin-bottom: 12px;
}

.report-alert {
  margin-bottom: 12px;
}
</style>
