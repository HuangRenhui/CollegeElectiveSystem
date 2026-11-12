package com.college.elective.vo;

import com.college.elective.common.PageResult;
import com.college.elective.entity.Student;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 学生分页结果。
 *
 * <p>比通用 {@link PageResult} 多带一个 {@code defaultCreditLimit}：学生个人的
 * {@code creditLimit} 为空时表示「跟随系统默认」，列表与编辑框都要显示实际生效的数值，
 * 否则管理员只看到「默认」两个字，不知道到底是多少学分。</p>
 *
 * <p><b>为什么随列表返回而不是单独一个接口</b>：这个值只在展示学生列表时需要，
 * 单独开接口会让页面多一次请求、首屏先闪一下空值；且它是一份全局配置，
 * 放在响应外层只出现一次，不必塞进每一行。</p>
 */
@Data
@Schema(description = "学生分页结果（附系统默认学分上限）")
public class StudentPageVO {

    @Schema(description = "数据列表")
    private List<Student> records;

    @Schema(description = "总记录数")
    private Long total;

    @Schema(description = "当前页码")
    private Long current;

    @Schema(description = "每页条数")
    private Long size;

    @Schema(description = "总页数")
    private Long pages;

    @Schema(description = "系统默认学分上限：学生未单独设置时生效的值")
    private BigDecimal defaultCreditLimit;

    /**
     * 由通用分页结果构建。
     *
     * @param page               学生分页结果
     * @param defaultCreditLimit 系统默认学分上限
     * @return 带默认上限的学生分页结果
     */
    public static StudentPageVO of(PageResult<Student> page, BigDecimal defaultCreditLimit) {
        StudentPageVO vo = new StudentPageVO();
        vo.setRecords(page.getRecords());
        vo.setTotal(page.getTotal());
        vo.setCurrent(page.getCurrent());
        vo.setSize(page.getSize());
        vo.setPages(page.getPages());
        vo.setDefaultCreditLimit(defaultCreditLimit);
        return vo;
    }
}
