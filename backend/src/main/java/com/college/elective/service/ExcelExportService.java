package com.college.elective.service;

import com.college.elective.common.ExcelModule;
import com.college.elective.dto.ExcelExportQuery;

import java.util.List;

/**
 * Excel 报表导出服务。
 *
 * <p>统一走字节流返回（{@code byte[]}），由 Controller 设置
 * {@code Content-Disposition} 等响应头后写出，避免临时文件落盘。</p>
 */
public interface ExcelExportService {

    /**
     * 按模块导出业务数据（与各模块的导入模板列结构一致，导出结果可直接再导入）。
     *
     * <p><b>为什么列结构必须与导入模板一致</b>：导出的主要用途就是「下载下来批量改、
     * 再导回去」。若导出多出「ID」「创建时间」之类的列，用户改完直接导入会因列错位
     * 而全量失败；若少列，则补录时缺字段。两者都只能靠人工二次整理，等于没有导出。</p>
     *
     * <p><b>导出范围的优先级</b>：{@code ids} 非空时以选中记录为准；
     * 否则按 {@code query} 过滤（与列表页同一套条件）；两者都为空才是全量导出。</p>
     *
     * @param module 模块（课程 / 学生 / 教师 / 院系 / 专业 / 教室）
     * @param ids    指定要导出的记录ID；为 {@code null} 或空表示不限定选中记录
     * @param query  筛选条件；为 {@code null} 或全部为空表示全量导出
     * @return xlsx 字节流
     */
    byte[] exportModule(ExcelModule module, List<Long> ids, ExcelExportQuery query);


    /**
     * 导出当前登录学生的成绩单。
     *
     * @param semesterId 学期ID，为空表示全部学期
     * @return Excel 文件字节流
     */
    byte[] exportStudentGradeReport(Long semesterId);

    /**
     * 导出指定课程的成绩录入单（含草稿）。
     *
     * @param courseId   课程ID
     * @param studentIds 指定导出的学生ID列表；为空则导出整门课
     * @return Excel 文件字节流
     */
    byte[] exportCourseGradeSheet(Long courseId, List<Long> studentIds);

    /**
     * 导出指定课程的选课名单。
     *
     * @param courseId 课程ID
     * @return Excel 文件字节流
     */
    byte[] exportCourseSelections(Long courseId);
}
