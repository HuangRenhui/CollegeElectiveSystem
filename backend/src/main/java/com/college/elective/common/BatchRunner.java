package com.college.elective.common;

import com.college.elective.vo.BatchResultVO;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 批量操作执行器。
 *
 * <p><b>为什么逐条 try/catch 而不是一个事务</b>：批量删除/上下架里，个别记录
 * 注定失败（课程已有人选课、教师还有授课任务、院系下还有专业）。若整批回滚，
 * 管理员得反复二分定位，体验极差。这里改为「能做的都做，失败的逐条回报」。</p>
 *
 * <p>去重是必要的：前端多选后如果重复点击，同一 ID 可能出现两次。</p>
 */
public final class BatchRunner {

    private BatchRunner() {
    }

    /**
     * 执行批量操作。
     *
     * @param ids    主键集合，为空直接报错
     * @param action 单条操作，失败时抛 {@link BusinessException}
     */
    public static BatchResultVO run(List<Long> ids, Consumer<Long> action) {
        return run(ids, action, null);
    }

    /**
     * 执行批量操作，并附带「ID → 名称」解析，便于失败明细里显示课程名/学号。
     *
     * @param labeller 名称解析函数，可为 {@code null}；解析异常不影响主流程
     */
    public static BatchResultVO run(List<Long> ids, Consumer<Long> action, Function<Long, String> labeller) {
        BusinessException.throwIf(ids == null || ids.isEmpty(), ResultCode.PARAM_ERROR, "请先选择要操作的数据");

        List<Long> distinct = new java.util.ArrayList<>(new LinkedHashSet<>(ids));
        BatchResultVO result = new BatchResultVO();
        result.setTotal(distinct.size());

        for (Long id : distinct) {
            if (id == null) {
                continue;
            }
            try {
                action.accept(id);
                result.markSuccess();
            } catch (BusinessException e) {
                result.markFailure(id, label(labeller, id), e.getMessage());
            } catch (Exception e) {
                result.markFailure(id, label(labeller, id), "操作失败：" + e.getMessage());
            }
        }
        // null ID 被跳过时修正总数，避免「总数 > 成功 + 失败」
        result.setTotal(result.getSuccess() + result.getFailed());
        return result;
    }

    private static String label(Function<Long, String> labeller, Long id) {
        if (labeller == null) {
            return null;
        }
        try {
            return labeller.apply(id);
        } catch (Exception ignored) {
            return null;
        }
    }
}
