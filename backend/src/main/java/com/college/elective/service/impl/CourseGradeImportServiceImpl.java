package com.college.elective.service.impl;

import cn.hutool.poi.excel.ExcelReader;
import cn.hutool.poi.excel.ExcelUtil;
import com.college.elective.common.BusinessException;
import com.college.elective.common.ResultCode;
import com.college.elective.entity.CourseGrade;
import com.college.elective.service.CourseGradeImportService;
import com.college.elective.service.CourseGradeService;
import com.college.elective.vo.GradeImportPreviewVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 课程成绩导入（解析预览）实现。
 *
 * <p>解析流程：读全部单元格 → 定位含「学号」的表头行 → 按表头名称取列 →
 * 逐行匹配本课程名单 → 校验分数区间与发布状态 → 返回预览行与失败原因。</p>
 *
 * <p>刻意不直接入库：导入是「覆盖成绩」的高风险操作，交给页面的
 * 「保存草稿」二次确认，教师能先看到解析结果再决定是否落库。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CourseGradeImportServiceImpl implements CourseGradeImportService {

    /** 与录入单上限保持一致，防止超大文件长时间占用解析线程 */
    private static final int MAX_ROWS = 1000;

    /** 失败原因最多回传的条数，超过后只回传统计 */
    private static final int MAX_ERRORS = 20;

    private static final String COL_STU_NO = "学号";
    private static final String COL_USUAL = "平时成绩";
    private static final String COL_EXAM = "期末成绩";
    private static final String COL_REMARK = "备注";

    private final CourseGradeService gradeService;

    @Override
    public GradeImportPreviewVO preview(Long courseId, MultipartFile file) {
        BusinessException.throwIf(file == null || file.isEmpty(),
            ResultCode.PARAM_ERROR, "请选择要导入的 Excel 文件");

        // 名单复用录入单查询：该方法的内部已做「课程归属当前教师」校验
        List<CourseGrade> sheet = gradeService.listCourseGradeSheet(courseId);
        Map<String, CourseGrade> byStuNo = sheet.stream()
            .filter(item -> item.getStuNo() != null)
            .collect(Collectors.toMap(CourseGrade::getStuNo, Function.identity(), (a, b) -> a));

        List<SheetRow> allRows = readRows(file);

        int headerIndex = -1;
        Map<String, Integer> header = new LinkedHashMap<>();
        for (int i = 0; i < allRows.size(); i++) {
            Map<String, Integer> candidate = toHeader(allRows.get(i).cells());
            if (candidate.containsKey(COL_STU_NO)) {
                headerIndex = i;
                header = candidate;
                break;
            }
        }
        BusinessException.throwIf(headerIndex < 0, ResultCode.PARAM_ERROR,
            "未找到「学号」列，请使用「导出成绩单」得到的文件作为导入模板");

        Integer stuCol = header.get(COL_STU_NO);
        Integer usualCol = header.get(COL_USUAL);
        Integer examCol = header.get(COL_EXAM);
        Integer remarkCol = header.get(COL_REMARK);

        BusinessException.throwIf(usualCol == null && examCol == null, ResultCode.PARAM_ERROR,
            "未找到「平时成绩」或「期末成绩」列，请使用「导出成绩单」得到的文件作为导入模板");

        GradeImportPreviewVO result = new GradeImportPreviewVO();
        result.setFileName(file.getOriginalFilename());

        int dataRows = allRows.size() - headerIndex - 1;
        BusinessException.throwIf(dataRows > MAX_ROWS, ResultCode.PARAM_ERROR,
            "单次最多导入 " + MAX_ROWS + " 行，当前文件有 " + dataRows + " 行");

        // 同一学号重复出现时只保留最后一行，避免「改了两遍不知道以哪次为准」
        Map<String, CourseGrade> parsed = new LinkedHashMap<>();
        for (int i = headerIndex + 1; i < allRows.size(); i++) {
            SheetRow sheetRow = allRows.get(i);
            List<Object> row = sheetRow.cells();
            // 用 POI 的真实行号，避免空行被跳过时提示「第 N 行」与用户看到的行号对不上
            int excelRow = sheetRow.rowNum() + 1;
            String stuNo = cellText(cell(row, stuCol));
            if (stuNo.isEmpty()) {
                continue;
            }

            CourseGrade target = byStuNo.get(stuNo);
            if (target == null) {
                addError(result, "第 " + excelRow + " 行：" + stuNo + " 不在本课程名单中");
                continue;
            }
            if (target.getStatus() != null && target.getStatus() != 0) {
                addError(result, "第 " + excelRow + " 行：" + stuNo + " 已发布，需先撤回");
                continue;
            }

            BigDecimal usual;
            BigDecimal exam;
            try {
                usual = parseScore(cell(row, usualCol));
                exam = parseScore(cell(row, examCol));
            } catch (NumberFormatException e) {
                addError(result, "第 " + excelRow + " 行：成绩不是 0-100 的数字");
                continue;
            }
            if (usual == null && exam == null) {
                result.setSkipped(result.getSkipped() + 1);
                continue;
            }
            String invalid = firstInvalid(stuNo, usual, exam);
            if (invalid != null) {
                addError(result, "第 " + excelRow + " 行：" + invalid);
                continue;
            }

            if (parsed.containsKey(stuNo)) {
                addError(result, "第 " + excelRow + " 行：学号 " + stuNo + " 在文件中重复出现，以最后一行为准");
            }

            CourseGrade item = new CourseGrade();
            item.setSelectionId(target.getSelectionId());
            item.setStudentId(target.getStudentId());
            item.setStuNo(target.getStuNo());
            item.setStudentName(target.getStudentName());
            item.setClassName(target.getClassName());
            item.setUsualScore(usual);
            item.setExamScore(exam);
            item.setRemark(cellText(cell(row, remarkCol)));
            item.setStatus(0);
            parsed.put(stuNo, item);
        }

        result.setRows(List.copyOf(parsed.values()));
        result.setMatched(parsed.size());

        log.info("[成绩导入] courseId={}, file={}, matched={}, skipped={}, errors={}",
            courseId, file.getOriginalFilename(), result.getMatched(), result.getSkipped(),
            result.getErrors().size());
        return result;
    }

    /**
     * 读取第一个 sheet 的全部行，并保留 POI 原始行号。
     *
     * <p>不用 {@code reader.read()}：它会跳过空行，导致提示里的行号与用户在
     * Excel 中看到的行号错位（导出模板的第 2、6 行本来就是空的）。</p>
     */
    private List<SheetRow> readRows(MultipartFile file) {
        try (ExcelReader reader = ExcelUtil.getReader(file.getInputStream())) {
            Sheet sheet = reader.getSheet();
            DataFormatter formatter = new DataFormatter();
            List<SheetRow> rows = new ArrayList<>();
            for (int r = 0; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                if (row == null) {
                    continue;
                }
                List<Object> cells = new ArrayList<>();
                for (int c = 0; c < row.getLastCellNum(); c++) {
                    Cell cell = row.getCell(c);
                    // DataFormatter 取的是「显示值」：数字型学号不会被转成 2.02E+09
                    cells.add(cell == null ? null : formatter.formatCellValue(cell));
                }
                rows.add(new SheetRow(r, cells));
            }
            return rows;
        } catch (Exception e) {
            log.warn("[成绩导入] 解析失败 file={}", file.getOriginalFilename(), e);
            throw new BusinessException(ResultCode.PARAM_ERROR,
                "Excel 解析失败，请上传 .xlsx 文件并保留「导出成绩单」的表头");
        }
    }

    /** sheet 中的一行：POI 行号 + 单元格显示文本 */
    private record SheetRow(int rowNum, List<Object> cells) {
    }

    /** 把表头行转成「列名 → 列下标」；同一列名只取第一次出现 */
    private Map<String, Integer> toHeader(List<Object> row) {
        Map<String, Integer> header = new LinkedHashMap<>();
        if (row == null) {
            return header;
        }
        for (int i = 0; i < row.size(); i++) {
            String name = normalizeHeader(row.get(i));
            if (name.isEmpty()) {
                continue;
            }
            // 「平时成绩(30%)」这类带权重后缀的表头，按前缀归一到「平时成绩」
            header.putIfAbsent(startsWith(name, COL_USUAL) ? COL_USUAL
                : startsWith(name, COL_EXAM) ? COL_EXAM
                : startsWith(name, COL_STU_NO) ? COL_STU_NO
                : startsWith(name, COL_REMARK) ? COL_REMARK
                : name, i);
        }
        return header;
    }

    private static boolean startsWith(String name, String keyword) {
        return name.startsWith(keyword);
    }

    private static Object cell(List<Object> row, Integer index) {
        if (row == null || index == null || index < 0 || index >= row.size()) {
            return null;
        }
        return row.get(index);
    }

    private static String normalizeHeader(Object value) {
        return cellText(value).replace("（", "(").replace("）", ")");
    }

    /**
     * 单元格转文本。
     *
     * <p>学号既可能以文本写入，也可能被 Excel 存成数字（2023010101.0），
     * 这里统一去掉小数尾巴，避免「名单里有、导入匹配不上」。</p>
     */
    private static String cellText(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof Number number) {
            return new BigDecimal(number.toString()).stripTrailingZeros().toPlainString();
        }
        String text = value.toString().replace("\u00A0", " ").trim();
        return text.endsWith(".0") ? text.substring(0, text.length() - 2) : text;
    }

    private static BigDecimal parseScore(Object value) {
        String text = cellText(value);
        if (text.isEmpty()) {
            return null;
        }
        return new BigDecimal(text).setScale(1, RoundingMode.HALF_UP);
    }

    private static String firstInvalid(String stuNo, BigDecimal usual, BigDecimal exam) {
        if (outOfRange(usual)) {
            return "学号 " + stuNo + " 的平时成绩必须在 0-100 之间";
        }
        if (outOfRange(exam)) {
            return "学号 " + stuNo + " 的期末成绩必须在 0-100 之间";
        }
        return null;
    }

    private static boolean outOfRange(BigDecimal score) {
        return score != null && (score.compareTo(BigDecimal.ZERO) < 0
            || score.compareTo(new BigDecimal("100")) > 0);
    }

    private static void addError(GradeImportPreviewVO result, String message) {
        if (result.getErrors().size() < MAX_ERRORS) {
            result.getErrors().add(message);
        }
    }
}
