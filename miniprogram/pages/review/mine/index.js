const app = getApp()
const reviewApi = require('../../../api/review')
const commonApi = require('../../../api/common')
const dict = require('../../../utils/dict')
const reviewWindow = require('../../../utils/reviewWindow')

Page({
  data: {
    loading: true,
    list: []
  },

  onShow() {
    if (!app.isLoggedIn()) return
    this.loadList()
  },

  onPullDownRefresh() {
    this.loadList().finally(() => wx.stopPullDownRefresh())
  },

  async loadList() {
    this.setData({ loading: true })
    try {
      const [semesters, list] = await Promise.all([
        commonApi.listSemesterOptions().catch(() => []),
        reviewApi.listMyReviews()
      ])
      // 附加展示字段：综合评分、是否可修改（提交后不可撤回）
      const formatted = (list || []).map((item) => {
        const locked = item.status === 3
        const open = reviewWindow.isReviewOpenByName(semesters || [], item.semesterName)
        return {
          ...item,
          averageScore: dict.averageScore(item),
          canEdit: !locked && open,
          lockedTip: locked ? '该评价已被管理员隐藏，无法修改' : '当前不在评价开放时间内'
        }
      })
      this.setData({ list: formatted })
    } catch (err) {
      this.setData({ list: [] })
    } finally {
      this.setData({ loading: false })
    }
  },

  /** 修改评价：已隐藏或不在评价开放时间内均不可进入 */
  goEdit(e) {
    const { courseId, courseName, canEdit, lockedTip } = e.currentTarget.dataset
    if (!canEdit) {
      wx.showToast({ title: lockedTip, icon: 'none' })
      return
    }
    wx.navigateTo({
      url: `/pages/review/form/index?courseId=${courseId}&courseName=${encodeURIComponent(courseName || '')}`
    })
  },

  goPending() {
    wx.reLaunch({ url: '/pages/review/list/index' })
  }
})
