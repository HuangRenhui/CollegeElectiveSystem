package com.college.elective.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.college.elective.common.PageResult;
import com.college.elective.entity.Notice;

import java.util.List;

/**
 * 公告服务。
 */
public interface NoticeService extends IService<Notice> {

    /**
     * 分页查询公告（管理端）。
     */
    PageResult<Notice> pageNotices(Long pageNum, Long pageSize, String keyword,
                                   String noticeType, Integer status);

    /**
     * 查询当前用户可见的公告列表（含置顶优先排序）。
     */
    List<Notice> listVisibleNotices(String role, Integer limit);

    /**
     * 查看公告详情并累加浏览量。
     */
    Notice getNoticeDetail(Long id);

    /**
     * 发布/保存公告。
     */
    void saveNotice(Notice notice);

    /**
     * 变更公告状态：0-草稿 1-已发布 2-已下架。
     */
    void updateStatus(Long id, Integer status);

    /**
     * 置顶 / 取消置顶。
     *
     * <p>约束：<b>同一角色可见的置顶公告最多 1 条</b>。可见范围按 target_role 计算：
     * {@code ALL} 对所有人可见，{@code STUDENT} / {@code TEACHER} 只对对应角色可见。
     * 因此置顶一条 ALL 公告会取消全部置顶；置顶 STUDENT（或 TEACHER）公告只会取消
     * ALL 与同角色的置顶，另一角色的专属置顶保留。</p>
     *
     * @param id      公告ID
     * @param topFlag 1-置顶 0-取消置顶
     */
    void updateTopFlag(Long id, Integer topFlag);

    /**
     * 删除公告。
     */
    void deleteNotice(Long id);
}
