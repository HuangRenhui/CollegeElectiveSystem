package com.college.elective.service.impl;

import cn.hutool.poi.excel.ExcelReader;
import cn.hutool.poi.excel.ExcelUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.college.elective.common.BusinessException;
import com.college.elective.common.Constants;
import com.college.elective.common.ExcelModule;
import com.college.elective.common.ResultCode;
import com.college.elective.dto.CourseDTO;
import com.college.elective.dto.StudentDTO;
import com.college.elective.dto.TeacherDTO;
import com.college.elective.entity.Classroom;
import com.college.elective.entity.Department;
import com.college.elective.entity.Major;
import com.college.elective.entity.Semester;
import com.college.elective.entity.Teacher;
import com.college.elective.mapper.DepartmentMapper;
import com.college.elective.mapper.MajorMapper;
import com.college.elective.mapper.SemesterMapper;
import com.college.elective.mapper.TeacherMapper;
import com.college.elective.service.BaseInfoService;
import com.college.elective.service.CourseService;
import com.college.elective.service.ExcelImportService;
import com.college.elective.service.StudentService;
import com.college.elective.service.TeacherService;
import com.college.elective.vo.ImportResultVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Excel 导入实现。
 *
 * <p><b>设计要点</b></p>
 * <ol>
 *   <li>表头来自 {@link ExcelModule}，模板与解析同源，避免「模板改了、解析没改」串列；</li>
 *   <li>每行独立 try/catch，失败只记行号与原因，不影响其它行（批量导入的实际诉求）；</li>
 *   <li>关联字段（院系/专业/学期/教师）按编码解析成 ID，并一次性缓存，避免每行查库；</li>
 *   <li>入库复用各模块既有的 create 方法，账号创建、默认密码、唯一性校验等副作用全部继承，
 *       不另写一套 SQL——否则两条路径迟早不一致。</li>
 * </ol>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExcelImportServiceImpl implements ExcelImportService {

    /** 单次导入上限：再大就不是「批量」而是「数据迁移」，应该走专门的初始化脚本 */
    private static final int MAX_ROWS = 500;
    private static final long MAX_SIZE = 5L * 1024 * 1024;

    /** xlsx 本质是 ZIP 包，文件头固定为 PK\x03\x04 */
    private static final byte[] MAGIC_XLSX = {0x50, 0x4B, 0x03, 0x04};

    /** xls 是 OLE2 复合文档，文件头固定为 D0 CF 11 E0 A1 B1 1A E1 */
    private static final byte[] MAGIC_XLS = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0,
        (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};

    private final CourseService courseService;
    private final StudentService studentService;
    private final TeacherService teacherService;
    private final BaseInfoService baseInfoService;
    private final DepartmentMapper departmentMapper;
    private final MajorMapper majorMapper;
    private final TeacherMapper teacherMapper;
    private final SemesterMapper semesterMapper;

    // ==================== 模板 ====================

    /**
     * 生成导入模板（含「导入数据」与「填写说明」两个 sheet）。
     *
     * <p>说明 sheet 不是可有可无的装饰：枚举字段（课程类型、考试类型、性别、
     * 教室类型）必须按约定文本填写，把可选值写进模板能显著降低导入失败率。</p>
     *
     * <p>表头列宽按内容长度动态计算并夹在 14~40 字符之间：
     * 太窄看不清列名，太宽又要横向滚动。首行冻结是为了录几十行时不看串列。</p>
     *
     * <p>整个生成过程在内存中完成（{@code ByteArrayOutputStream}），
     * 不落临时文件，避免并发导入时文件互相覆盖。</p>
     *
     * @param module 导入模块，决定表头与说明内容
     * @return xlsx 字节流
     */
    @Override
    public byte[] buildTemplate(ExcelModule module) {
        try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            CellStyle headStyle = headStyle(workbook);

            Sheet data = workbook.createSheet("导入数据");
            Row head = data.createRow(0);
            List<String> headers = module.getHeaders();
            for (int i = 0; i < headers.size(); i++) {
                Cell cell = head.createCell(i);
                cell.setCellValue(headers.get(i));
                cell.setCellStyle(headStyle);
                data.setColumnWidth(i, Math.min(40, Math.max(14, headers.get(i).length() * 4)) * 256);
            }
            // 冻结表头，录几十行时不容易看串列
            data.createFreezePane(0, 1);

            Sheet guide = workbook.createSheet("填写说明");
            Row guideHead = guide.createRow(0);
            String[] titles = {"列名", "是否必填", "说明 / 示例"};
            for (int i = 0; i < titles.length; i++) {
                Cell cell = guideHead.createCell(i);
                cell.setCellValue(titles[i]);
                cell.setCellStyle(headStyle);
            }
            int rowIndex = 1;
            for (String[] item : module.getGuide()) {
                Row row = guide.createRow(rowIndex++);
                for (int i = 0; i < item.length; i++) {
                    row.createCell(i).setCellValue(item[i]);
                }
            }
            guide.setColumnWidth(0, 18 * 256);
            guide.setColumnWidth(1, 12 * 256);
            guide.setColumnWidth(2, 80 * 256);

            workbook.write(out);
            return out.toByteArray();
        } catch (Exception e) {
            log.error("[Excel] 生成 {} 模板失败", module.getTitle(), e);
            throw new BusinessException(ResultCode.FAIL, "模板生成失败");
        }
    }

    /**
     * 表头样式：加粗 + 灰底 + 细下边框 + 居中。
     *
     * <p>每次调用都新建 {@code CellStyle}，<b>不能在多个 workbook 之间复用</b>——
     * POI 的样式对象绑定在具体 workbook 上，跨簿复用会抛异常。</p>
     *
     * @param workbook 目标工作簿
     * @return 表头样式
     */
    private CellStyle headStyle(XSSFWorkbook workbook) {
        CellStyle style = workbook.createCellStyle();
        Font font = workbook.createFont();
        font.setBold(true);
        style.setFont(font);
        style.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        style.setBorderBottom(BorderStyle.THIN);
        style.setAlignment(HorizontalAlignment.CENTER);
        return style;
    }

    // ==================== 导入 ====================

    /**
     * 导入数据：逐行解析并调用对应业务 Service 落库。
     *
     * <p><b>逐行独立提交，不做整体事务</b>：导入是「能用多少算多少」的场景，
     * 一行错不该让前面 999 行白做。因此每一行单独 try，
     * 失败只记录到结果中（带行号），继续处理下一行。</p>
     *
     * <p><b>两类异常分开处理</b>：</p>
     * <ul>
     *   <li>{@code BusinessException} —— 业务校验失败（如学号重复），
     *       直接把消息回显给用户，这是他们能自行修正的；</li>
     *   <li>其它 {@code Exception} —— 非预期错误，打完整堆栈到日志，
     *       但只把简短消息回显，不透出堆栈细节。</li>
     * </ul>
     *
     * <p>{@code Lookup} 在同一次导入内复用，用于缓存「编码 → ID」的解析结果，
     * 避免每行都去查一次学期/院系/专业。</p>
     *
     * <p>注意：本方法<b>不做权限校验</b>，必须由 Controller 限定为管理员。
     * 导入会批量创建账号，是最敏感的批量入口。</p>
     *
     * @param module 导入模块
     * @param file   上传的 xlsx 文件
     * @return 导入结果（总数、成功数、失败明细）
     */
    @Override
    public ImportResultVO importData(ExcelModule module, MultipartFile file) {
        List<RowData> rows = readRows(module, file);
        Lookup lookup = new Lookup();

        ImportResultVO result = new ImportResultVO();
        result.setTotal(rows.size());
        for (RowData row : rows) {
            try {
                switch (module) {
                    case COURSE -> importCourse(row.cells, lookup);
                    case STUDENT -> importStudent(row.cells, lookup);
                    case TEACHER -> importTeacher(row.cells, lookup);
                    case DEPARTMENT -> importDepartment(row.cells);
                    case MAJOR -> importMajor(row.cells, lookup);
                    case CLASSROOM -> importClassroom(row.cells);
                    default -> throw new BusinessException(ResultCode.PARAM_ERROR, "不支持的导入模块");
                }
                result.markSuccess();
            } catch (BusinessException e) {
                result.markFailure(row.rowNum, e.getMessage());
            } catch (Exception e) {
                log.warn("[Excel] {} 第 {} 行导入失败", module.getTitle(), row.rowNum, e);
                result.markFailure(row.rowNum, "导入失败：" + e.getMessage());
            }
        }
        log.info("[Excel] {} 导入完成：总计 {}，成功 {}，失败 {}",
            module.getTitle(), result.getTotal(), result.getSuccess(), result.getFailed());
        return result;
    }

    /**
     * 导入一行课程数据。
     *
     * <p>列序必须与 {@code ExcelModule.COURSE} 的表头严格一致，
     * 表头校验在 {@code checkHeader} 中完成，这里是按固定下标取值。</p>
     *
     * <p>课程/教师编码通过 {@code Lookup} 转 ID；教师工号允许为空
     * （课程可以先建、后指派教师），因此用 {@code text} 判断而非 {@code require}。</p>
     *
     * <p>状态与可选性不读表里的值，而是硬编码为「正常 + 可选」：
     * 导入是为了批量建立基础数据，不该让一个 Excel 列直接决定课程是否上架。</p>
     *
     * @param row    单元格数据
     * @param lookup 编码解析缓存
     */
    private void importCourse(List<Object> row, Lookup lookup) {
        CourseDTO dto = new CourseDTO();
        dto.setCourseCode(require(row, 0, "课程代码"));
        dto.setCourseName(require(row, 1, "课程名称"));
        dto.setSemesterId(lookup.semesterId(require(row, 2, "学期编码")));
        dto.setDeptId(lookup.deptId(require(row, 3, "院系编码")));

        String teacherNo = text(row, 4);
        dto.setTeacherId(teacherNo == null ? null : lookup.teacherId(teacherNo));
        dto.setCredit(toDecimal(require(row, 5, "学分"), "学分"));
        dto.setHours(toInt(require(row, 6, "学时"), "学时"));
        dto.setCourseType(mapCourseType(text(row, 7)));
        dto.setExamType(mapExamType(text(row, 8)));
        dto.setMaxCapacity(toInt(require(row, 9, "容量"), "容量"));
        dto.setTextbook(text(row, 10));
        dto.setIntroduce(text(row, 11));
        dto.setSelectable(Constants.STATUS_ENABLED);
        dto.setStatus(Constants.COURSE_STATUS_NORMAL);
        courseService.createCourse(dto);
    }

    /**
     * 导入一行学生数据（同时创建登录账号）。
     *
     * <p>年级为空时默认 1，入学年份为空时不传（由 Service 补当前年份）。
     * 性别映射失败按 0 处理，避免一行格式问题导致整行失败——
     * 性别不是关键字段，不值得让学生建不出来。</p>
     *
     * @param row    单元格数据
     * @param lookup 编码解析缓存
     */
    private void importStudent(List<Object> row, Lookup lookup) {
        StudentDTO dto = new StudentDTO();
        dto.setStuNo(require(row, 0, "学号"));
        dto.setRealName(require(row, 1, "姓名"));
        dto.setGender(mapGender(text(row, 2)));
        dto.setPhone(text(row, 3));
        dto.setEmail(text(row, 4));
        dto.setDeptId(lookup.deptId(require(row, 5, "院系编码")));
        dto.setMajorId(lookup.majorId(require(row, 6, "专业编码")));
        dto.setClassName(text(row, 7));
        Integer gradeYear = text(row, 8) == null ? null : toInt(text(row, 8), "年级");
        dto.setGradeYear(gradeYear == null ? 1 : gradeYear);
        dto.setEnrollYear(text(row, 9) == null ? null : toInt(text(row, 9), "入学年份"));
        studentService.createStudent(dto);
    }

    /**
     * 导入一行教师数据（同时创建登录账号）。
     *
     * <p>结构与 {@link #importStudent} 对称：工号即登录账号，
     * 院系编码通过 {@code Lookup} 转 ID。</p>
     *
     * @param row    单元格数据
     * @param lookup 编码解析缓存
     */
    private void importTeacher(List<Object> row, Lookup lookup) {
        TeacherDTO dto = new TeacherDTO();
        dto.setTeacherNo(require(row, 0, "工号"));
        dto.setRealName(require(row, 1, "姓名"));
        dto.setGender(mapGender(text(row, 2)));
        dto.setPhone(text(row, 3));
        dto.setEmail(text(row, 4));
        dto.setDeptId(lookup.deptId(require(row, 5, "院系编码")));
        dto.setTitle(text(row, 6));
        dto.setResearchArea(text(row, 7));
        teacherService.createTeacher(dto);
    }

    /**
     * 导入一行院系数据。
     *
     * <p>院系是顶层组织，无需解析上级编码，因此不接收 {@code Lookup}。</p>
     *
     * @param row 单元格数据
     */
    private void importDepartment(List<Object> row) {
        Department entity = new Department();
        entity.setDeptCode(require(row, 0, "院系编码"));
        entity.setDeptName(require(row, 1, "院系名称"));
        entity.setDeanName(text(row, 2));
        entity.setContactPhone(text(row, 3));
        entity.setDescription(text(row, 4));
        String sort = text(row, 5);
        entity.setSort(sort == null ? 0 : toInt(sort, "排序"));
        baseInfoService.saveDepartment(entity);
    }

    /**
     * 导入一行专业数据。
     *
     * <p>所属院系编码必须已存在，否则 {@code Lookup} 解析失败并抛出可读异常；
     * 这也是导入顺序要求「先院系、后专业」的原因。</p>
     *
     * @param row    单元格数据
     * @param lookup 编码解析缓存
     */
    private void importMajor(List<Object> row, Lookup lookup) {
        Major entity = new Major();
        entity.setMajorCode(require(row, 0, "专业编码"));
        entity.setMajorName(require(row, 1, "专业名称"));
        entity.setDeptId(lookup.deptId(require(row, 2, "院系编码")));
        entity.setDegreeType(text(row, 3));
        String duration = text(row, 4);
        entity.setDuration(duration == null ? null : toInt(duration, "学制"));
        entity.setDescription(text(row, 5));
        baseInfoService.saveMajor(entity);
    }

    /**
     * 导入一行教室数据。
     *
     * <p>容量在 {@code BaseInfoService.saveClassroom} 中还会再校验一次正数：
     * 导入路径不经过 {@code @Valid}，这里是导入侧第一道、那边是服务层兜底。</p>
     *
     * @param row 单元格数据
     */
    private void importClassroom(List<Object> row) {
        Classroom entity = new Classroom();
        entity.setRoomNo(require(row, 0, "教室编号"));
        entity.setBuilding(text(row, 1));
        entity.setCapacity(toInt(require(row, 2, "容量"), "容量"));
        entity.setRoomType(mapRoomType(text(row, 3)));
        entity.setStatus(mapRoomStatus(text(row, 4)));
        baseInfoService.saveClassroom(entity);
    }

    // ==================== 关联数据缓存 ====================

    /** 按编码解析外键，整批只查一次库 */
    private class Lookup {

        private Map<String, Department> deptByCode;
        private Map<String, Major> majorByCode;
        private Map<String, Teacher> teacherByNo;
        private Map<String, Semester> semesterByCode;

        Long deptId(String code) {
            if (deptByCode == null) {
                deptByCode = new HashMap<>();
                for (Department item : departmentMapper.selectList(Wrappers.emptyWrapper())) {
                    deptByCode.put(item.getDeptCode(), item);
                }
            }
            Department dept = deptByCode.get(code);
            BusinessException.throwIf(dept == null, ResultCode.PARAM_ERROR, "院系编码不存在：" + code);
            return dept.getId();
        }

        Long majorId(String code) {
            if (majorByCode == null) {
                majorByCode = new HashMap<>();
                for (Major item : majorMapper.selectList(Wrappers.emptyWrapper())) {
                    majorByCode.put(item.getMajorCode(), item);
                }
            }
            Major major = majorByCode.get(code);
            BusinessException.throwIf(major == null, ResultCode.PARAM_ERROR, "专业编码不存在：" + code);
            return major.getId();
        }

        Long teacherId(String teacherNo) {
            if (teacherByNo == null) {
                teacherByNo = new HashMap<>();
                for (Teacher item : teacherMapper.selectList(Wrappers.emptyWrapper())) {
                    teacherByNo.put(item.getTeacherNo(), item);
                }
            }
            Teacher teacher = teacherByNo.get(teacherNo);
            BusinessException.throwIf(teacher == null, ResultCode.PARAM_ERROR, "教师工号不存在：" + teacherNo);
            return teacher.getId();
        }

        Long semesterId(String code) {
            if (semesterByCode == null) {
                semesterByCode = new HashMap<>();
                for (Semester item : semesterMapper.selectList(Wrappers.emptyWrapper())) {
                    semesterByCode.put(item.getSemesterCode(), item);
                }
            }
            Semester semester = semesterByCode.get(code);
            BusinessException.throwIf(semester == null, ResultCode.PARAM_ERROR, "学期编码不存在：" + code);
            return semester.getId();
        }
    }

    // ==================== 读取与校验 ====================

    /**
     * 读取并校验上传的 Excel，返回「行号 + 单元格」的原始数据。
     *
     * <p>校验链按「越便宜越先做」排列，尽量在解析文件之前挡掉非法请求：</p>
     * <ol>
     *   <li>空文件、体积上限（{@code MAX_SIZE}）——不需要读内容；</li>
     *   <li>扩展名 + 文件魔数——扩展名可伪造，必须再校验真实文件头；</li>
     *   <li>解析（异常统一转成「可能不是本系统模板」的可读提示）；</li>
     *   <li>非空、表头比对、去空行、行数上限（{@code MAX_ROWS}）。</li>
     * </ol>
     *
     * <p>行号取 {@code i + 1}（Excel 从 1 开始且首行是表头），
     * 后续错误提示直接引用该行号，用户能对上 Excel 里的位置。</p>
     *
     * <p>{@code reader} 在 {@code finally} 中关闭：EasyExcel 的流若不释放，
     * 大文件连续导入会耗尽文件句柄。</p>
     */
    private List<RowData> readRows(ExcelModule module, MultipartFile file) {
        BusinessException.throwIf(file == null || file.isEmpty(), ResultCode.PARAM_ERROR, "请选择要导入的文件");
        BusinessException.throwIf(file.getSize() > MAX_SIZE, ResultCode.PARAM_ERROR, "文件不能超过 5MB");

        String fileName = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase();
        BusinessException.throwIf(!fileName.endsWith(".xlsx") && !fileName.endsWith(".xls"),
            ResultCode.PARAM_ERROR, "仅支持 .xlsx / .xls 文件");
        checkFileMagic(file, fileName);

        List<List<Object>> all = new ArrayList<>();
        ExcelReader reader = null;
        try {
            reader = ExcelUtil.getReader(file.getInputStream());
            List<List<Object>> read = reader.read();
            if (read != null) {
                all.addAll(read);
            }
        } catch (Exception e) {
            log.warn("[Excel] 解析文件失败", e);
            throw new BusinessException(ResultCode.PARAM_ERROR, "文件解析失败，请确认使用的是本系统模板");
        } finally {
            if (reader != null) {
                reader.close();
            }
        }

        BusinessException.throwIf(all.isEmpty(), ResultCode.PARAM_ERROR, "文件内容为空");
        checkHeader(module, all.get(0));

        List<RowData> rows = new ArrayList<>();
        for (int i = 1; i < all.size(); i++) {
            List<Object> cells = all.get(i);
            if (isBlankRow(cells)) {
                continue;
            }
            rows.add(new RowData(i + 1, cells));
        }
        BusinessException.throwIf(rows.isEmpty(), ResultCode.PARAM_ERROR, "没有可导入的数据行");
        BusinessException.throwIf(rows.size() > MAX_ROWS,
            ResultCode.PARAM_ERROR, "单次最多导入 " + MAX_ROWS + " 行，请分批导入");
        return rows;
    }

    /**
     * 校验文件魔数：扩展名可以随手改，文件头改不了。
     *
     * <p>仅拦扩展名时，任意文件改名 .xlsx 都会进入 POI 解析流程，
     * 解析器一旦出现漏洞就是可被利用的攻击面；这里先按文件头挡掉非 Excel 内容。</p>
     */
    private void checkFileMagic(MultipartFile file, String fileName) {
        byte[] header = new byte[8];
        int read;
        try (InputStream in = file.getInputStream()) {
            read = in.read(header);
        } catch (IOException e) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "文件读取失败，请重新上传");
        }
        byte[] expected = fileName.endsWith(".xlsx") ? MAGIC_XLSX : MAGIC_XLS;
        BusinessException.throwIf(read < expected.length
                || !Arrays.equals(Arrays.copyOf(header, expected.length), expected),
            ResultCode.PARAM_ERROR, "文件内容与扩展名不一致，请上传真实的 Excel 文件");
    }

    /**
     * 校验表头是否与模板一致。
     *
     * <p>用 {@code startsWith} 而非 {@code equals}：模板表头带了单位说明
     * （如「容量（人）」），用户手工调整列宽或补充备注时不应导致导入失败。</p>
     *
     * <p>一旦某一列不匹配立即中断并指出是第几列、应该是什么：
     * 若跳过继续解析，后面所有列都会错位，最终报出一堆看似无关的错误。</p>
     *
     * @param module 导入模块
     * @param head   首行单元格
     */
    private void checkHeader(ExcelModule module, List<Object> head) {
        List<String> expected = module.getHeaders();
        for (int i = 0; i < expected.size(); i++) {
            String actual = i < head.size() ? text(head, i) : null;
            BusinessException.throwIf(actual == null || !actual.startsWith(expected.get(i)),
                ResultCode.PARAM_ERROR,
                String.format("模板不正确：第 %d 列应为「%s」，请重新下载%s模板",
                    i + 1, expected.get(i), module.getTitle()));
        }
    }

    /**
     * 判断是否为空白行（所有单元格为空或仅含空格）。
     *
     * <p>空白行必须跳过而不是报错：Excel 里常见「末尾留了几行空格式」的情况，
     * 若当成错误行会让用户莫名其妙地发现「第 58 行导入失败」。</p>
     *
     * @param row 单元格列表
     * @return {@code true} 表示空行
     */
    private boolean isBlankRow(List<Object> row) {
        if (row == null) {
            return true;
        }
        for (Object cell : row) {
            if (cell != null && !String.valueOf(cell).trim().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /**
     * 安全读取指定列的文本值。
     *
     * <p>三重容错：行/列不存在返回 {@code null}；空值返回 {@code null}；空白字符串也返回 {@code null}
     * （统一「无值」语义，避免后续到处判断 {@code isBlank}）。</p>
     *
     * <p><b>数值处理</b>：Excel 中的数字会被 POI 读成 {@code Double}，
     * 学号 20240001 会变成 {@code 2.0240001E7}、容量 60 会变成 {@code 60.0}。
     * 因此整数一律转 {@code long} 输出，小数用 {@code stripTrailingZeros}
     * 去掉多余尾巴，否则学号会带着小数点入库，登录直接失效。</p>
     *
     * @param row   单元格列表
     * @param index 列下标
     * @return 文本值，无值时返回 {@code null}
     */
    private String text(List<Object> row, int index) {
        if (row == null || index >= row.size()) {
            return null;
        }
        Object value = row.get(index);
        if (value == null) {
            return null;
        }
        // Excel 里数值会被读成 1.0 / 60.0，去掉多余的小数尾巴
        if (value instanceof Number number) {
            double d = number.doubleValue();
            if (d == Math.floor(d) && !Double.isInfinite(d)) {
                return String.valueOf((long) d);
            }
            return new BigDecimal(value.toString()).stripTrailingZeros().toPlainString();
        }
        String s = String.valueOf(value).trim();
        return s.isEmpty() ? null : s;
    }

    /**
     * 读取必填列的文本值，为空则抛出带列名的异常。
     *
     * <p>异常消息必须包含中文列名（而不是列下标）：
     * 用户看到的是「「课程名称」不能为空」，而不是「第 2 列不能为空」。</p>
     *
     * @param row    单元格列表
     * @param index  列下标
     * @param column 列的中文名，用于错误提示
     * @return 非空文本值
     */
    private String require(List<Object> row, int index, String column) {
        String value = text(row, index);
        BusinessException.throwIf(value == null, ResultCode.PARAM_ERROR,
            String.format("「%s」不能为空", column));
        return value;
    }

    /**
     * 字符串转整数。
     *
     * <p>用 {@code BigDecimal.intValue()} 而不是 {@code Integer.parseInt}：
     * Excel 单元格里手填「60.0」或「60.00」很常见，{@code parseInt} 会直接失败，
     * 而 {@code BigDecimal} 能正确截断为 60。</p>
     *
     * @param value  待转换文本
     * @param column 列的中文名，用于错误提示
     * @return 整数
     */
    private Integer toInt(String value, String column) {
        try {
            return new BigDecimal(value.trim()).intValue();
        } catch (Exception e) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                String.format("「%s」不是有效整数：%s", column, value));
        }
    }

    /**
     * 字符串转数值（学分等）。
     *
     * <p>用 {@code BigDecimal} 而非 {@code Double}：学分会被累加求和，
     * 浮点误差会让「1.5 + 1.5」算出 3.0000000000000004。</p>
     *
     * @param value  待转换文本
     * @param column 列的中文名，用于错误提示
     * @return 数值
     */
    private BigDecimal toDecimal(String value, String column) {
        try {
            return new BigDecimal(value.trim());
        } catch (Exception e) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                String.format("「%s」不是有效数字：%s", column, value));
        }
    }

    // ==================== 中文枚举映射 ====================

    // 下面这组映射遵循两条统一约定：
    //  ① 同时接受中文与英文枚举值（"必修" 与 "REQUIRED"），便于不同的教务习惯；
    //  ② 关键字段（课程类型）非法即报错，非关键字段（考试类型、性别、教室类型）
    //     非法则回退默认值 —— 后三者取错不会破坏业务规则，不值得让整行导入失败。

    /**
     * 课程类型映射：必修 / 选修 / 公选。
     *
     * <p>这是<b>会报错</b>的映射：课程类型决定了选课规则（公选可跨院系），
     * 一旦取错值会让后续的跨院系调剂判断出错，因此不允许猜测。</p>
     *
     * @param value 单元格文本
     * @return 内部枚举值
     */
    private String mapCourseType(String value) {
        BusinessException.throwIf(value == null, ResultCode.PARAM_ERROR, "「课程类型」不能为空");
        return switch (value) {
            case "必修", "REQUIRED" -> Constants.COURSE_TYPE_REQUIRED;
            case "选修", "ELECTIVE" -> Constants.COURSE_TYPE_ELECTIVE;
            case "公选", "公共", "PUBLIC" -> Constants.COURSE_TYPE_PUBLIC;
            default -> throw new BusinessException(ResultCode.PARAM_ERROR,
                "「课程类型」取值非法：" + value + "（应为 必修/选修/公选）");
        };
    }

    /**
     * 考试类型映射：考查 / 考试，默认为考试。
     *
     * <p>非关键字段：识别不了就当考试，不影响选课与成绩计算。</p>
     *
     * @param value 单元格文本，可为 {@code null}
     * @return 内部枚举值
     */
    private String mapExamType(String value) {
        if (value == null) {
            return "EXAM";
        }
        return switch (value) {
            case "考查", "CHECK" -> "CHECK";
            default -> "EXAM";
        };
    }

    /**
     * 性别映射：男=1 / 女=2，其它（含空）一律 0（未知）。
     *
     * <p>非关键字段，不报错。</p>
     *
     * @param value 单元格文本，可为 {@code null}
     * @return 性别编码
     */
    private Integer mapGender(String value) {
        if (value == null) {
            return 0;
        }
        return switch (value) {
            case "男", "1" -> 1;
            case "女", "2" -> 2;
            default -> 0;
        };
    }

    /**
     * 教室类型映射：多媒体 / 实验室 / 体育馆，默认普通教室。
     *
     * <p>非关键字段，不报错。</p>
     *
     * @param value 单元格文本，可为 {@code null}
     * @return 教室类型编码
     */
    private String mapRoomType(String value) {
        if (value == null) {
            return "NORMAL";
        }
        return switch (value) {
            case "多媒体", "MULTIMEDIA" -> "MULTIMEDIA";
            case "实验室", "LAB" -> "LAB";
            case "体育馆", "体育", "GYM" -> "GYM";
            default -> "NORMAL";
        };
    }

    /**
     * 教室状态映射：停用/禁用/0 → 禁用，其余 → 启用。
     *
     * <p>默认启用而不是禁用：新导入的教室多半是要立即使用的，
     * 误判成禁用会表现为「导入了但排不了课」。</p>
     *
     * @param value 单元格文本，可为 {@code null}
     * @return 状态编码
     */
    private Integer mapRoomStatus(String value) {
        if (value == null) {
            return Constants.STATUS_ENABLED;
        }
        return switch (value) {
            case "停用", "禁用", "0" -> Constants.STATUS_DISABLED;
            default -> Constants.STATUS_ENABLED;
        };
    }

    /** 携带 Excel 原始行号，报错时能直接定位到第几行 */
    private static class RowData {
        private final int rowNum;
        private final List<Object> cells;

        RowData(int rowNum, List<Object> cells) {
            this.rowNum = rowNum;
            this.cells = cells;
        }
    }
}
