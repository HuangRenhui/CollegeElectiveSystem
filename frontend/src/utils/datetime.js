/**
 * 后端时间字符串解析与展示。
 *
 * <p>后端统一返回 {@code yyyy-MM-dd HH:mm:ss}（无时区、GMT+8）。
 * 直接用 {@code new Date('2026-11-04 10:00:00')} 在 Safari / iOS WebView 上
 * 会被判为非法日期（返回 Invalid Date），必须把 "-" 换成 "/" 才能稳定解析。
 * 所有页面统一走这里，避免各写一份解析逻辑。</p>
 */

/**
 * 解析后端时间值，失败返回 null。
 *
 * @param {string|number|Date|null|undefined} value 时间值
 * @returns {Date|null}
 */
export function parseServerTime(value) {
  if (!value) return null
  if (value instanceof Date) return Number.isNaN(value.getTime()) ? null : value
  if (typeof value === 'number') {
    const fromNumber = new Date(value)
    return Number.isNaN(fromNumber.getTime()) ? null : fromNumber
  }
  const normalized = String(value).trim().replace(/-/g, '/').replace('T', ' ')
  const date = new Date(normalized)
  return Number.isNaN(date.getTime()) ? null : date
}

function pad(value) {
  return String(value).padStart(2, '0')
}

/**
 * 格式化为 "M月D日 HH:mm"，用于填报窗口、发布时刻等短展示。
 *
 * @param {string|number|Date|null|undefined} value 时间值
 * @param {string} fallback 解析失败时的占位符；空值返回空串
 */
export function formatMoment(value, fallback = '') {
  if (!value) return ''
  const date = parseServerTime(value)
  if (!date) return fallback
  return `${date.getMonth() + 1}月${date.getDate()}日 ${pad(date.getHours())}:${pad(date.getMinutes())}`
}

/**
 * 格式化为 "YYYY-MM-DD HH:mm"，用于管理端需要完整年份的场景。
 */
export function formatDateTime(value, fallback = '—') {
  if (!value) return fallback
  const date = parseServerTime(value)
  if (!date) return fallback
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} `
    + `${pad(date.getHours())}:${pad(date.getMinutes())}`
}
