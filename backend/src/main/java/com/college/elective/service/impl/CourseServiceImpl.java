package com.college.elective.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.college.elective.common.BusinessException;
import com.college.elective.common.Constants;
import com.college.elective.common.PageResult;
import com.college.elective.common.Pages;
import com.college.elective.common.ScheduleConflictUtils;
import com.college.elective.common.ResultCode;
import com.college.elective.dto.CourseDTO;
import com.college.elective.dto.CourseQueryDTO;
import com.college.elective.dto.CourseScheduleDTO;
import com.college.elective.entity.Classroom;
import com.college.elective.entity.Course;
import com.college.elective.entity.CourseSchedule;
import com.college.elective.entity.CourseSelection;
import com.college.elective.entity.Student;
import com.college.elective.entity.SysUser;
import com.college.elective.entity.Teacher;
import com.college.elective.mapper.ClassroomMapper;
import com.college.elective.mapper.CourseGradeMapper;
import com.college.elective.mapper.CourseMapper;
import com.college.elective.mapper.CourseScheduleMapper;
import com.college.elective.mapper.CourseSelectionMapper;
import com.college.elective.mapper.DepartmentMapper;
import com.college.elective.mapper.StudentMapper;
import com.college.elective.mapper.SysUserMapper;
import com.college.elective.mapper.TeacherMapper;
import com.college.elective.security.LoginUser;
import com.college.elective.security.SecurityUtils;
import com.college.elective.service.CourseService;
import com.college.elective.service.SemesterService;
import com.college.elective.vo.StatisticsVO;
import com.college.elective.vo.TimetableVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 课程服务实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CourseServiceImpl extends ServiceImpl<CourseMapper, Course> implements CourseService {

    private final CourseScheduleMapper scheduleMapper;
    private final CourseSelectionMapper selectionMapper;
    /** 学期服务：获取当前学期，课程查询与统计均以其为基准 */
    private final SemesterService semesterService;
    private final TeacherMapper teacherMapper;
    private final StudentMapper studentMapper;
    private final SysUserMapper userMapper;
    private final ClassroomMapper classroomMapper;
    private final DepartmentMapper departmentMapper;

    /** 成绩 Mapper：统计成绩分布（首页看板用，全校已录入成绩的分段人数） */
    private final CourseGradeMapper gradeMapper;

    private static final Map<Integer, String> DAY_TEXTS = Map.of(
        1, "周一", 2, "周二", 3, "周三", 4, "周四",
        5, "周五", 6, "周六", 7, "周日");

    /**
     * 分页查询课程（管理端 / 通用）。
     *
     * <p>在拦截器层归一化之外，这里再显式归一化一次：本方法要把
     * {@code current/size} 回显给前端，若直接用原始入参构造 {@code Page}，
     * 前端分页器会收到 {@code pageSize=-1} 这类非法值。</p>
     *
     * @param query 查询条件（学期、院系、教师、关键字、状态等）
     */
    @Override
    public PageResult<Course> pageCourses(CourseQueryDTO query) {
        // 分页插件已统一收敛越界参数，此处再归一化一次，保证返回体里的 current/size 与预期一致
        query.setPageNum(Pages.pageNum(query.getPageNum()));
        query.setPageSize(Pages.pageSize(query.getPageSize()));
        IPage<Course> page = baseMapper.selectCoursePage(new Page<>(query.getPageNum(), query.getPageSize()), query);
        fillRemainingCapacity(page.getRecords());
        fillScheduleText(page.getRecords());
        return PageResult.of(page);
    }

    /**
     * 批量回填课程的排课文本。
     *
     * <p>列表接口必须带出 {@code scheduleText}，否则前端卡片只能显示「暂未排课」，
     * 即使排课数据已经存在也会被误判为没排课。这里一次性按课程ID批量查询，
     * 避免逐条查排课造成 N+1。</p>
     *
     * @param courses 课程列表，允许为 {@code null} 或空集合
     */
    private void fillScheduleText(List<Course> courses) {
        if (courses == null || courses.isEmpty()) {
            return;
        }
        List<Long> courseIds = courses.stream().map(Course::getId).collect(Collectors.toList());
        Map<Long, List<CourseSchedule>> schedulesByCourse = scheduleMapper.selectByCourseIds(courseIds, null)
                .stream()
                .collect(Collectors.groupingBy(CourseSchedule::getCourseId));
        for (Course course : courses) {
            course.setScheduleText(buildScheduleText(schedulesByCourse.get(course.getId())));
        }
    }

    /**
     * 回填课程剩余名额。
     *
     * <p>本分支只保留「志愿 + 抽签」，名额在抽签阶段一次性写定，
     * 运行期不存在抢占扣减，因此余量直接按数据库口径计算：
     * {@code max_capacity - selected_count}，并用 {@code Math.max(..., 0)} 兜底避免负数。</p>
     *
     * <p>不再维护 Redis 容量缓存的原因：抽签模式没有并发扣减，
     * 一份缓存只会带来「缓存与库不一致」的口径漂移风险，而无法带来性能收益。</p>
     *
     * <p><b>调用场景</b>：{@link #pageCourses}（列表逐条回填）、
     * {@link #getCourseDetail}（详情单条回填）。</p>
     *
     * @param courses 待回填余量的课程列表，允许为 {@code null} 或空集合
     */
    private void fillRemainingCapacity(List<Course> courses) {
        if (courses == null || courses.isEmpty()) {
            return;
        }
        for (Course course : courses) {
            int maxCapacity = course.getMaxCapacity() == null ? 0 : course.getMaxCapacity();
            int selected = course.getSelectedCount() == null ? 0 : course.getSelectedCount();
            course.setRemainingCapacity(Math.max(maxCapacity - selected, 0));
        }
    }

    /**
     * 查询课程详情（含排课列表与排课文本）。
     *
     * <p>一次性把排课装入返回体，避免前端为「课程详情」再发一次排课请求。
     * {@code scheduleText} 是给列表/卡片直接展示用的拼接串
     * （如「周一 第1-2节 A栋101；周三 第3-4节 B栋205」），
     * 前端仍需结构化数据时用 {@code schedules}。</p>
     *
     * @param id 课程ID
     * @return 课程详情
     */
    @Override
    public Course getCourseDetail(Long id) {
        Course course = baseMapper.selectCourseDetail(id);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        List<CourseSchedule> schedules = scheduleMapper.selectByCourseId(id);
        course.setSchedules(schedules);
        course.setScheduleText(buildScheduleText(schedules));
        fillRemainingCapacity(List.of(course));
        return course;
    }

    /**
     * 把排课列表拼成一句可直接展示的文本。
     *
     * <p>无排课时返回「暂无排课」而不是空串：列表页出现空白容易被理解为
     * 「数据没加载出来」，明确告知「没有排课」更符合实际语义。</p>
     *
     * <p>星期未知时回退「待定」，楼栋/房间为空时按空串拼接，
     * 保证线上课（无教室）也能正常展示成「周一 第1-2节 」而不是 NPE。</p>
     *
     * @param schedules 排课列表，可为 {@code null}
     * @return 拼接后的排课文本
     */
    private String buildScheduleText(List<CourseSchedule> schedules) {
        if (schedules == null || schedules.isEmpty()) {
            return "暂无排课";
        }
       //周一 第1-2节 A栋101；周三 第3-4节 B栋205
        return schedules.stream()
                .map(s -> String.format("%s 第%d-%d节 %s",
                        DAY_TEXTS.getOrDefault(s.getDayOfWeek(), "待定"),// 周一
                        s.getStartSection(),// 1
                        s.getEndSection(),// 2
                        StrUtil.blankToDefault(s.getBuilding(), "") + StrUtil.blankToDefault(s.getRoomNo(), "")))// A栋101
                .collect(Collectors.joining("；"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long createCourse(CourseDTO dto) {
        // 学期为必填项：课程归属学期是排课、选课与统计的关联依据。
        // 此处显式校验，避免依赖 DTO 上的注解校验被绕过时创建出无学期的课程
        BusinessException.throwIf(dto.getSemesterId() == null, ResultCode.PARAM_ERROR, "所属学期不能为空");

        // 数值字段同样在服务层兜底：Excel 导入、内部调用不经过 Controller 的 @Valid，
        // 只靠 DTO 注解会插入「学分 0 / 学时 0 / 容量 0」的脏课程
        BusinessException.throwIf(dto.getCredit() == null
                        || dto.getCredit().compareTo(new BigDecimal("0.5")) < 0,
                ResultCode.PARAM_ERROR, "学分不能小于 0.5");
        BusinessException.throwIf(dto.getHours() == null || dto.getHours() < 1,
                ResultCode.PARAM_ERROR, "总学时必须大于 0");
        BusinessException.throwIf(dto.getMaxCapacity() == null || dto.getMaxCapacity() < 1,
                ResultCode.PARAM_ERROR, "课程容量必须大于 0");

        validateCourseCodeUnique(dto.getCourseCode(), dto.getSemesterId(), null);
        validateScheduleConflict(dto);

        Course course = new Course();
        copyProperties(dto, course);
        course.setSelectedCount(0);
        course.setVersion(0);
        course.setSelectable(dto.getSelectable() == null ? 1 : dto.getSelectable());
        course.setStatus(dto.getStatus() == null ? Constants.COURSE_STATUS_NORMAL : dto.getStatus());
        course.setExamType(StrUtil.blankToDefault(dto.getExamType(), "EXAM"));
        save(course);

        saveSchedules(course.getId(), course.getSemesterId(), dto.getSchedules());

        log.info("新增课程成功: {} ({})", course.getCourseName(), course.getCourseCode());
        return course.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateCourse(CourseDTO dto) {
        BusinessException.throwIf(dto.getId() == null, ResultCode.PARAM_ERROR, "课程ID不能为空");
        Course exist = getById(dto.getId());
        BusinessException.throwIf(exist == null, ResultCode.COURSE_NOT_FOUND);

        // 未传学期时沿用库中记录，保证唯一性校验与后续写入使用同一学期
        Long semesterId = dto.getSemesterId() != null ? dto.getSemesterId() : exist.getSemesterId();

        validateCourseCodeUnique(dto.getCourseCode(), semesterId, dto.getId());
        validateScheduleConflict(dto);

        // 容量不允许小于已选人数（在册口径：已选课 1 + 已修完 2）
        Long selectedCount = selectionMapper.selectCount(Wrappers.<CourseSelection>lambdaQuery()
                .eq(CourseSelection::getCourseId, dto.getId())
                .in(CourseSelection::getStatus, Constants.SELECTION_SELECTED, Constants.SELECTION_FINISHED));
        long selected = selectedCount == null ? 0L : selectedCount;

        // Service 层自行校验容量非空：Controller 上的 @NotNull 只覆盖经过该 Controller 的请求，
        // 直接解引用会在其它入口（定时任务、内部调用、新增 Controller）退化为 NPE → 500
        Integer maxCapacityValue = dto.getMaxCapacity();
        BusinessException.throwIf(maxCapacityValue == null, ResultCode.PARAM_ERROR, "课程容量不能为空");
        int maxCapacity = maxCapacityValue;
        if (maxCapacity < selected) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "课程容量不能小于已选人数（当前已选 " + selected + " 人）");
        }

        Course course = new Course();
        copyProperties(dto, course);
        course.setId(dto.getId());
        course.setVersion(exist.getVersion());
        course.setSelectedCount((int) selected);
        // 乐观锁命中冲突时 updateById 返回 false（影响行数为 0）。
        // 若不检查，接口会返回成功但数据没变，管理员只能靠「刷新后发现没改」察觉
        BusinessException.throwIf(!updateById(course), ResultCode.DATA_CONFLICT);

        // 重建排课：排课依赖 semester_id 关联学期，若写入 null，
        // 将导致按学期查询课表时丢失该课程的排课，故统一使用上方解析出的学期
        if (dto.getSchedules() != null) {
            scheduleMapper.delete(Wrappers.<CourseSchedule>lambdaQuery()
                    .eq(CourseSchedule::getCourseId, dto.getId()));
            saveSchedules(dto.getId(), semesterId, dto.getSchedules());
        }

        log.info("修改课程成功: id={}, {}", dto.getId(), dto.getCourseName());
    }

    /**
     * 将 DTO 中的字段复制到课程实体。
     *
     * <p>{@code semesterId} 仅在 DTO 显式传入时覆盖：学期是排课、选课与统计的关联依据，
     * 若被置为 {@code null}，会导致按学期查询时该课程及其排课整体消失。
     * 此处的处理方式与 {@code selectable}、{@code status} 保持一致，
     * 未传的字段一律保留原值。</p>
     *
     * @param dto    课程请求参数
     * @param course 待写入的课程实体，新增时为空对象，修改时为待更新对象
     */
    private void copyProperties(CourseDTO dto, Course course) {
        course.setCourseCode(dto.getCourseCode());
        course.setCourseName(dto.getCourseName());
        if (dto.getSemesterId() != null) {
            course.setSemesterId(dto.getSemesterId());
        }
        course.setDeptId(dto.getDeptId());
        course.setTeacherId(dto.getTeacherId());
        course.setCredit(dto.getCredit());
        course.setHours(dto.getHours());
        course.setCourseType(dto.getCourseType());
        course.setExamType(dto.getExamType());
        course.setMaxCapacity(dto.getMaxCapacity());
        course.setTextbook(dto.getTextbook());
        course.setIntroduce(dto.getIntroduce());
        if (dto.getSelectable() != null) {
            course.setSelectable(dto.getSelectable());
        }
        if (dto.getStatus() != null) {
            course.setStatus(dto.getStatus());
        }
    }

    /**
     * 批量写入课程排课记录。
     *
     * <p>逐个 {@code insert} 而非 {@code saveBatch}：排课条数通常只有 1~3 条，
     * 批处理的准备开销反而更大。</p>
     *
     * <p>星期/节次由 {@code validateScheduleField} 与冲突校验保证合法，
     * 此处只兜默认值：起始周 1、结束周 16、周类型「全周」。
     * 空列表直接返回，表示「本次不排课」，不抛异常。</p>
     *
     * @param courseId   课程ID
     * @param semesterId 学期ID，随课程冗余写入便于按学期查排课
     * @param schedules  排课列表，可为 {@code null}
     */
    private void saveSchedules(Long courseId, Long semesterId, List<CourseScheduleDTO> schedules) {
        if (schedules == null || schedules.isEmpty()) {
            return;
        }
        for (CourseScheduleDTO dto : schedules) {
            CourseSchedule schedule = new CourseSchedule();
            schedule.setCourseId(courseId);
            schedule.setSemesterId(semesterId);
            schedule.setClassroomId(dto.getClassroomId());
            schedule.setDayOfWeek(dto.getDayOfWeek());
            schedule.setStartSection(dto.getStartSection());
            schedule.setEndSection(dto.getEndSection());
            schedule.setStartWeek(dto.getStartWeek() == null ? 1 : dto.getStartWeek());
            schedule.setEndWeek(dto.getEndWeek() == null ? 16 : dto.getEndWeek());
            schedule.setWeekType(StrUtil.blankToDefault(dto.getWeekType(), Constants.WEEK_TYPE_ALL));
            scheduleMapper.insert(schedule);
        }
    }

    /**
     * 校验「同一学期内课程编号唯一」。
     *
     * <p>唯一范围是「学期 + 课程编号」而不是全局：同一门课在不同学期应该
     * 是两条记录，全局唯一会让课程无法跨学期复用编号。</p>
     *
     * @param courseCode 课程编号
     * @param semesterId 学期ID
     * @param excludeId  修改时排除自身ID，新增时传 {@code null}
     */
    private void validateCourseCodeUnique(String courseCode, Long semesterId, Long excludeId) {
        Long count = baseMapper.selectCount(Wrappers.<Course>lambdaQuery()
                .eq(Course::getCourseCode, courseCode)
                .eq(Course::getSemesterId, semesterId)
                .ne(excludeId != null, Course::getId, excludeId));
        BusinessException.throwIf(count != null && count > 0, ResultCode.DATA_ALREADY_EXISTS,
                "同一学期下课程编号 " + courseCode + " 已存在");
    }

    /**
     * 排课冲突校验入口（新增与修改课程共用）。
     *
     * <p>四步的顺序是有意安排的，颠倒会报出误导性的错误：</p>
     * <ol>
     *   <li><b>先校验字段合法性</b>：若先判重叠，非法区间（如开始节次大于结束节次）
     *       会先触发「时段重叠」，把真正的问题（字段填错）掩盖掉；</li>
     *   <li><b>再判课程内部重叠</b>：同一门课自己的多个时段不能撞车；</li>
     *   <li><b>最后判教师 / 教室冲突</b>：先一次性预取该学期相关排课再内存比对，
     *       避免在时段循环里逐条查库造成 N+1；</li>
     *   <li><b>教室容量单独校验</b>：容量不足是业务约束而非「冲突」，
     *       不能只记录警告后放过，否则课程能保存但学生坐不下。</li>
     * </ol>
     *
     * <p>区间交叉的统一判定在 {@code ScheduleConflictUtils.isConflict}，
     * 本类只负责编排顺序，不要在别处另写一套重叠逻辑。</p>
     */
    @Override
    public void validateScheduleConflict(CourseDTO dto) {
        List<CourseScheduleDTO> list = dto.getSchedules();
        if (list == null || list.isEmpty()) {
            return;
        }

        // 1. 先校验字段合法性，保证后续区间比较基于合法数据，
        //    否则非法区间（如开始节次大于结束节次）会先触发重叠报错，掩盖真实问题
        for (int i = 0; i < list.size(); i++) {
            validateScheduleField(list.get(i), i);
        }

        // 2. 课程内部多条排课之间不允许重叠
        for (int i = 0; i < list.size(); i++) {
            for (int j = i + 1; j < list.size(); j++) {
                if (ScheduleConflictUtils.isConflict(list.get(i), list.get(j))) {
                    throw new BusinessException(ResultCode.SELECTION_CONFLICT,
                            "排课时段存在重叠，请检查第 " + (i + 1) + " 条与第 " + (j + 1) + " 条排课");
                }
            }
        }

        // 3. 教师与教室冲突：一次性取出该学期相关排课，在内存中比对，
        //    避免在循环内逐条查询造成 N+1
        List<CourseSchedule> existing = loadExistingSchedules(dto);
        for (int i = 0; i < list.size(); i++) {
            CourseScheduleDTO schedule = list.get(i);
            checkTeacherConflict(dto, schedule, existing);
            checkClassroomConflict(dto, schedule, existing);
        }

        // 4. 教室容量校验：容量不足属于业务约束，不能仅记录警告后放过，
        //    否则排课可保存但学生无法容纳
        checkClassroomCapacity(dto, list);
    }

    /**
     * 校验单条排课的字段合法性。
     *
     * @param schedule 排课参数
     * @param index    在列表中的下标，用于定位报错位置
     */
    private void validateScheduleField(CourseScheduleDTO schedule, int index) {
        String position = "第 " + (index + 1) + " 条排课：";
        BusinessException.throwIf(schedule.getDayOfWeek() == null, ResultCode.PARAM_ERROR,
                position + "请选择上课星期");
        BusinessException.throwIf(schedule.getStartSection() == null || schedule.getEndSection() == null,
                ResultCode.PARAM_ERROR, position + "请填写起止节次");
        BusinessException.throwIf(schedule.getStartSection() > schedule.getEndSection(),
                ResultCode.PARAM_ERROR, position + "开始节次不能大于结束节次");

        int startWeek = schedule.getStartWeek() == null
                ? ScheduleConflictUtils.DEFAULT_START_WEEK : schedule.getStartWeek();
        int endWeek = schedule.getEndWeek() == null
                ? ScheduleConflictUtils.DEFAULT_END_WEEK : schedule.getEndWeek();
        BusinessException.throwIf(startWeek > endWeek, ResultCode.PARAM_ERROR,
                position + "起始周不能大于结束周");
    }

    /**
     * 加载与本次排课相关的既有排课记录，供冲突比对使用。
     *
     * <p>按教师与教室两个维度分别查询一次，替代原先在循环内逐条统计的做法。
     * 更新课程时需排除自身记录（{@code dto.getId()}）。</p>
     *
     * @param dto 课程参数
     * @return 该学期内与本次排课涉及同一教师或同一教室的排课记录
     */
    private List<CourseSchedule> loadExistingSchedules(CourseDTO dto) {
        if (dto.getSemesterId() == null) {
            return Collections.emptyList();
        }
        Set<Long> classroomIds = dto.getSchedules().stream()
                .map(CourseScheduleDTO::getClassroomId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        return scheduleMapper.selectRelatedSchedules(dto.getSemesterId(), dto.getTeacherId(),
                classroomIds.isEmpty() ? null : classroomIds, dto.getId());
    }

    /**
     * 校验教师在该时段是否已有其他排课。
     */
    private void checkTeacherConflict(CourseDTO dto, CourseScheduleDTO schedule,
                                      List<CourseSchedule> existing) {
        if (dto.getTeacherId() == null) {
            return;
        }
        boolean conflict = existing.stream().anyMatch(item ->
                Objects.equals(item.getTeacherId(), dto.getTeacherId())
                        && ScheduleConflictUtils.isConflict(schedule, item));
        BusinessException.throwIf(conflict, ResultCode.SELECTION_CONFLICT,
                "教师在该时段已有其他排课，请调整上课时间");
    }

    /**
     * 校验教室在该时段是否已被占用。
     */
    private void checkClassroomConflict(CourseDTO dto, CourseScheduleDTO schedule,
                                        List<CourseSchedule> existing) {
        if (schedule.getClassroomId() == null) {
            return;
        }
        boolean conflict = existing.stream().anyMatch(item ->
                Objects.equals(item.getClassroomId(), schedule.getClassroomId())
                        && ScheduleConflictUtils.isConflict(schedule, item));
        BusinessException.throwIf(conflict, ResultCode.SELECTION_CONFLICT,
                "该教室在此时段已被占用，请更换教室或调整时间");
    }

    /**
     * 校验所选教室容量是否满足课程容量要求。
     *
     * <p>教室容量小于课程容量时拒绝保存：若仅记录警告，课程虽可排课，
     * 但选课阶段将出现学生无法容纳的问题。</p>
     *
     * @param dto  课程参数
     * @param list 排课列表
     */
    private void checkClassroomCapacity(CourseDTO dto, List<CourseScheduleDTO> list) {
        if (dto.getMaxCapacity() == null) {
            return;
        }
        // 同一教室可能被多个时段复用，先收集去重，一次性查询
        Set<Long> classroomIds = list.stream()
                .map(CourseScheduleDTO::getClassroomId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (classroomIds.isEmpty()) {
            return;
        }

        Map<Long, Classroom> classroomMap = classroomMapper.selectBatchIds(classroomIds).stream()
                .collect(Collectors.toMap(Classroom::getId, Function.identity(), (a, b) -> a));
        for (Long classroomId : classroomIds) {
            Classroom classroom = classroomMap.get(classroomId);
            if (classroom == null) {
                continue;
            }
            BusinessException.throwIf(classroom.getCapacity() != null
                            && classroom.getCapacity() < dto.getMaxCapacity(),
                    ResultCode.PARAM_ERROR,
                    "教室「" + StrUtil.blankToDefault(classroom.getRoomNo(), String.valueOf(classroomId))
                            + "」容量为 " + classroom.getCapacity()
                            + "，小于课程容量 " + dto.getMaxCapacity() + "，请更换教室或调整课程容量");
        }
    }



    /**
     * 删除课程（有学生选课时拒绝，避免「课没了、记录还在」）。
     *
     * <p><b>为什么删除前要改写课程编号</b>：{@code (course_code, semester_id)} 上有唯一索引，
     * 逻辑删除只是把 {@code deleted} 置 1，索引项仍然存在——不改写编号的话，
     * 同一学期永远无法再创建同编号的课程。这里把编号改成
     * {@code #D{id}#原编号}（超出 30 字符截断，主键在前保证唯一），
     * 既能释放唯一键，又能从墓碑值反查原名。请勿把它"优化"掉。</p>
     *
     * <p>删除顺序：先改写编号释放唯一键 → 再逻辑删除课程 → 最后物理删除排课，
     * 全部在同一事务内，避免出现「课程已删但排课残留」。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteCourse(Long id) {
        Course course = getById(id);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);

        Long selectedCount = selectionMapper.selectCount(Wrappers.<CourseSelection>lambdaQuery()
                .eq(CourseSelection::getCourseId, id)
                .in(CourseSelection::getStatus, Constants.SELECTION_SELECTED, Constants.SELECTION_FINISHED));
        if (selectedCount != null && selectedCount > 0) {
            throw new BusinessException(ResultCode.OPERATION_FORBIDDEN,
                    "该课程已有 " + selectedCount + " 名学生选课，请先结课或下架，不能直接删除");
        }

        // 逻辑删除后唯一键 (course_code, semester_id) 仍被占用：
        // 若不改写编号，同一学期永远无法再创建同编号课程。
        // 墓碑值带主键，天然唯一；列上限 30，超出时截断（主键在前，唯一性不受影响）。
        String tombstone = "#D" + id + "#" + course.getCourseCode();
        Course rename = new Course();
        rename.setId(id);
        rename.setCourseCode(tombstone.length() > 30 ? tombstone.substring(0, 30) : tombstone);
        updateById(rename);

        removeById(id);
        scheduleMapper.delete(Wrappers.<CourseSchedule>lambdaQuery()
                .eq(CourseSchedule::getCourseId, id));

        // 清理课程详情缓存（余量与已选集合已不再缓存，无需处理）

        log.info("删除课程成功: id={}, {}", id, course.getCourseName());
    }

    /**
     * 变更课程状态（0 已结课 / 1 正常 / 2 已下架）。
     *
     * <p>只更新 {@code status} 一个字段，用最小更新对象写库，
     * 避免把并发修改的其它字段一起覆盖回去。</p>
     *
     * <p>状态取值范围在服务层校验，而不是只靠前端下拉：
     * 非法值落库后，课程列表的所有 {@code status} 判断都会失效。</p>
     *
     * @param id     课程ID
     * @param status 目标状态
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, Integer status) {
        BusinessException.throwIf(status == null, ResultCode.PARAM_ERROR, "状态不能为空");
        if (status < 0 || status > 2) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "非法的课程状态");
        }
        Course course = getById(id);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);

        Course update = new Course();
        update.setId(id);
        update.setStatus(status);
        updateById(update);
        log.info("课程状态变更: id={}, status={}", id, status);
    }

    /**
     * 查询课程的全部排课记录。
     *
     * <p>不做权限校验，因为排课信息本身是公开的（学生选课前必须看得到上课时间）；
     * 涉及学生名单等敏感数据时才需要校验归属。</p>
     *
     * @param courseId 课程ID
     * @return 排课列表，无排课时为空集合
     */
    @Override
    public List<CourseSchedule> listSchedules(Long courseId) {
        return scheduleMapper.selectByCourseId(courseId);
    }

    /**
     * 查询指定课程的选课记录（仅返回已选状态的记录）。
     *
     * <p>该接口为轻量级列表，仅返回选课记录本身，不含学生姓名等关联信息，
     * 适用于需要课程学生ID集合的内部调用；如需展示名单请使用分页接口。</p>
     *
     * <p>访问权限：管理员不受限，教师仅能查询本人授课的课程。</p>
     *
     * @param courseId 课程ID
     * @return 该课程的选课记录列表
     */
    @Override
    public List<CourseSelection> listCourseStudents(Long courseId) {
        Course course = getById(courseId);
        BusinessException.throwIf(course == null, ResultCode.COURSE_NOT_FOUND);
        checkCourseAccess(course);
        return selectionMapper.selectList(Wrappers.<CourseSelection>lambdaQuery()
                .eq(CourseSelection::getCourseId, courseId)
                .in(CourseSelection::getStatus, Constants.SELECTION_SELECTED, Constants.SELECTION_FINISHED));
    }

    /**
     * 校验当前用户是否有权访问指定课程的数据。
     *
     * <p>管理员不受限；教师仅能访问自己授课的课程。越权统一返回
     * {@link ResultCode#NOT_COURSE_TEACHER}（4004），与成绩单接口保持同一口径：
     * 2007 表示「角色本身无权做这类操作」，无法区分「不是这门课的教师」。</p>
     *
     * @param course 课程实体
     */
    private void checkCourseAccess(Course course) {
        LoginUser loginUser = SecurityUtils.getLoginUser();
        if (loginUser.isAdmin()) {
            return;
        }
        BusinessException.throwIf(!loginUser.isTeacher()
                        || loginUser.getTeacherId() == null
                        || !Objects.equals(course.getTeacherId(), loginUser.getTeacherId()),
                ResultCode.NOT_COURSE_TEACHER);
    }

    // ==================================================================
    //  课表
    // ==================================================================

    /**
     * 查询学生的课表（按排课时段展开）。
     *
     * <p>返回的是「一个排课时段一条记录」，不是「一门课一条」：
     * 一门课若周三、周五各上一次，就会返回两条，前端按星期-节次网格渲染。
     * 因此 {@code courseMap} 要按 {@code courseId} 回查课程信息，避免重复查询。</p>
     *
     * <p>学期为空时回退当前学期；连当前学期都没设置则返回空列表，
     * 不抛异常——「还没设置学期」是配置状态，不是错误。</p>
     *
     * <p>只统计 {@code status=SELECTED} 的选课记录：已退选的课程不应出现在课表上。
     * 三处批量查询（课程、教师名、排课）都是为了避免 N+1。</p>
     *
     * @param studentId  学生ID
     * @param semesterId 学期ID，为空取当前学期
     * @return 课表条目列表
     */
    @Override
    public List<TimetableVO> getStudentTimetable(Long studentId, Long semesterId) {
        Long effectiveSemester = semesterId != null ? semesterId : semesterService.getCurrentSemesterId();
        if (effectiveSemester == null) {
            return Collections.emptyList();
        }

        List<CourseSelection> selections = selectionMapper.selectList(Wrappers.<CourseSelection>lambdaQuery()
                .eq(CourseSelection::getStudentId, studentId)
                .eq(CourseSelection::getSemesterId, effectiveSemester)
                .eq(CourseSelection::getStatus, Constants.SELECTION_SELECTED));
        if (selections.isEmpty()) {
            return Collections.emptyList();
        }

        Map<Long, CourseSelection> selectionMap = selections.stream()
                .collect(Collectors.toMap(CourseSelection::getCourseId, Function.identity(), (a, b) -> a));
        List<Long> courseIds = new ArrayList<>(selectionMap.keySet());
        List<CourseSchedule> schedules = scheduleMapper.selectByCourseIds(courseIds, effectiveSemester);

        // 课程与教师姓名一次性查出，避免在循环内逐条查询造成 N+1
        Map<Long, Course> courseMap = loadCourses(courseIds);
        Map<Long, String> teacherNameMap = loadTeacherNames(courseMap.values());

        List<TimetableVO> result = new ArrayList<>(schedules.size());
        for (CourseSchedule schedule : schedules) {
            Course course = courseMap.get(schedule.getCourseId());
            result.add(toTimetableVO(schedule, course, selectionMap.get(schedule.getCourseId()),
                    resolveTeacherName(course, teacherNameMap)));
        }
        return result;
    }

    /**
     * 查询教师的授课课表。
     *
     * <p>与 {@link #getStudentTimetable} 结构相同，区别是不需要选课记录
     * （教师授课即可见，无「已选状态」概念），因此 {@code selection} 传 {@code null}。</p>
     *
     * <p>只查本学期该教师的课程，不按课程状态过滤：已结课/已下架课程
     * 仍在学期内时也应出现在历史课表里。</p>
     *
     * @param teacherId  教师ID
     * @param semesterId 学期ID，为空取当前学期
     * @return 课表条目列表
     */
    @Override
    public List<TimetableVO> getTeacherTimetable(Long teacherId, Long semesterId) {
        Long effectiveSemester = semesterId != null ? semesterId : semesterService.getCurrentSemesterId();
        if (effectiveSemester == null) {
            return Collections.emptyList();
        }
        List<Course> courses = baseMapper.selectList(Wrappers.<Course>lambdaQuery()
                .eq(Course::getTeacherId, teacherId)
                .eq(Course::getSemesterId, effectiveSemester));
        if (courses.isEmpty()) {
            return Collections.emptyList();
        }

        Map<Long, Course> courseMap = courses.stream()
                .collect(Collectors.toMap(Course::getId, Function.identity(), (a, b) -> a));
        List<CourseSchedule> schedules = scheduleMapper.selectByCourseIds(
                new ArrayList<>(courseMap.keySet()), effectiveSemester);
        Map<Long, String> teacherNameMap = loadTeacherNames(courseMap.values());

        List<TimetableVO> result = new ArrayList<>(schedules.size());
        for (CourseSchedule schedule : schedules) {
            Course course = courseMap.get(schedule.getCourseId());
            result.add(toTimetableVO(schedule, course, null, resolveTeacherName(course, teacherNameMap)));
        }
        return result;
    }

    /**
     * 批量查询课程，返回 课程ID → 课程 的映射。
     *
     * @param courseIds 课程ID列表
     * @return 课程映射；入参为空时返回空 Map
     */
    private Map<Long, Course> loadCourses(Collection<Long> courseIds) {
        if (courseIds == null || courseIds.isEmpty()) {
            return Collections.emptyMap();
        }
        return baseMapper.selectBatchIds(courseIds).stream()
                .collect(Collectors.toMap(Course::getId, Function.identity(), (a, b) -> a));
    }

    /**
     * 批量查询教师姓名，返回 教师ID → 姓名 的映射。
     *
     * <p>课程的 {@code teacher_name} 为冗余字段，正常写入时应已填充。
     * 此处仅针对冗余字段为空的课程做一次兜底查询：先一次性取出涉及的教师，
     * 再一次性取出对应用户，避免在课表循环中逐条查询（N+1）。</p>
     *
     * @param courses 课程集合
     * @return 教师ID → 教师姓名 的映射；无需兜底时返回空 Map
     */
    private Map<Long, String> loadTeacherNames(Collection<Course> courses) {
        Set<Long> teacherIds = courses.stream()
                .filter(c -> StrUtil.isBlank(c.getTeacherName()) && c.getTeacherId() != null)
                .map(Course::getTeacherId)
                .collect(Collectors.toSet());
        if (teacherIds.isEmpty()) {
            return Collections.emptyMap();
        }

        List<Teacher> teachers = teacherMapper.selectBatchIds(teacherIds);
        if (teachers.isEmpty()) {
            return Collections.emptyMap();
        }

        Set<Long> userIds = teachers.stream()
                .map(Teacher::getUserId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (userIds.isEmpty()) {
            return Collections.emptyMap();
        }

        // 一次性查出所有教师对应的用户，再按 教师ID → 姓名 组装
        Map<Long, String> userNameMap = userMapper.selectBatchIds(userIds).stream()
                .filter(u -> u.getRealName() != null)
                .collect(Collectors.toMap(SysUser::getId, SysUser::getRealName, (a, b) -> a));
        return teachers.stream()
                .filter(t -> userNameMap.containsKey(t.getUserId()))
                .collect(Collectors.toMap(Teacher::getId, t -> userNameMap.get(t.getUserId()), (a, b) -> a));
    }

    /**
     * 获取课程展示用的教师姓名，优先使用课程上的冗余字段，缺失时回退到兜底映射。
     *
     * @param course         课程，可为 {@code null}
     * @param teacherNameMap 兜底教师姓名映射
     * @return 教师姓名，均无法获取时返回 {@code null}
     */
    private String resolveTeacherName(Course course, Map<Long, String> teacherNameMap) {
        if (course == null) {
            return null;
        }
        if (StrUtil.isNotBlank(course.getTeacherName())) {
            return course.getTeacherName();
        }
        return course.getTeacherId() == null ? null : teacherNameMap.get(course.getTeacherId());
    }

    /**
     * 把一条排课记录转换为课表条目。
     *
     * <p>只有学生视角会传 {@code selection}，用于标记 {@code dropped}；
     * 教师视角传 {@code null}，此时恒为「未退选」。</p>
     *
     * <p>{@code course} 允许为 {@code null}（课程已被删除但排课残留），
     * 此时只填充时段与地点，不填课程名——总比整个课表查询失败要好。</p>
     *
     * <p>地点由「楼栋 + 房间号」拼接，两者都可能为空（线上课），
     * 因此用 {@code blankToDefault} 而非直接相加，避免出现 "nullnull"。</p>
     *
     * @param schedule    排课记录
     * @param course      课程，可为 {@code null}
     * @param selection   选课记录，教师视角为 {@code null}
     * @param teacherName 教师姓名，可能为 {@code null}
     * @return 课表条目
     */
    private TimetableVO toTimetableVO(CourseSchedule schedule, Course course, CourseSelection selection,
                                      String teacherName) {
        TimetableVO vo = new TimetableVO();
        vo.setCourseId(schedule.getCourseId());
        vo.setDayOfWeek(schedule.getDayOfWeek());
        vo.setStartSection(schedule.getStartSection());
        vo.setEndSection(schedule.getEndSection());
        vo.setStartWeek(schedule.getStartWeek());
        vo.setEndWeek(schedule.getEndWeek());
        vo.setWeekType(schedule.getWeekType());
        vo.setLocation(StrUtil.blankToDefault(schedule.getBuilding(), "")
                + StrUtil.blankToDefault(schedule.getRoomNo(), ""));
        vo.setDropped(selection != null && Constants.SELECTION_DROPPED.equals(selection.getStatus()));

        if (course != null) {
            vo.setCourseName(course.getCourseName());
            vo.setCourseCode(course.getCourseCode());
            vo.setCredit(course.getCredit());
            vo.setTeacherName(teacherName);
        }
        return vo;
    }

    // ==================================================================
    //  统计
    // ==================================================================

    /**
     * 首页统计面板数据。
     *
     * <p>统计口径分两类：</p>
     * <ul>
     *   <li><b>全局量</b>（学生数、教师数、课程数、院系数）不按学期过滤，
     *       因为这些是组织规模，不会随时间减少；</li>
     *   <li><b>学期量</b>（选课数、本学期课程数、热门课程、院系分布、成绩分布）
     *       按 {@code effectiveSemester} 过滤，学期为空时回退当前学期。</li>
     * </ul>
     *
     * <p>成绩分布刻意传 {@code courseId=null}：首页要的是全校分布，
     * 不是某一门课。SQL 内用 LEFT JOIN 分数段常量表，保证没有数据的区间也返回 0，
     * 前端图表无需补零；未录总评的草稿不计入。</p>
     *
     * @param semesterId 学期ID，为空取当前学期
     * @return 统计结果
     */
    @Override
    public StatisticsVO getStatistics(Long semesterId) {
        StatisticsVO vo = new StatisticsVO();
        Long effectiveSemester = semesterId != null ? semesterId : semesterService.getCurrentSemesterId();

        vo.setStudentCount(studentMapper.selectCount(null));
        vo.setTeacherCount(teacherMapper.selectCount(null));
        vo.setCourseCount(baseMapper.selectCount(null));
        vo.setDeptCount(departmentMapper.selectCount(null));

        Long selectionCount = effectiveSemester != null
                ? selectionMapper.countBySemester(effectiveSemester)
                : selectionMapper.selectCount(Wrappers.<CourseSelection>lambdaQuery()
                .in(CourseSelection::getStatus, Constants.SELECTION_SELECTED, Constants.SELECTION_FINISHED));
        vo.setSelectionCount(selectionCount);

        Long currentCourseCount = baseMapper.selectCount(Wrappers.<Course>lambdaQuery()
                .eq(effectiveSemester != null, Course::getSemesterId, effectiveSemester)
                .eq(Course::getStatus, Constants.COURSE_STATUS_NORMAL));
        vo.setCurrentSemesterCourseCount(currentCourseCount);

        vo.setHotCourses(baseMapper.selectHotCourses(effectiveSemester, 10));
        vo.setDeptDistribution(baseMapper.selectDeptDistribution(effectiveSemester));

        // ---------- 成绩分布 ----------
        // courseId 传 null：首页统计的是全校范围，而非单门课程。
        // SQL 内部用 LEFT JOIN 分数段常量表（90-100 / 80-89 / 70-79 / 60-69 / 60以下），
        // 因此没有数据的区间也会以 value = 0 返回，前端图表无需额外补零。
        // 仅统计 total_score 非空的记录，未录入总评的草稿不计入。
        vo.setScoreDistribution(gradeMapper.selectScoreDistribution(null, effectiveSemester));
        return vo;
    }
}
