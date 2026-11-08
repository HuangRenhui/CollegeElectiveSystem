package com.college.elective.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.college.elective.common.BusinessException;
import com.college.elective.common.PageResult;
import com.college.elective.common.ResultCode;
import com.college.elective.entity.MessageNotice;
import com.college.elective.mapper.MessageNoticeMapper;
import com.college.elective.security.SecurityUtils;
import com.college.elective.service.MessageNoticeService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 站内信服务实现。
 *
 * <p><b>取当前用户统一用 {@link SecurityUtils#getUserId()}</b>：
 * 它内部已调用 {@code getLoginUser()} 并在未登录时抛 {@code UNAUTHORIZED}，
 * 无需自行判空。{@code LoginUser.userId} 指向 {@code sys_user.id}，
 * 正好是站内信 {@code receiver_id} 的口径（注意不是 {@code student.id}）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageNoticeServiceImpl extends ServiceImpl<MessageNoticeMapper, MessageNotice>
        implements MessageNoticeService {

    /** 已读 */
    private static final int READ = 1;

    /**
     * 给单个接收人发送一条站内信。
     *
     * <p>{@code receiverId} 是 {@code sys_user.id}，不是 {@code student.id}——
     * 这两张表的 ID 会在不同时间点错开，混用会发给错误的人。</p>
     *
     * <p>{@code bizId}/{@code bizType} 用于把消息关联回业务对象
     * （如成绩发布关联课程、审核结果关联申请单），前端据此跳转。</p>
     *
     * @param receiverId 接收人用户ID，不可为空
     * @param msgType    消息类型，决定前端图标与分类筛选
     * @param title      标题
     * @param content    正文
     * @param bizId      关联业务ID，可为空
     * @param bizType    关联业务类型，可为空
     */
    @Override
    public void send(Long receiverId, String msgType, String title, String content,
                     Long bizId, String bizType) {
        BusinessException.throwIf(receiverId == null, ResultCode.PARAM_ERROR, "接收人不能为空");
        save(build(receiverId, msgType, title, content, bizId, bizType));
        log.debug("[站内信] 发送 receiverId={}, msgType={}, title={}", receiverId, msgType, title);
    }

    /**
     * 批量发送同一条站内信给多个接收人。
     *
     * <p>空列表直接返回而不报错：调用方（如成绩发布、批量审核）在「没有需要通知的人」
     * 时属于正常场景，不应因此让主流程失败。</p>
     *
     * <p>用 {@code saveBatch} 而不是循环 {@code save}：单条插入的往返次数与接收人数成正比，
     * 一个教学班几百人时差异明显。MyBatis-Plus 默认每批 1000 条。</p>
     *
     * @param receiverIds 接收人用户ID列表，为 {@code null} 或空时不做任何事
     * @param msgType     消息类型
     * @param title       标题
     * @param content     正文
     * @param bizId       关联业务ID
     * @param bizType     关联业务类型
     */
    @Override
    public void sendBatch(List<Long> receiverIds, String msgType, String title, String content,
                          Long bizId, String bizType) {
        if (receiverIds == null || receiverIds.isEmpty()) {
            return;
        }
        List<MessageNotice> list = receiverIds.stream()
            .map(id -> build(id, msgType, title, content, bizId, bizType))
            .toList();
        // MyBatis-Plus 的 saveBatch 默认一批 1000 条，成绩发布场景通常远小于此
        saveBatch(list);
        log.debug("[站内信] 批量发送 {} 条, msgType={}, title={}", list.size(), msgType, title);
    }

    /**
     * 分页查询「我」的站内信。
     *
     * <p>接收人由 {@link SecurityUtils#getUserId()} 从令牌解析，<b>不接受前端传入</b>，
     * 否则改一个参数就能查看他人站内信。</p>
     *
     * @param pageNum  页码，为空时取 1
     * @param pageSize 每页条数，为空时取 10，上限由分页插件收敛
     * @param readFlag 已读状态筛选（0 未读 / 1 已读），为空则不过滤
     */
    @Override
    public PageResult<MessageNotice> pageMyMessages(Long pageNum, Long pageSize, Integer readFlag) {
        Long userId = SecurityUtils.getUserId();

        Page<MessageNotice> page = new Page<>(pageNum == null ? 1 : pageNum, pageSize == null ? 10 : pageSize);
        LambdaQueryWrapper<MessageNotice> wrapper = new LambdaQueryWrapper<MessageNotice>()
            .eq(MessageNotice::getReceiverId, userId)
            .eq(readFlag != null, MessageNotice::getReadFlag, readFlag)
            .orderByDesc(MessageNotice::getCreateTime);
        page(page, wrapper);
        return PageResult.of(page);
    }

    /**
     * 统计「我」的未读站内信数量，用于顶部红点。
     *
     * <p>只做 {@code count} 不查列表：该接口会被前端频繁轮询，
     * 返回整页数据既浪费带宽也浪费内存。</p>
     *
     * @return 未读条数
     */
    @Override
    public long countMyUnread() {
        return count(new LambdaQueryWrapper<MessageNotice>()
            .eq(MessageNotice::getReceiverId, SecurityUtils.getUserId())
            .eq(MessageNotice::getReadFlag, 0));
    }

    /**
     * 把一条站内信标记为已读。
     *
     * <p>两道校验：消息必须存在；消息的接收人必须是当前用户。
     * 越权改他人的已读状态本身不敏感，但属于逻辑越权，一律拦截。</p>
     *
     * <p><b>幂等</b>：重复标记不报错也不刷新时间——前端可能在「打开详情」
     * 和「点击确认」时各调一次，若每次都更新时间，已读时间会失真。</p>
     *
     * @param messageId 消息ID，不可为空
     */
    @Override
    public void markRead(Long messageId) {
        Long userId = SecurityUtils.getUserId();
        BusinessException.throwIf(messageId == null, ResultCode.PARAM_ERROR);

        // 只允许标记本人的消息：越权改别人的已读状态虽不敏感，但属逻辑越权，一律拦截
        MessageNotice message = getById(messageId);
        BusinessException.throwIf(message == null, ResultCode.DATA_NOT_FOUND, "消息不存在");
        BusinessException.throwIf(!userId.equals(message.getReceiverId()),
            ResultCode.FORBIDDEN, "无权操作他人的消息");

        // 幂等：重复标记不报错，也不更新时间
        if (READ == message.getReadFlag()) {
            return;
        }
        update(Wrappers.<MessageNotice>lambdaUpdate()
            .eq(MessageNotice::getId, messageId)
            .set(MessageNotice::getReadFlag, READ)
            .set(MessageNotice::getReadTime, LocalDateTime.now()));
    }

    /**
     * 把「我」的全部未读站内信标记为已读。
     *
     * <p>用一条 {@code UPDATE ... WHERE receiver_id=? AND read_flag=0} 完成，
     * 而不是先查出列表再逐条更新：后者在消息多时会产生成百上千次往返。
     * 条件里带上 {@code read_flag=0} 既避免重复刷新已读时间，也缩小了锁范围。</p>
     *
     * @return 本次实际标记的条数，前端可据此提示「已读 N 条」
     */
    @Override
    public int markAllRead() {
        Long userId = SecurityUtils.getUserId();
        return baseMapper.update(null, Wrappers.<MessageNotice>lambdaUpdate()
            .eq(MessageNotice::getReceiverId, userId)
            .eq(MessageNotice::getReadFlag, 0)
            .set(MessageNotice::getReadFlag, READ)
            .set(MessageNotice::getReadTime, LocalDateTime.now()));
    }

    private MessageNotice build(Long receiverId, String msgType, String title, String content,
                                Long bizId, String bizType) {
        MessageNotice m = new MessageNotice();
        m.setReceiverId(receiverId);
        m.setMsgType(msgType);
        m.setTitle(title);
        m.setContent(content);
        m.setBizId(bizId);
        m.setBizType(bizType);
        m.setReadFlag(0);
        return m;
    }
}
