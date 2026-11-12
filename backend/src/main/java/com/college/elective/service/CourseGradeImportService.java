package com.college.elective.service;

import com.college.elective.vo.GradeImportPreviewVO;
import org.springframework.web.multipart.MultipartFile;

/**
 * 课程成绩的 Excel 导入（解析预览）。
 *
 * <p>导入文件沿用「导出课程成绩单」的版式：第 7 行是表头（学号 / 姓名 / 班级 /
 * 平时成绩 / 期末成绩 / …），后端按表头名称定位列，不依赖列顺序，
 * 因此教师在 Excel 里加列、调列顺序都不会串列。</p>
 */
public interface CourseGradeImportService {

    /**
     * 解析 Excel 并与课程名单比对，返回可写回页面的成绩行。
     *
     * <p>只做校验与预览，不写库；入库仍需调用 {@code /teacher/grades/input}。</p>
     *
     * @param courseId 课程ID
     * @param file     上传的 xlsx
     * @return 解析结果（匹配行 + 失败原因）
     */
    GradeImportPreviewVO preview(Long courseId, MultipartFile file);
}
