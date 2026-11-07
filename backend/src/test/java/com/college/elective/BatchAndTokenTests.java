package com.college.elective;

import com.college.elective.common.BatchRunner;
import com.college.elective.common.BusinessException;
import com.college.elective.config.ElectiveProperties;
import com.college.elective.security.JwtTokenProvider;
import com.college.elective.vo.BatchResultVO;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 批量操作结果文案与令牌请求头解析的单元测试。
 *
 * <p>两处都是「对外契约」层面的细节，但都会被接口测试直接观测到：</p>
 * <ul>
 *   <li>批量接口全部失败时若仍提示「完成」，管理员无法判断是否真的生效；</li>
 *   <li>{@code Authorization} 缺少 {@code Bearer } 前缀时若被宽容接受，
 *       客户端的错误写法会长期潜伏，直到更换网关或中间件才暴露。</li>
 * </ul>
 */
class BatchAndTokenTests {

    // ---------------------------- BatchResultVO.summary ----------------------------

    @Test
    @DisplayName("全部成功：提示包含成功条数")
    void summaryAllSuccess() {
        BatchResultVO result = new BatchResultVO();
        result.setTotal(3);
        result.markSuccess();
        result.markSuccess();
        result.markSuccess();

        assertEquals("批量删除完成：成功 3 条", result.summary("批量删除"));
    }

    @Test
    @DisplayName("全部失败：提示不能出现「完成」")
    void summaryAllFailed() {
        BatchResultVO result = new BatchResultVO();
        result.setTotal(1);
        result.markFailure(9L, "评价9", "评价记录不存在");

        String text = result.summary("批量公开");
        assertTrue(text.startsWith("批量公开失败"), text);
        assertFalse(text.contains("完成"), "全部失败时不能提示完成：" + text);
        assertTrue(text.contains("1 条失败"), text);
    }

    @Test
    @DisplayName("部分成功：同时给出成功与失败条数")
    void summaryPartial() {
        BatchResultVO result = new BatchResultVO();
        result.setTotal(3);
        result.markSuccess();
        result.markFailure(2L, "评价2", "不存在");
        result.markFailure(3L, "评价3", "不存在");

        assertEquals("批量删除部分完成：成功 1 条，失败 2 条", result.summary("批量删除"));
    }

    // ---------------------------- BatchRunner ----------------------------

    @Test
    @DisplayName("重复 ID 只执行一次，null ID 不计入总数")
    void runnerDeduplicatesAndSkipsNull() {
        AtomicInteger invoked = new AtomicInteger();
        List<Long> ids = Arrays.asList(1L, 1L, null, 2L);

        BatchResultVO result = BatchRunner.run(ids, id -> invoked.incrementAndGet());

        assertEquals(2, invoked.get(), "同一 ID 只应执行一次");
        assertEquals(2, result.getTotal(), "null 不应计入总数");
        assertEquals(2, result.getSuccess());
        assertEquals(0, result.getFailed());
    }

    @Test
    @DisplayName("单条失败不影响其余条目")
    void runnerKeepsGoingAfterFailure() {
        BatchResultVO result = BatchRunner.run(Arrays.asList(1L, 2L, 3L), id -> {
            if (id == 2L) {
                throw new BusinessException(com.college.elective.common.ResultCode.DATA_NOT_FOUND);
            }
        });

        assertEquals(2, result.getSuccess());
        assertEquals(1, result.getFailed());
        assertEquals("2", String.valueOf(result.getFailures().get(0).getId()));
    }

    @Test
    @DisplayName("空 ID 列表直接拒绝")
    void runnerRejectsEmptyIds() {
        assertThrows(BusinessException.class, () -> BatchRunner.run(List.of(), id -> {
        }));
    }

    // ---------------------------- JwtTokenProvider.resolveToken ----------------------------

    private JwtTokenProvider tokenProvider() {
        // resolveToken 不触碰 Redis，传 null 即可
        return new JwtTokenProvider(new ElectiveProperties(), null);
    }

    @Test
    @DisplayName("正常 Bearer 前缀可解析")
    void resolvesBearerToken() {
        JwtTokenProvider provider = tokenProvider();
        assertEquals("abc.def", provider.resolveToken("Bearer abc.def"));
        assertEquals("abc.def", provider.resolveToken("  Bearer   abc.def  "));
    }

    @Test
    @DisplayName("缺少 Bearer 前缀时拒绝解析")
    void rejectsTokenWithoutScheme() {
        JwtTokenProvider provider = tokenProvider();
        assertNull(provider.resolveToken("abc.def"), "裸令牌必须被拒绝");
        assertNull(provider.resolveToken("Basic abc.def"), "其它 scheme 必须被拒绝");
        assertNull(provider.resolveToken("bearer abc.def"), "scheme 大小写不匹配时不应通过");
    }

    @Test
    @DisplayName("空前缀或空令牌安全返回 null")
    void handlesBlankInputs() {
        JwtTokenProvider provider = tokenProvider();
        assertNull(provider.resolveToken(null));
        assertNull(provider.resolveToken("   "));
        assertNull(provider.resolveToken("Bearer    "));

        ElectiveProperties noPrefix = new ElectiveProperties();
        noPrefix.getJwt().setPrefix("");
        assertEquals("abc", new JwtTokenProvider(noPrefix, null).resolveToken(" abc "),
            "未配置前缀时按原样解析（仅做 trim）");
    }
}
