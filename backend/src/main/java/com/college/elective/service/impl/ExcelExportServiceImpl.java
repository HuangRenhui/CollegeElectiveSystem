package com.college.elective.service.impl;

import cn.hutool.core.date.LocalDateTimeUtil;
import cn.hutool.poi.excel.ExcelUtil;
import cn.hutool.poi.excel.ExcelWriter;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.college.elective.common.BusinessException;
import com.college.elective.common.Constants;
import com.college.elective.common.ExcelModule;
import com.college.elective.common.ResultCode;
import com.college.elective.dto.CourseQueryDTO;
import com.college.elective.dto.ExcelExportQuery;
import com.college.elective.entity.Classroom;
import com.college.elective.entity.Course;
import com.college.elective.entity.CourseGrade;
import com.college.elective.entity.CourseSelection;
import com.college.elective.entity.Department;
import com.college.elective.entity.Major;
import com.college.elective.entity.Semester;
import com.college.elective.entity.Student;
import com.college.elective.entity.Teacher;
import com.college.elective.mapper.ClassroomMapper;
import com.college.elective.mapper.CourseMapper;
import com.college.elective.mapper.DepartmentMapper;
import com.college.elective.mapper.MajorMapper;
import com.college.elective.mapper.SemesterMapper;
import com.college.elective.mapper.StudentMapper;
import com.college.elective.mapper.TeacherMapper;
import com.college.elective.security.SecurityUtils;
import com.college.elective.service.CourseGradeService;
import com.college.elective.service.CourseSelectionService;
import com.college.elective.service.ExcelExportService;
import com.college.elective.vo.GradeReportVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Excel 报表导出服务实现。
 *
 * <h3>导出范围</h3>
 * <ul>
 *   <li>学生成绩单：当前登录学生的已发布成绩，含绩点与学分统计</li>
 *   <li>课程成绩单：指定课程的成绩录入单（含草稿）</li>
 *   <li>选课名单：指定课程的选课学生清单</li>
 * </ul>
 *
 * <h3>实现要点</h3>
 * <ul>
 *   <li>用 <b>Hutool {@code ExcelUtil}</b> 实现。项目已依赖 {@code hutool-all}，
 *       无需引入 EasyExcel / POI，减少依赖面与体积</li>
 *   <li>写入 {@link ByteArrayOutputStream} 后转 {@code byte[]}，
 *       由 Controller 以流返回，<b>不落临时文件</b></li>
 *   <li>复用现有 Service 查询（{@code getStudentGradeReport} /
 *       {@code listCourseGradeSheet} / {@code listCourseStudents}），
 *       保证导出数据与页面展示口径一致，不另写查询</li>
 *   <li>权限校验沿用各 Service 内部逻辑（教师仅能导出本人课程）</li>
 * </ul>
 *
 * <h3>Hutool API 易错点（改这段代码前必读）</h3>
 * <ul>
 *   <li><b>{@code writeCellValue(int x, int y, Object value)} 的 x 是「列」、
 *       y 是「行」</b>——与常见的 {@code (row, col)} 习惯相反，
 *       写错会导致表格整体转置且不报错</li>
 *   <li>{@code writeHeadRow(Iterable)} 写表头（自带标题样式），
 *       {@code writeRow(Iterable)} 写数据行，二者都从「当前行」开始，
 *       写完后当前行自动 +1</li>
 *   <li>{@code merge(int lastColumn, Object content)} 合并的是
 *       <b>当前行</b>的 0 到 lastColumn 列</li>
 *   <li><b>内存中生成必须用 {@code ExcelUtil.getBigWriter()} + {@code flush(out, true)}</b>：
 *       {@code getWriter(OutputStream)} 这个重载并不存在（只支持 String / File），
 *       且 {@code flush(out, true)} 的第二个参数 {@code closeWriter=true}
 *       会同时关闭 writer，无需再单独 {@code close()}</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ExcelExportServiceImpl implements ExcelExportService {

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /**
     * 全量导出的行数上限。
     *
     * <p>导出在内存中生成整份工作簿，不设上限时一次全量导出几十万行会直接 OOM。
     * 取 2 万：既覆盖常规院系/课程规模，又不至于让单个工作簿过大到用户打不开。
     * 超限只截断并告警，引导用户改用筛选或选中导出，而不是让接口报错。</p>
     */
    private static final int MAX_EXPORT_ROWS = 20_000;

    private final CourseGradeService gradeService;
    private final CourseSelectionService selectionService;
    private final CourseMapper courseMapper;
    private final StudentMapper studentMapper;
    private final TeacherMapper teacherMapper;
    private final DepartmentMapper departmentMapper;
    private final MajorMapper majorMapper;
    private final ClassroomMapper classroomMapper;
    private final SemesterMapper semesterMapper;

    /**
     * 导出当前登录学生的成绩单。
     *
     * <p>学生身份取自令牌（{@code requireStudentId}），<b>不接受前端传 studentId</b>，
     * 否则改一个参数就能导出他人成绩单。</p>
     *
     * <p>数据直接复用 {@code getStudentGradeReport}，不另写查询：
     * 导出与页面必须同口径，否则学生看到的和导出的不一致，
     * 一旦有争议将无法判断哪个是对的。</p>
     *
     * @param semesterId 学期ID，为空表示导出全部学期
     * @return xlsx 文件字节流，由 Controller 以附件形式返回
     */
    @Override
    public byte[] exportStudentGradeReport(Long semesterId) {
        Long studentId = SecurityUtils.requireStudentId();
        log.info("[Excel导出] 学生成绩单 studentId={}, semesterId={}", studentId, semesterId);

        // 复用成绩单查询逻辑，保证导出与页面展示口径一致
        GradeReportVO report = gradeService.getStudentGradeReport(semesterId);

        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            // ExcelUtil.getWriter(OutputStream) 的重载不存在（只支持 String / File），
            // 内存中生成必须用 getBigWriter() + flush(OutputStream) + close()。
            ExcelWriter writer = ExcelUtil.getBigWriter();
            try {
                writer.merge(5, "学生成绩单"); // 合并当前行（第 0 行）的 0~5 列

                // 统计区：x 为列、y 为行
                writer.writeCellValue(0, 2, "学期");
                writer.writeCellValue(1, 2,
                    Optional.ofNullable(report.getSemesterName()).orElse("全部学期"));
                writer.writeCellValue(0, 3, "总学分");
                writer.writeCellValue(1, 3, report.getTotalCredit());
                writer.writeCellValue(0, 4, "已得学分");
                writer.writeCellValue(1, 4, report.getEarnedCredit());
                writer.writeCellValue(0, 5, "平均分");
                writer.writeCellValue(1, 5, report.getAverageScore());
                writer.writeCellValue(0, 6, "平均绩点");
                writer.writeCellValue(1, 6, report.getAverageGradePoint());

                // 表头 + 数据（writeHeadRow / writeRow 从当前行开始，写后自动 +1）
                writer.setCurrentRow(8);
                writer.writeHeadRow(
                    List.of("课程编号", "课程名称", "学分", "总评成绩", "绩点", "是否及格"));

                for (GradeReportVO.CourseGrade item : report.getGrades()) {
                    // 注意：该内部类字段是 Boolean pass，不是 Integer isPass
                    writer.writeRow(row(
                        item.getCourseCode(),
                        item.getCourseName(),
                        item.getCredit(),
                        item.getTotalScore(),
                        item.getGradePoint(),
                        Boolean.TRUE.equals(item.getPass()) ? "及格" : "不及格"
                    ));
                }

                writer.setColumnWidth(0, 16);
                writer.setColumnWidth(1, 32);
                for (int i = 2; i <= 5; i++) {
                    writer.setColumnWidth(i, 12);
                }

                // flush(out, true) 的第二个参数 closeWriter=true 会同时关闭 writer
                writer.flush(out, true);
            } catch (Exception e) {
                writer.close();
                throw e;
            }
            return out.toByteArray();
        } catch (Exception e) {
            log.error("[Excel导出] 学生成绩单失败 studentId={}", studentId, e);
            throw new BusinessException(ResultCode.FAIL, "成绩单导出失败");
        }
    }

    /**
     * 导出指定课程的成绩录入单（含草稿成绩）。
     *
     * <p>先查课程再导出，既是为了「课程不存在」时给出明确提示，
     * 也是为了让 {@code listCourseGradeSheet} 内部的<b>教师归属校验</b>能被执行——
     * 教师只能导出自己的课程，该校验位于下游 Service 而非此处。</p>
     *
     * @param courseId   课程ID
     * @param studentIds 指定导出的学生ID列表；为空则导出整门课
     * @return xlsx 文件字节流
     */
    @Override
    public byte[] exportCourseGradeSheet(Long courseId, List<Long> studentIds) {
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);

        log.info("[Excel导出] 课程成绩单 courseId={}, 指定学生数={}", courseId,
            studentIds == null ? 0 : studentIds.size());
        List<CourseGrade> grades = gradeService.listCourseGradeSheet(courseId);
        // 指定学生时只导出选中范围，未指定则导出整门课
        if (studentIds != null && !studentIds.isEmpty()) {
            Set<Long> scopedIds = new HashSet<>(studentIds);
            grades = grades.stream()
                .filter(g -> scopedIds.contains(g.getStudentId()))
                .toList();
        }

        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ExcelWriter writer = ExcelUtil.getBigWriter();
            try {
                writer.merge(7, "课程成绩单");

                writer.writeCellValue(0, 2, "课程编号");
                writer.writeCellValue(1, 2, course.getCourseCode());
                writer.writeCellValue(0, 3, "课程名称");
                writer.writeCellValue(1, 3, course.getCourseName());
                writer.writeCellValue(0, 4, "导出时间");
                writer.writeCellValue(1, 4, LocalDateTime.now().format(DATE_TIME));

                writer.setCurrentRow(6);
                writer.writeHeadRow(List.of(
                    "学号", "姓名", "班级", "平时成绩", "期末成绩", "总评成绩", "绩点", "状态"));

                for (CourseGrade g : grades) {
                    writer.writeRow(row(
                        g.getStuNo(),
                        g.getStudentName(),
                        g.getClassName(),
                        g.getUsualScore(),
                        g.getExamScore(),
                        g.getTotalScore(),
                        g.getGradePoint(),
                        gradeStatusText(g.getStatus())
                    ));
                }

                writer.setColumnWidth(0, 14);
                writer.setColumnWidth(1, 14);
                writer.setColumnWidth(2, 24);
                for (int i = 3; i <= 7; i++) {
                    writer.setColumnWidth(i, 12);
                }

                writer.flush(out, true);
            } catch (Exception e) {
                writer.close();
                throw e;
            }
            return out.toByteArray();
        } catch (Exception e) {
            log.error("[Excel导出] 课程成绩单失败 courseId={}", courseId, e);
            throw new BusinessException(ResultCode.FAIL, "课程成绩单导出失败");
        }
    }

    /**
     * 导出指定课程的选课名单。
     *
     * <p>调用 {@code listCourseStudents}，与页面「选课名单」同一数据源，
     * 教师归属校验同样在下游 Service 内完成。</p>
     *
     * @param courseId 课程ID
     * @return xlsx 文件字节流
     */
    @Override
    public byte[] exportCourseSelections(Long courseId) {
        Course course = courseMapper.selectCourseDetail(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);

        log.info("[Excel导出] 选课名单 courseId={}", courseId);
        // 必须走带联表的选课名单查询：学号/姓名/班级是 non-table 字段，
        // 直接用 selectList（listCourseStudents）取记录，这三列在导出文件里会是空的。
        // pageCourseStudents 内部已做教师归属校验，无需在此重复。
        List<CourseSelection> selections = selectionService
            .pageCourseStudents(courseId, 1L, (long) MAX_EXPORT_ROWS, null, null, null)
            .getRecords();

        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ExcelWriter writer = ExcelUtil.getBigWriter();
            try {
                writer.merge(4, "选课名单");

                writer.writeCellValue(0, 2, "课程编号");
                writer.writeCellValue(1, 2, course.getCourseCode());
                writer.writeCellValue(0, 3, "课程名称");
                writer.writeCellValue(1, 3, course.getCourseName());
                writer.writeCellValue(0, 4, "选课人数");
                writer.writeCellValue(1, 4, selections.size());

                writer.setCurrentRow(6);
                writer.writeHeadRow(List.of("学号", "姓名", "班级", "选课时间", "状态"));

                for (CourseSelection s : selections) {
                    writer.writeRow(row(
                        s.getStuNo(),
                        s.getStudentName(),
                        s.getClassName(),
                        Optional.ofNullable(s.getSelectTime())
                            // LocalDateTimeUtil::format 需要额外格式参数，方法引用不匹配，
                            // 这里用 lambda 显式指定格式
                            .map(t -> LocalDateTimeUtil.format(t, DATE_TIME))
                            .orElse(""),
                        selectionStatusText(s.getStatus())
                    ));
                }

                writer.setColumnWidth(0, 14);
                writer.setColumnWidth(1, 14);
                writer.setColumnWidth(2, 24);
                writer.setColumnWidth(3, 22);
                writer.setColumnWidth(4, 12);

                writer.flush(out, true);
            } catch (Exception e) {
                writer.close();
                throw e;
            }
            return out.toByteArray();
        } catch (Exception e) {
            log.error("[Excel导出] 选课名单失败 courseId={}", courseId, e);
            throw new BusinessException(ResultCode.FAIL, "选课名单导出失败");
        }
    }

    // ==================================================================
    // 模块数据导出（与导入模板同结构，可导出后直接再导入）
    // ==================================================================

    /**
     * 按模块导出业务数据。
     *
     * <p><b>三种导出范围</b>，优先级从高到低：</p>
     * <ol>
     *   <li>勾选了记录：只导出勾选的 {@code ids}，此时忽略筛选条件；</li>
     *   <li>未勾选但筛选栏有值：导出<b>当前筛选结果</b>，与列表页同一套查询条件；</li>
     *   <li>未勾选且筛选栏全空：全量导出。</li>
     * </ol>
     *
     * <p>第二种是之前缺失的能力：用户按学期/院系筛选后点「导出全部」，
     * 拿到的却是跨学期全量数据，与页面上看到的完全不符。</p>
     *
     * <p><b>列结构严格对齐 {@link ExcelModule}</b>：导出的表头与导入模板逐列一致，
     * 关联字段（学期、院系、专业、教师）导的是<b>编码而不是 ID</b>——
     * 用户改完直接导入时，ID 在别的环境毫无意义，编码才是可移植的。</p>
     *
     * <p><b>导出有行数上限</b>（{@value #MAX_EXPORT_ROWS}）：整表导出是内存操作，
     * 不设上限会在大数据量下直接把 JVM 撑爆，且表现为「导出功能偶发挂掉」极难定位。</p>
     *
     * @param module 模块
     * @param ids    指定记录ID，为空表示不限定选中记录
     * @param query  筛选条件，为 null 或全空表示不限定筛选范围
     * @return xlsx 字节流
     */
    @Override
    public byte[] exportModule(ExcelModule module, List<Long> ids, ExcelExportQuery query) {
        List<Long> selected = ids == null ? List.of()
            : ids.stream().filter(Objects::nonNull).distinct().toList();
        boolean partial = !selected.isEmpty();
        // 勾选优先：勾了记录就只导这几条，避免「勾了 3 条却导出 300 条」的误解
        boolean filtered = !partial && query != null && query.hasAnyFilter();
        log.info("[Excel导出] 模块导出 module={}, 范围={}, 指定条数={}",
            module.getCode(), partial ? "选中" : (filtered ? "筛选" : "全量"), selected.size());

        List<List<Object>> rows = switch (module) {
            case COURSE -> courseRows(selected, partial, query);
            case STUDENT -> studentRows(selected, partial, query);
            case TEACHER -> teacherRows(selected, partial, query);
            case DEPARTMENT -> departmentRows(selected, partial, query);
            case MAJOR -> majorRows(selected, partial, query);
            case CLASSROOM -> classroomRows(selected, partial, query);
        };

        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ExcelWriter writer = ExcelUtil.getBigWriter();
            try {
                writer.merge(module.getHeaders().size() - 1, module.getTitle() + "数据导出");
                // 第 1 行留空，第 2 行起写表头与数据
                writer.setCurrentRow(2);
                writer.writeHeadRow(module.getHeaders());
                for (List<Object> dataRow : rows) {
                    writer.writeRow(dataRow);
                }
                for (int i = 0; i < module.getHeaders().size(); i++) {
                    writer.setColumnWidth(i, Math.min(40, Math.max(12,
                        module.getHeaders().get(i).length() * 4)));
                }
                writer.flush(out, true);
            } catch (Exception e) {
                writer.close();
                throw e;
            }
            return out.toByteArray();
        } catch (Exception e) {
            log.error("[Excel导出] 模块导出失败 module={}", module.getCode(), e);
            throw new BusinessException(ResultCode.FAIL, module.getTitle() + "导出失败");
        }
    }

    /**
     * 课程导出行。
     *
     * <p>列顺序：课程代码、课程名称、学期编码、院系编码、教师工号、学分、学时、
     * 课程类型、考核方式、容量、教材、课程简介。</p>
     */
    private List<List<Object>> courseRows(List<Long> ids, boolean partial, ExcelExportQuery query) {
        List<Course> courses;
        if (partial) {
            courses = courseMapper.selectBatchIds(ids);
        } else {
            // 复用列表页查询，保证「导出筛选结果」与页面看到的是同一批数据
            CourseQueryDTO condition = new CourseQueryDTO();
            condition.setPageNum(1L);
            condition.setPageSize((long) MAX_EXPORT_ROWS);
            if (query != null) {
                condition.setCourseName(query.getCourseName());
                condition.setCourseCode(query.getCourseCode());
                condition.setSemesterId(query.getSemesterId());
                condition.setDeptId(query.getDeptId());
                condition.setCourseType(query.getCourseType());
                condition.setStatus(query.getStatus());
            }
            courses = courseMapper.selectCoursePage(new Page<>(1, MAX_EXPORT_ROWS), condition).getRecords();
        }

        Map<Long, String> semesterCodes = semesterCodes(courses.stream().map(Course::getSemesterId).toList());
        Map<Long, String> deptCodes = deptCodes(courses.stream().map(Course::getDeptId).toList());
        Map<Long, String> teacherNos = teacherNos(courses.stream().map(Course::getTeacherId).toList());

        List<List<Object>> rows = new ArrayList<>(courses.size());
        for (Course c : courses) {
            rows.add(row(
                c.getCourseCode(),
                c.getCourseName(),
                semesterCodes.get(c.getSemesterId()),
                deptCodes.get(c.getDeptId()),
                teacherNos.get(c.getTeacherId()),
                c.getCredit(),
                c.getHours(),
                courseTypeText(c.getCourseType()),
                examTypeText(c.getExamType()),
                c.getMaxCapacity(),
                c.getTextbook(),
                c.getIntroduce()
            ));
        }
        return rows;
    }

    /**
     * 学生导出行。
     *
     * <p>列顺序：学号、姓名、性别、手机号、邮箱、院系编码、专业编码、班级、年级、入学年份。
     * <b>不导出初始密码</b>：密码是敏感信息，导出成明文文件后很难收回。</p>
     */
    private List<List<Object>> studentRows(List<Long> ids, boolean partial, ExcelExportQuery query) {
        // 必须走联表查询：姓名/性别/手机/邮箱在 sys_user 表，student 表没有这些列。
        // 选中导出也走这里，否则勾选后导出的姓名同样会是空的。
        boolean useFilter = !partial && query != null;
        List<Student> students = studentMapper.selectForExport(
            partial ? ids : null,
            useFilter ? query.getKeyword() : null,
            useFilter ? query.getDeptId() : null,
            useFilter ? query.getMajorId() : null,
            useFilter ? query.getGradeYear() : null,
            MAX_EXPORT_ROWS);

        Map<Long, String> deptCodes = deptCodes(students.stream().map(Student::getDeptId).toList());
        Map<Long, String> majorCodes = majorCodes(students.stream().map(Student::getMajorId).toList());

        List<List<Object>> rows = new ArrayList<>(students.size());
        for (Student s : students) {
            rows.add(row(
                s.getStuNo(),
                s.getRealName(),
                genderText(s.getGender()),
                s.getPhone(),
                s.getEmail(),
                deptCodes.get(s.getDeptId()),
                majorCodes.get(s.getMajorId()),
                s.getClassName(),
                s.getGradeYear(),
                s.getEnrollYear()
            ));
        }
        return rows;
    }

    /**
     * 教师导出行。
     *
     * <p>列顺序：工号、姓名、性别、手机号、邮箱、院系编码、职称、研究方向。</p>
     */
    private List<List<Object>> teacherRows(List<Long> ids, boolean partial, ExcelExportQuery query) {
        // 与学号同理：姓名等字段只存在于 sys_user，必须联表取
        boolean useFilter = !partial && query != null;
        List<Teacher> teachers = teacherMapper.selectForExport(
            partial ? ids : null,
            useFilter ? query.getKeyword() : null,
            useFilter ? query.getDeptId() : null,
            useFilter ? query.getTitle() : null,
            MAX_EXPORT_ROWS);

        Map<Long, String> deptCodes = deptCodes(teachers.stream().map(Teacher::getDeptId).toList());

        List<List<Object>> rows = new ArrayList<>(teachers.size());
        for (Teacher t : teachers) {
            rows.add(row(
                t.getTeacherNo(),
                t.getRealName(),
                genderText(t.getGender()),
                t.getPhone(),
                t.getEmail(),
                deptCodes.get(t.getDeptId()),
                t.getTitle(),
                t.getResearchArea()
            ));
        }
        return rows;
    }

    /**
     * 院系导出行。
     *
     * <p>列顺序：院系编码、院系名称、负责人、联系电话、描述、排序。
     * 院系是顶层组织，无关联字段需要解析。</p>
     */
    private List<List<Object>> departmentRows(List<Long> ids, boolean partial, ExcelExportQuery query) {
        String keyword = partial || query == null ? null : query.getKeyword();
        boolean hasKeyword = keyword != null && !keyword.isBlank();
        List<Department> departments = partial
            ? departmentMapper.selectBatchIds(ids)
            : departmentMapper.selectPage(new Page<>(1, MAX_EXPORT_ROWS),
                Wrappers.<Department>lambdaQuery()
                    .and(hasKeyword, w -> w
                        .like(Department::getDeptCode, keyword)
                        .or()
                        .like(Department::getDeptName, keyword))
                    .orderByAsc(Department::getId)).getRecords();

        List<List<Object>> rows = new ArrayList<>(departments.size());
        for (Department d : departments) {
            rows.add(row(
                d.getDeptCode(),
                d.getDeptName(),
                d.getDeanName(),
                d.getContactPhone(),
                d.getDescription(),
                d.getSort()
            ));
        }
        return rows;
    }

    /**
     * 专业导出行。
     *
     * <p>列顺序：专业编码、专业名称、院系编码、培养层次、学制、描述。
     * 院系导的是编码，保证导出文件在别的环境也能直接导入。</p>
     */
    private List<List<Object>> majorRows(List<Long> ids, boolean partial, ExcelExportQuery query) {
        String keyword = partial || query == null ? null : query.getKeyword();
        boolean hasKeyword = keyword != null && !keyword.isBlank();
        Long deptId = partial || query == null ? null : query.getDeptId();
        List<Major> majors = partial
            ? majorMapper.selectBatchIds(ids)
            : majorMapper.selectPage(new Page<>(1, MAX_EXPORT_ROWS),
                Wrappers.<Major>lambdaQuery()
                    .and(hasKeyword, w -> w
                        .like(Major::getMajorCode, keyword)
                        .or()
                        .like(Major::getMajorName, keyword))
                    .eq(deptId != null, Major::getDeptId, deptId)
                    .orderByAsc(Major::getId)).getRecords();

        Map<Long, String> deptCodes = deptCodes(majors.stream().map(Major::getDeptId).toList());

        List<List<Object>> rows = new ArrayList<>(majors.size());
        for (Major m : majors) {
            rows.add(row(
                m.getMajorCode(),
                m.getMajorName(),
                deptCodes.get(m.getDeptId()),
                m.getDegreeType(),
                m.getDuration(),
                m.getDescription()
            ));
        }
        return rows;
    }

    /**
     * 教室导出行。
     *
     * <p>列顺序：教室编号、楼栋、容量、教室类型、状态。</p>
     */
    private List<List<Object>> classroomRows(List<Long> ids, boolean partial, ExcelExportQuery query) {
        String keyword = partial || query == null ? null : query.getKeyword();
        boolean hasKeyword = keyword != null && !keyword.isBlank();
        List<Classroom> classrooms = partial
            ? classroomMapper.selectBatchIds(ids)
            : classroomMapper.selectPage(new Page<>(1, MAX_EXPORT_ROWS),
                Wrappers.<Classroom>lambdaQuery()
                    .and(hasKeyword, w -> w
                        .like(Classroom::getRoomNo, keyword)
                        .or()
                        .like(Classroom::getBuilding, keyword))
                    .orderByAsc(Classroom::getId)).getRecords();

        List<List<Object>> rows = new ArrayList<>(classrooms.size());
        for (Classroom r : classrooms) {
            rows.add(row(
                r.getRoomNo(),
                r.getBuilding(),
                r.getCapacity(),
                roomTypeText(r.getRoomType()),
                roomStatusText(r.getStatus())
            ));
        }
        return rows;
    }

    // ==================== 关联编码批量解析 ====================

    // 说明：以下四个方法都遵循「先收集去重 -> 一次批量查 -> 建 Map」的模式。
    // 若在循环里逐行查库，导出 N 条课程就会产生 3N 次查询，
    // 全量导出几百条时足以让接口超时。

    /** 学期 ID → 学期编码 */
    private Map<Long, String> semesterCodes(List<Long> ids) {
        List<Long> distinct = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> map = new HashMap<>();
        for (Semester s : semesterMapper.selectBatchIds(distinct)) {
            map.put(s.getId(), s.getSemesterCode());
        }
        return map;
    }

    /** 院系 ID → 院系编码 */
    private Map<Long, String> deptCodes(List<Long> ids) {
        List<Long> distinct = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> map = new HashMap<>();
        for (Department d : departmentMapper.selectBatchIds(distinct)) {
            map.put(d.getId(), d.getDeptCode());
        }
        return map;
    }

    /** 专业 ID → 专业编码 */
    private Map<Long, String> majorCodes(List<Long> ids) {
        List<Long> distinct = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> map = new HashMap<>();
        for (Major m : majorMapper.selectBatchIds(distinct)) {
            map.put(m.getId(), m.getMajorCode());
        }
        return map;
    }

    /** 教师 ID → 工号 */
    private Map<Long, String> teacherNos(List<Long> ids) {
        List<Long> distinct = ids.stream().filter(Objects::nonNull).distinct().toList();
        if (distinct.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> map = new HashMap<>();
        for (Teacher t : teacherMapper.selectBatchIds(distinct)) {
            map.put(t.getId(), t.getTeacherNo());
        }
        return map;
    }

    // ==================== 反向枚举文本 ====================
    // 这些映射必须与 ExcelImportServiceImpl 的正向映射严格互逆，
    // 否则「导出 -> 导入」会失败。改动任一侧都要同步另一侧。

    /** 课程类型：REQUIRED→必修 / ELECTIVE→选修 / PUBLIC→公选 */
    private String courseTypeText(String value) {
        if (value == null) {
            return "";
        }
        return switch (value) {
            case Constants.COURSE_TYPE_REQUIRED -> "必修";
            case Constants.COURSE_TYPE_ELECTIVE -> "选修";
            case Constants.COURSE_TYPE_PUBLIC -> "公选";
            default -> value;
        };
    }

    /** 考核方式：CHECK→考查，其余按考试 */
    private String examTypeText(String value) {
        return "CHECK".equals(value) ? "考查" : "考试";
    }

    /** 性别：1→男 / 2→女 / 其它为空（未知） */
    private String genderText(Integer gender) {
        if (gender == null) {
            return "";
        }
        if (gender == 1) {
            return "男";
        }
        if (gender == 2) {
            return "女";
        }
        return "";
    }

    /** 教室类型：MULTIMEDIA→多媒体 / LAB→实验室 / GYM→体育馆 / 其它普通 */
    private String roomTypeText(String value) {
        if (value == null) {
            return "普通";
        }
        return switch (value) {
            case "MULTIMEDIA" -> "多媒体";
            case "LAB" -> "实验室";
            case "GYM" -> "体育馆";
            default -> "普通";
        };
    }

    /** 教室状态：1→可用 / 0→停用 */
    private String roomStatusText(Integer status) {
        if (status == null) {
            return "";
        }
        return status == 1 ? "可用" : "停用";
    }

    /**
     * 构造数据行。
     *
     * <p><b>为什么不能用 {@code List.of(...)}</b>：{@code List.of} 是
     * <b>不允许 null 元素</b>的不可变集合，遇到 null 会立即抛
     * {@code NullPointerException}。而学生姓名、班级、平时成绩等字段在
     * 数据不完整（学生已删除、成绩未录入）时确实可能为 null，
     * 这会让整份导出直接 500 —— 且只在恰好有脏数据时才复现，很难排查。</p>
     *
     * <p>{@code Arrays.asList} 允许 null，Hutool 会将其写成空单元格。</p>
     */
    private static List<Object> row(Object... cells) {
        return Arrays.asList(cells);
    }

    /**
     * 成绩状态文本。
     *
     * <p>用 {@code if} 而非 {@code switch}：{@code Constants.GRADE_STATUS_*}
     * 是 {@code Integer}（包装类型），不是编译期常量，
     * 不能用作 {@code switch} 的 case 标签。</p>
     *
     * <p>未知状态返回「未知」而不是空串：导出表格里出现空单元格容易被误认为漏数据。</p>
     */
    private String gradeStatusText(Integer status) {
        if (status == null) {
            return "";
        }
        if (status == Constants.GRADE_STATUS_DRAFT) {
            return "草稿";
        }
        if (status == Constants.GRADE_STATUS_PUBLISHED) {
            return "已发布";
        }
        if (status == Constants.GRADE_STATUS_ARCHIVED) {
            return "已归档";
        }
        return "未知";
    }

    /**
     * 选课状态文本（0 已退选 / 1 已选课 / 2 已修完）。
     *
     * <p>这里用字面量而非 {@code Constants}：导出表格是给人看的，
     * 状态含义稳定，且需与前端展示文案保持一致。</p>
     */
    private String selectionStatusText(Integer status) {
        if (status == null) {
            return "";
        }
        if (status == 0) {
            return "已退选";
        }
        if (status == 1) {
            return "已选课";
        }
        if (status == 2) {
            return "已修完";
        }
        return "未知";
    }
}
