import { h } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'

/**
 * 批量操作统一提示。
 *
 * <p>后端批量接口不做整体回滚，返回「成功数 + 失败明细」。全成功时一条
 * ElMessage 即可；有失败时必须把原因逐条摊开，否则管理员只看到「失败 3 条」
 * 却不知道是哪些、为什么。</p>
 *
 * <p>用 VNode 而不是 `dangerouslyUseHTMLString` 拼字符串：失败原因里会带
 * 课程名/学号等用户可控文本，走 HTML 会有注入风险。</p>
 */
export function notifyBatchResult(result, fallback = '批量操作完成') {
  if (!result) {
    ElMessage.success(fallback)
    return
  }
  const success = result.success || 0
  const failed = result.failed || 0
  const failures = result.failures || []

  if (!failed) {
    ElMessage.success(`操作成功 ${success} 项`)
    return
  }

  const shown = failures.slice(0, 20)
  const children = [
    h('p', `成功 ${success} 项，失败 ${failed} 项`),
    h('ul', { style: 'padding-left: 18px; margin: 8px 0 0' },
      shown.map((item) => h('li', { style: 'line-height: 1.8' },
        `${item.label || item.id}：${item.reason}`))),
    failures.length > shown.length
      ? h('p', { style: 'margin-top: 8px; color: #909399' }, `仅显示前 ${shown.length} 条`)
      : null
  ]

  ElMessageBox.alert(h('div', children), '部分操作未成功', { type: 'warning' })
}

/** 批量操作前的统一确认框 */
export function confirmBatch(message, title = '批量操作确认') {
  return ElMessageBox.confirm(message, title, {
    type: 'warning',
    confirmButtonText: '确定执行'
  })
}
