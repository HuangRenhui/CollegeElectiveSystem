import axios from 'axios'
import { ElMessage, ElMessageBox } from 'element-plus'
import NProgress from 'nprogress'
import 'nprogress/nprogress.css'
import router from '@/router'
import { useUserStore } from '@/store/modules/user'
import { calibrate } from '@/utils/serverTime'

NProgress.configure({ showSpinner: false, minimum: 0.15 })

/**
 * 不在这里写死 Content-Type：
 * axios 会按 body 类型自动设置（对象 → application/json；FormData → 留给浏览器补
 * multipart boundary）。一旦全局写死 application/json，Excel 上传会被后端拒成
 * 「Current request is not a multipart request」。
 */
const service = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 20000
})

/** 是否已弹出登录失效提示，避免并发请求重复弹窗 */
let isReloginPrompted = false

// ------------------------------ 请求拦截 ------------------------------
service.interceptors.request.use(
  (config) => {
    NProgress.start()
    // 记录发起时刻，与响应到达时刻共同用于估算单程网络耗时
    config.__sentAt = Date.now()
    const userStore = useUserStore()
    if (userStore.token) {
      config.headers.Authorization = `Bearer ${userStore.token}`
    }
    return config
  },
  (error) => {
    NProgress.done()
    return Promise.reject(error)
  }
)

// ------------------------------ 响应拦截 ------------------------------
service.interceptors.response.use(
  (response) => {
    NProgress.done()
    const { data } = response

    // 二进制流（文件下载）直接返回
    if (response.config.responseType === 'blob') {
      return response
    }

    if (!data || typeof data !== 'object') {
      return data
    }

    // 用每次响应回传的时间戳校正本地时钟偏差。
    // 放在成功判断之前：错误响应同样携带 serverTime，登录失败等场景也能校准。
    if (typeof data.serverTime === 'number') {
      calibrate(data.serverTime, response.config.__sentAt, Date.now())
    }

    if (data.code === 200) {
      return data
    }

    // 未登录 / 登录过期
    if (data.code === 401 || data.code === 2003) {
      handleUnauthorized(data.message)
      return Promise.reject(new Error(data.message || '登录状态已失效'))
    }

    // silent：调用方主动探测型请求（如判断当前学期是否启用抽签），
    // 失败属于预期结果，不应给用户弹提示
    if (!response.config.silent) {
      ElMessage.error(data.message || '请求失败')
    }
    return Promise.reject(new Error(data.message || '请求失败'))
  },
  (error) => {
    NProgress.done()
    const silent = error.config?.silent
    const status = error.response?.status
    // 后端已按语义返回真实 HTTP 状态码，响应体里带有可读的业务提示，
    // 优先透传该提示，避免把所有 4xx 都显示成「网络异常」
    const serverMessage = error.response?.data?.message

    if (status === 401) {
      handleUnauthorized(serverMessage)
      return Promise.reject(error)
    }
    if (status === 403) {
      if (!silent) ElMessage.error(serverMessage || '没有操作权限，请联系管理员')
      return Promise.reject(error)
    }
    if (status === 404) {
      if (!silent) ElMessage.error(serverMessage || '请求的接口不存在')
      return Promise.reject(error)
    }
    if (status === 429) {
      if (!silent) ElMessage.error(serverMessage || '操作过于频繁，请稍后再试')
      return Promise.reject(error)
    }
    if (status >= 500) {
      if (!silent) ElMessage.error(serverMessage || '服务器内部错误，请联系管理员')
      return Promise.reject(error)
    }
    if (serverMessage) {
      if (!silent) ElMessage.error(serverMessage)
      return Promise.reject(error)
    }

    const message = error.code === 'ECONNABORTED'
      ? '请求超时，请稍后重试'
      : error.message || '网络异常，请检查网络连接'
    if (!silent) ElMessage.error(message)
    return Promise.reject(error)
  }
)

/** 上次弹出登录失效提示的时刻，用于「取消」后的静默窗口 */
let lastReloginPromptAt = 0
/** 取消提示后的静默时长：期间不再重复弹窗，避免并发请求刷屏 */
const RELOGIN_SILENT_MS = 5000

/**
 * 统一处理登录失效：提示后跳转登录页。
 *
 * <p>「取消」不再等同于「确认」：用户可能正在填写表单，
 * 误点取消就被强制登出并丢失页面，体验与预期都不对。
 * 取消时保留登录态、留在当前页，仅进入短暂静默窗口。</p>
 */
function handleUnauthorized(message) {
  if (isReloginPrompted || Date.now() - lastReloginPromptAt < RELOGIN_SILENT_MS) {
    return
  }
  isReloginPrompted = true
  ElMessageBox.confirm(message || '登录状态已失效，请重新登录', '提示', {
    confirmButtonText: '重新登录',
    cancelButtonText: '取消',
    type: 'warning'
  })
    .then(() => {
      const userStore = useUserStore()
      userStore.resetState()
      redirectToLogin()
    })
    .catch(() => {
      // 用户选择稍后处理：不清登录态、不跳转
      lastReloginPromptAt = Date.now()
    })
    .finally(() => {
      isReloginPrompted = false
    })
}

/**
 * 跳转登录页。
 *
 * <p>这里必须整页跳转，不能只在 SPA 内 router.replace：401 往往发生在别的
 * 导航还没结束的时候，两次导航互相取消后会出现「地址栏已经是 /login、
 * router.currentRoute 也是 /login，但页面仍渲染旧 Layout」的僵死状态。
 * 整页跳转虽然多一次加载，但能保证路由、应用状态与渲染三者一致。</p>
 */
function redirectToLogin() {
  const current = router.currentRoute.value
  // 守卫失败时可能已经把地址改成 /login，此时沿用其中的 redirect，
  // 避免再包一层变成 /login?redirect=/login?redirect=...
  const redirectFrom = current.path === '/login'
    ? (typeof current.query.redirect === 'string' ? current.query.redirect : '')
    : current.fullPath
  const query = redirectFrom ? `?redirect=${encodeURIComponent(redirectFrom)}` : ''
  window.location.replace(`/login${query}`)
}

export default service
