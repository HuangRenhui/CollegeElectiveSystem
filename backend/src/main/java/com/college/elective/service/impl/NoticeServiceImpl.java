package com.college.elective.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.college.elective.common.BusinessException;
import com.college.elective.common.Constants;
import com.college.elective.common.PageResult;
import com.college.elective.common.RedisKeys;
import com.college.elective.common.ResultCode;
import com.college.elective.entity.Notice;
import com.college.elective.mapper.NoticeMapper;
import com.college.elective.security.LoginUser;
import com.college.elective.security.SecurityUtils;
import com.college.elective.service.NoticeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 公告服务实现。
 *
 * <p><b>置顶口径</b>：同一角色可见的置顶公告最多 1 条。{@code ALL} 与
 * {@code STUDENT} / {@code TEACHER} 的可见集合相交，因此「ALL 置顶」与
 * 「角色专属置顶」互斥；学生置顶与教师置顶可以并存（各自只看到一条）。
 * 置顶入口（独立接口、保存、重新发布）统一走 {@link #clearConflictingTop}，
 * 并用 {@link RedisKeys#NOTICE_TOP_LOCK} 串行化，避免并发下留下两条可见置顶。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NoticeServiceImpl extends ServiceImpl<NoticeMapper, Notice> implements NoticeService {

    /** 置顶标记 */
    private static final int TOP_ON = 1;
    /** 目标角色：全体可见 */
    private static final String TARGET_ALL = "ALL";
    /** 目标角色：学生 / 教师 */
    private static final String TARGET_STUDENT = "STUDENT";
    private static final String TARGET_TEACHER = "TEACHER";
    /** 公告类型：选课。选课安排面向学生，教师端不展示 */
    private static final String NOTICE_TYPE_SELECTION = "SELECTION";
    /** 置顶锁 TTL：正常一次置顶在毫秒级完成，5 秒足够覆盖事务提交，异常时也能自愈 */
    private static final long TOP_LOCK_SECONDS = 5L;

    private final StringRedisTemplate stringRedisTemplate;
    private final DefaultRedisScript<Long> releaseLockScript;

    /**
     * 分页查询公告（管理端）。
     *
     * <p>排序为「置顶优先 → 发布时间倒序 → ID 倒序」：前两级决定业务顺序，
     * 最后一级 ID 用于消除同一时刻发布的多条公告在分页时的顺序抖动。</p>
     *
     * @param pageNum    页码，非正数由分页插件归一化
     * @param pageSize   每页条数，上限 {@code Pages.MAX_SIZE}
     * @param keyword    标题模糊匹配，为空不过滤
     * @param noticeType 公告类型精确匹配，为空不过滤
     * @param status     状态（0 草稿 / 1 已发布），为空不过滤
     */
    @Override
    public PageResult<Notice> pageNotices(Long pageNum, Long pageSize, String keyword,
                                          String noticeType, Integer status) {
        IPage<Notice> page = page(new Page<>(pageNum, pageSize), Wrappers.<Notice>lambdaQuery()
                .like(StrUtil.isNotBlank(keyword), Notice::getTitle, keyword)
                .eq(StrUtil.isNotBlank(noticeType), Notice::getNoticeType, noticeType)
                .eq(status != null, Notice::getStatus, status)
                .orderByDesc(Notice::getTopFlag)
                .orderByDesc(Notice::getPublishTime)
                .orderByDesc(Notice::getId));
        return PageResult.of(page);
    }

    /**
     * 查询当前角色可见的已发布公告（首页/公示栏用）。
     *
     * <p>可见范围 = {@code target_role='ALL'} 或 {@code target_role=当前角色}，
     * 且 {@code status=1}（已发布）。</p>
     *
     * <p><b>结果条数必须夹紧</b>：{@code limit} 由前端传入，若不限制，
     * 一个 {@code limit=9999} 就能把公告表整张拉回，因此这里独立于分页插件
     * 做一次 {@code min(limit, 50)}。</p>
     *
     * @param role  当前角色（STUDENT / TEACHER），为空时只返回 ALL
     * @param limit 期望条数，为空或非正数时取 10，最大 50
     * @return 可见公告列表
     */
    @Override
    public List<Notice> listVisibleNotices(String role, Integer limit) {
        int size = limit == null || limit <= 0 ? 10 : Math.min(limit, 50);
        return list(Wrappers.<Notice>lambdaQuery()
                .eq(Notice::getStatus, 1)
                // 注意：必须用 .and(w -> ...) 包裹，生成 (target_role = 'ALL' OR target_role = ?)
                // 若去掉这层包裹，SQL 会变成 status = 1 AND ... OR ...，
                // 因 AND 优先级高于 OR，草稿公告（status = 0）会被一并查出，造成越权泄露。
                .and(w -> w.eq(Notice::getTargetRole, "ALL")
                        .or().eq(StrUtil.isNotBlank(role), Notice::getTargetRole, role))
                // 选课类公告只面向学生：历史数据里若存在 targetRole=ALL 的选课公告，
                // 也不能出现在教师端（教师端筛选也不再提供该类型）
                .ne(TARGET_TEACHER.equals(role), Notice::getNoticeType, NOTICE_TYPE_SELECTION)
                .orderByDesc(Notice::getTopFlag)
                .orderByDesc(Notice::getPublishTime)
                .last("LIMIT " + size));
    }

    /**
     * 查询公告详情，并把浏览量 +1。
     *
     * <p>「未发布」与「无权查看」都返回同一个 {@code 公告不存在}：
     * 若分别提示，等于告诉无权限的人「这里有一条你看不到的公告」，
     * 草稿标题可能由此泄露。</p>
     *
     * <p>浏览量用 {@code increaseViewCount} 走 SQL 原子自增，而不是
     * 「读出来 +1 再写回」：并发访问时后者会丢更新。</p>
     *
     * @param id 公告ID
     * @return 公告详情（浏览量为自增后的值）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Notice getNoticeDetail(Long id) {
        Notice notice = getById(id);
        BusinessException.throwIf(notice == null, ResultCode.DATA_NOT_FOUND, "公告不存在");
        LoginUser viewer = SecurityUtils.getLoginUser();
        boolean published = Integer.valueOf(1).equals(notice.getStatus());
        String target = StrUtil.blankToDefault(notice.getTargetRole(), "ALL");
        boolean visible = ("ALL".equals(target) || Objects.equals(target, viewer.getRole()))
            // 与列表口径一致：选课类公告教师不可见（含历史 targetRole=ALL 的数据）
            && !(TARGET_TEACHER.equals(viewer.getRole())
                 && NOTICE_TYPE_SELECTION.equals(notice.getNoticeType()));
        BusinessException.throwIf(!published || !visible, ResultCode.DATA_NOT_FOUND, "公告不存在");
        baseMapper.increaseViewCount(id);
        notice.setViewCount((notice.getViewCount() == null ? 0 : notice.getViewCount()) + 1);
        return notice;
    }

    /**
     * 新增或修改公告。
     *
     * <p>发布人信息一律以当前登录用户覆盖，<b>不采用前端传入值</b>，
     * 避免伪造发布人。类型与目标角色为空时给默认值，草稿的置顶同样受
     * 「同范围只留一条」约束——否则从编辑弹窗勾选置顶即可绕过独立置顶接口的限制。</p>
     *
     * <p>新增时若已发布但未指定发布时间，自动补当前时间；
     * 修改时不改动 {@code viewCount}，浏览量只由访问行为驱动。</p>
     *
     * @param notice 公告实体，{@code id} 为空表示新增
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveNotice(Notice notice) {
        BusinessException.throwIf(StrUtil.isBlank(notice.getTitle()), ResultCode.PARAM_ERROR, "公告标题不能为空");
        BusinessException.throwIf(StrUtil.isBlank(notice.getContent()), ResultCode.PARAM_ERROR, "公告内容不能为空");

        LoginUser loginUser = SecurityUtils.getLoginUser();
        notice.setPublisherId(loginUser.getUserId());
        notice.setPublisher(loginUser.getRealName());
        notice.setNoticeType(StrUtil.blankToDefault(notice.getNoticeType(), "SYSTEM"));
        notice.setTargetRole(resolveTargetRole(notice.getNoticeType(), notice.getTargetRole()));
        notice.setTopFlag(notice.getTopFlag() == null ? 0 : notice.getTopFlag());

        // 表单里也能直接勾选置顶，必须与独立置顶接口走同一套「同范围只留一条」规则，
        // 否则从编辑弹窗就能绕过约束
        if (Integer.valueOf(TOP_ON).equals(notice.getTopFlag())) {
            withTopLock(() -> clearConflictingTop(notice.getTargetRole(), notice.getId()));
        }

        if (notice.getId() == null) {
            notice.setViewCount(0);
            if (notice.getStatus() == null) {
                notice.setStatus(1);
            }
            if (Integer.valueOf(1).equals(notice.getStatus()) && notice.getPublishTime() == null) {
                notice.setPublishTime(LocalDateTime.now());
            }
            save(notice);
        } else {
            updateById(notice);
        }
    }

    /**
     * 变更公告状态（发布 / 撤回草稿）。
     *
     * <p>转为已发布时刷新发布时间，并对「草稿期间已置顶」的公告做一次让位检查：
     * 草稿阶段不参与可见性，重新发布时可能与其它同范围置顶同时生效，
     * 导致学生/教师看到两条置顶。</p>
     *
     * <p>仅更新 {@code status} 与 {@code publishTime} 两个字段，
     * 用最小更新对象而非整实体回写，避免覆盖其它并发修改的字段。</p>
     *
     * @param id     公告ID
     * @param status 目标状态（0 草稿 / 1 已发布）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, Integer status) {
        Notice notice = getById(id);
        BusinessException.throwIf(notice == null, ResultCode.DATA_NOT_FOUND, "公告不存在");

        Notice update = new Notice();
        update.setId(id);
        update.setStatus(status);
        if (Integer.valueOf(1).equals(status)) {
            update.setPublishTime(LocalDateTime.now());
            // 先按类型收敛可见范围再清置顶：草稿可能建于「选课仅发学生」规则之前，
            // 发布时兜底改为仅学生可见，避免教师端收到选课公告
            String effectiveTarget = resolveTargetRole(notice.getNoticeType(), notice.getTargetRole());
            if (!effectiveTarget.equals(StrUtil.blankToDefault(notice.getTargetRole(), TARGET_ALL))) {
                update.setTargetRole(effectiveTarget);
            }
            // 草稿期间置顶的公告，重新发布时可能与已生效的同范围置顶冲突：
            // 发布前先让位，保证学生/教师永远只看到一条置顶
            if (Integer.valueOf(TOP_ON).equals(notice.getTopFlag())) {
                withTopLock(() -> clearConflictingTop(effectiveTarget, id));
            }
        }
        updateById(update);
        log.info("公告状态变更: id={}, status={}", id, status);
    }

    /**
     * 删除公告（逻辑删除）。
     *
     * <p>先查出实体再删，一是为了 {@code 不存在} 时给出明确提示，
     * 二是为了在日志中留下标题，便于审计追溯删了什么。</p>
     *
     * @param id 公告ID
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteNotice(Long id) {
        Notice notice = getById(id);
        BusinessException.throwIf(notice == null, ResultCode.DATA_NOT_FOUND, "公告不存在");
        removeById(id);
        log.info("删除公告: {}", notice.getTitle());
    }

    /**
     * 设置/取消置顶。
     *
     * <p>置顶时先在同一把分布式锁内清掉「可见范围相交」的其它置顶，再落库；
     * 取消置顶无需清场，直接更新即可。</p>
     *
     * <p>可见范围取的是数据库中的 {@code target_role} 而非前端传值：
     * 前端若传了与库中不一致的角色，会让清场范围算错，留下两条可见置顶。</p>
     *
     * @param id      公告ID
     * @param topFlag 1 置顶 / 0 取消置顶
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateTopFlag(Long id, Integer topFlag) {
        Notice notice = getById(id);
        BusinessException.throwIf(notice == null, ResultCode.DATA_NOT_FOUND, "公告不存在");

        boolean top = Integer.valueOf(TOP_ON).equals(topFlag);
        if (top) {
            withTopLock(() -> clearConflictingTop(notice.getTargetRole(), id));
        }

        Notice update = new Notice();
        update.setId(id);
        update.setTopFlag(top ? 1 : 0);
        updateById(update);
        log.info("公告置顶变更: id={}, topFlag={}, targetRole={}",
            id, top ? 1 : 0, notice.getTargetRole());
    }

    /**
     * 取消与新置顶「可见范围相交」的其它置顶。
     *
     * <p>{@code ALL} 与任何角色都相交，因此置顶 ALL 时清掉全部置顶；
     * 置顶 {@code STUDENT} / {@code TEACHER} 时只清 {@code ALL} 与同角色，
     * 另一角色的专属置顶保留（学生与教师各自仍只看到一条）。
     * {@code keepId} 为空表示新增公告，此时无需排除自身。</p>
     */
    private void clearConflictingTop(String targetRole, Long keepId) {
        String target = normalizeTarget(targetRole);
        LambdaUpdateWrapper<Notice> wrapper = Wrappers.<Notice>lambdaUpdate()
            .set(Notice::getTopFlag, 0)
            .eq(Notice::getTopFlag, TOP_ON);
        if (keepId != null) {
            wrapper.ne(Notice::getId, keepId);
        }
        if (!TARGET_ALL.equals(target)) {
            wrapper.and(w -> w.eq(Notice::getTargetRole, TARGET_ALL)
                .or().eq(Notice::getTargetRole, target));
        }
        update(wrapper);
    }

    /**
     * 收敛公告的可见范围。
     *
     * <p>「选课」类公告统一为仅学生可见：类型与目标角色本是两个独立字段，
     * 但选课安排对教师没有业务含义，教师端也不再提供该类型筛选。
     * 保存、发布都走这里，避免只改前端表单而被接口绕过。</p>
     */
    private String resolveTargetRole(String noticeType, String targetRole) {
        if (NOTICE_TYPE_SELECTION.equals(noticeType)) {
            return TARGET_STUDENT;
        }
        return StrUtil.blankToDefault(targetRole, TARGET_ALL);
    }

    /**
     * 未识别的目标角色按 {@code ALL} 处理：宁可多清掉几条置顶，
     * 也不能留下「同一角色看到两条置顶」的漏洞。
     */
    private String normalizeTarget(String targetRole) {
        return TARGET_STUDENT.equals(targetRole) || TARGET_TEACHER.equals(targetRole)
            ? targetRole : TARGET_ALL;
    }

    /**
     * 在公告置顶锁内执行动作。
     *
     * <p>锁在事务完成后才释放（{@link TransactionSynchronization#afterCompletion}）：
     * 若在方法内直接释放，会出现「锁已释放、事务尚未提交」的窗口——另一个管理员
     * 读不到未提交数据，于是两边各自置顶成功，最终留下两条可见置顶。</p>
     */
    private void withTopLock(Runnable action) {
        String lockKey = RedisKeys.NOTICE_TOP_LOCK;
        String token = UUID.randomUUID().toString();
        Boolean locked = stringRedisTemplate.opsForValue()
            .setIfAbsent(lockKey, token, Duration.ofSeconds(TOP_LOCK_SECONDS));
        BusinessException.throwIf(!Boolean.TRUE.equals(locked), ResultCode.SYSTEM_BUSY,
            "其它管理员正在调整公告置顶，请稍后重试");

        try {
            action.run();
        } catch (RuntimeException ex) {
            releaseTopLock(lockKey, token);
            throw ex;
        }

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    releaseTopLock(lockKey, token);
                }
            });
        } else {
            releaseTopLock(lockKey, token);
        }
    }

    /** 按令牌释放，避免锁过期后被其它实例重新获取时误删别人的锁 */
    private void releaseTopLock(String lockKey, String token) {
        try {
            stringRedisTemplate.execute(releaseLockScript, List.of(lockKey), token);
        } catch (Exception ex) {
            log.warn("[公告] 释放置顶锁失败，等待 TTL 自动过期 lockKey={}", lockKey, ex);
        }
    }
}
