package com.college.elective.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.college.elective.common.BusinessException;
import com.college.elective.common.Constants;
import com.college.elective.common.PageResult;
import com.college.elective.common.ResultCode;
import com.college.elective.dto.StudentDTO;
import com.college.elective.entity.CourseSelection;
import com.college.elective.entity.Student;
import com.college.elective.entity.SysUser;
import com.college.elective.mapper.CourseSelectionMapper;
import com.college.elective.mapper.StudentMapper;
import com.college.elective.mapper.SysUserMapper;
import com.college.elective.security.JwtTokenProvider;
import com.college.elective.service.StudentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 学生管理服务实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StudentServiceImpl extends ServiceImpl<StudentMapper, Student> implements StudentService {

    /** 新学生默认初始密码 */
    private static final String DEFAULT_PASSWORD = "123456";

    private final SysUserMapper userMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider tokenProvider;
    private final CourseSelectionMapper selectionMapper;

    /**
     * 分页查询学生列表（含院系、专业名称）。
     *
     * <p>四个筛选条件全部为「有值才生效」，组合使用时是 AND 关系，
     * 便于「按院系看全部」和「按班级精确定位」两类场景复用同一接口。</p>
     *
     * @param pageNum   页码，非正数由分页插件归一化
     * @param pageSize  每页条数，上限 {@code Pages.MAX_SIZE}
     * @param keyword   学号/姓名模糊匹配，为空不过滤
     * @param deptId    所属院系，为空不过滤
     * @param majorId   所属专业，为空不过滤
     * @param gradeYear 年级，为空不过滤
     */
    /**
     * 分页查询学生列表（含院系、专业名称）。
     *
     * <p>四个筛选条件全部为「有值才生效」，组合使用时是 AND 关系，
     * 便于「按院系看全部」和「按班级精确定位」两类场景复用同一接口。</p>
     *
     * @param pageNum   页码，非正数由分页插件归一化
     * @param pageSize  每页条数，上限 {@code Pages.MAX_SIZE}
     * @param keyword   学号/姓名模糊匹配，为空不过滤
     * @param deptId    所属院系，为空不过滤
     * @param majorId   所属专业，为空不过滤
     * @param gradeYear 年级，为空不过滤
     */
    @Override
    public PageResult<Student> pageStudents(Long pageNum, Long pageSize, String keyword,
                                            Long deptId, Long majorId, Integer gradeYear) {
        IPage<Student> page = baseMapper.selectStudentPage(
                new Page<>(pageNum, pageSize), keyword, deptId, majorId, gradeYear);
        return PageResult.of(page);
    }

    /**
     * 查询学生详情。
     *
     * @param id 学生ID
     * @return 学生详情
     */
    @Override
    public Student getStudentDetail(Long id) {
        Student student = baseMapper.selectStudentDetail(id);
        BusinessException.throwIf(student == null, ResultCode.STUDENT_NOT_FOUND);
        return student;
    }

    /**
     * 新增学生，同时创建对应的登录账号。
     *
     * <p>与教师新增同构：学号既是业务主键也是登录账号，因此需要两重唯一校验
     * （{@code student.stu_no} 与 {@code sys_user.username}，后者是师生共用的账号表）。</p>
     *
     * <p>年级在服务层再校验一次：页面走 DTO 注解，Excel 导入不经过 {@code @Valid}，
     * 只在 DTO 上加注解会漏掉导入路径。</p>
     *
     * <p>初始值：{@code gradeYear} 默认 1、{@code enrollYear} 默认当前年份、
     * {@code totalCredit} 置 0（已获学分由成绩发布累计，新建时为 0）。</p>
     *
     * @param dto 学生信息，{@code stuNo} 同时作为登录账号
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void createStudent(StudentDTO dto) {
        validateStuNoUnique(dto.getStuNo(), null);
        validateUsernameUnique(dto.getStuNo(), null);
        validateGradeYear(dto.getGradeYear());

        SysUser user = new SysUser();
        user.setUsername(dto.getStuNo());
        user.setPassword(passwordEncoder.encode(DEFAULT_PASSWORD));
        user.setRealName(dto.getRealName());
        user.setRole(Constants.ROLE_STUDENT);
        user.setGender(dto.getGender() == null ? 0 : dto.getGender());
        user.setPhone(dto.getPhone());
        user.setEmail(dto.getEmail());
        user.setStatus(Constants.STATUS_ENABLED);
        userMapper.insert(user);

        Student student = new Student();
        student.setUserId(user.getId());
        student.setStuNo(dto.getStuNo());
        student.setDeptId(dto.getDeptId());
        student.setMajorId(dto.getMajorId());
        student.setClassName(dto.getClassName());
        student.setGradeYear(dto.getGradeYear() == null ? 1 : dto.getGradeYear());
        student.setEnrollYear(dto.getEnrollYear() == null
                ? LocalDateTime.now().getYear() : dto.getEnrollYear());
        student.setTotalCredit(BigDecimal.ZERO);
        save(student);

        log.info("新增学生成功: {} ({})，初始密码 {}",
                dto.getRealName(), dto.getStuNo(), DEFAULT_PASSWORD);
    }

    /**
     * 修改学生信息，同步更新登录账号资料。
     *
     * <p>学号变更时 {@code sys_user.username} 同步修改，否则「学号已改、登录仍用旧学号」。
     * 两处唯一校验的排除维度不同：学生ID 排除自身，用户ID 排除自身，不能共用。</p>
     *
     * <p>不回写 {@code totalCredit}：已获学分由成绩发布流程维护，
     * 从编辑表单回写会把它覆盖成意外值。</p>
     *
     * @param dto 学生信息，{@code id} 必填
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateStudent(StudentDTO dto) {
        BusinessException.throwIf(dto.getId() == null, ResultCode.PARAM_ERROR, "学生ID不能为空");
        Student exist = getById(dto.getId());
        BusinessException.throwIf(exist == null, ResultCode.STUDENT_NOT_FOUND);
        validateStuNoUnique(dto.getStuNo(), dto.getId());
        validateUsernameUnique(dto.getStuNo(), exist.getUserId());
        validateGradeYear(dto.getGradeYear());

        Student student = new Student();
        student.setId(dto.getId());
        student.setStuNo(dto.getStuNo());
        student.setDeptId(dto.getDeptId());
        student.setMajorId(dto.getMajorId());
        student.setClassName(dto.getClassName());
        student.setGradeYear(dto.getGradeYear());
        student.setEnrollYear(dto.getEnrollYear());
        updateById(student);

        SysUser user = new SysUser();
        user.setId(exist.getUserId());
        user.setUsername(dto.getStuNo());
        user.setRealName(dto.getRealName());
        user.setGender(dto.getGender());
        user.setPhone(dto.getPhone());
        user.setEmail(dto.getEmail());
        userMapper.updateById(user);
    }

    /**
     * 校验学号在 student 表中是否唯一。
     *
     * @param stuNo     待校验的学号
     * @param excludeId 需要排除的学生ID，编辑时传入自身ID以避免误判，新增时传 {@code null}
     */
    private void validateStuNoUnique(String stuNo, Long excludeId) {
        Long count = baseMapper.selectCount(Wrappers.<Student>lambdaQuery()
                .eq(Student::getStuNo, stuNo)
                .ne(excludeId != null, Student::getId, excludeId));
        BusinessException.throwIf(count != null && count > 0, ResultCode.DATA_ALREADY_EXISTS, "学号已存在");
    }

    /**
     * 校验学号作为登录账号是否唯一。
     *
     * <p>学生的学号会同时写入 {@code student.stu_no} 与 {@code sys_user.username}，
     * 而 {@code sys_user} 为师生共用的用户表。仅校验 {@code student} 表无法覆盖
     * 「该学号已被教师工号或管理员账号占用」的情况，届时 {@code updateById} 会触发
     * 数据库唯一索引异常，返回给前端的报错难以理解。故此处单独校验一次，
     * 以便给出明确的业务提示。</p>
     *
     * @param username  待校验的登录账号（即学号）
     * @param excludeUserId 需要排除的用户ID，编辑时传入该学生原有的用户ID，新增时传 {@code null}
     */
    private void validateUsernameUnique(String username, Long excludeUserId) {
        Long count = userMapper.selectCount(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getUsername, username)
                .ne(excludeUserId != null, SysUser::getId, excludeUserId));
        BusinessException.throwIf(count != null && count > 0, ResultCode.USERNAME_EXISTS,
                "登录账号 " + username + " 已存在");
    }

    /**
     * 校验年级取值范围。
     *
     * <p>页面新增走 DTO 注解，Excel 导入直接调用本服务、不经过 {@code @Valid}，
     * 因此范围校验必须放在服务层，否则可以导入「年级 99」的学生。</p>
     *
     * @param gradeYear 年级，允许为空（落库时默认 1）
     */
    private void validateGradeYear(Integer gradeYear) {
        BusinessException.throwIf(gradeYear != null && (gradeYear < 1 || gradeYear > 8),
                ResultCode.PARAM_ERROR, "年级需在 1-8 之间");
    }

    /**
     * 删除学生。
     *
     * <p>存在<b>有效</b>选课记录（{@code status=SELECTED}）时拒绝删除：
     * 已退课的记录不影响删除，因为历史退课数据指向一个已删学生不会造成业务错误，
     * 而有效选课会让课程已选人数与名单对不上。</p>
     *
     * <p>账号只禁用不删除，并注销令牌，理由同教师删除：
     * 保留操作日志的操作人链路，同时立即阻止登录。</p>
     *
     * @param id 学生ID
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteStudent(Long id) {
        Student student = getById(id);
        BusinessException.throwIf(student == null, ResultCode.STUDENT_NOT_FOUND);

        Long selectionCount = selectionMapper.selectCount(Wrappers.<CourseSelection>lambdaQuery()
                .eq(CourseSelection::getStudentId, id)
                .in(CourseSelection::getStatus, Constants.SELECTION_SELECTED, Constants.SELECTION_FINISHED));
        if (selectionCount != null && selectionCount > 0) {
            throw new BusinessException(ResultCode.OPERATION_FORBIDDEN,
                    "该学生仍有 " + selectionCount + " 条有效选课记录，无法删除");
        }

        removeById(id);

        if (student.getUserId() != null) {
            SysUser user = new SysUser();
            user.setId(student.getUserId());
            user.setStatus(Constants.STATUS_DISABLED);
            userMapper.updateById(user);
            tokenProvider.invalidateToken(student.getUserId());
        }
        log.info("删除学生成功: {}", student.getStuNo());
    }

    /**
     * 启用/禁用学生账号。
     *
     * <p>状态落在 {@code sys_user.status}（登录校验读这张表），
     * 禁用时同时注销令牌，保证「禁用即下线」而不是等令牌自然过期。</p>
     *
     * @param id     学生ID
     * @param status 目标状态（1 启用 / 0 禁用）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, Integer status) {
        Student student = getById(id);
        BusinessException.throwIf(student == null, ResultCode.STUDENT_NOT_FOUND);

        SysUser user = new SysUser();
        user.setId(student.getUserId());
        user.setStatus(status);
        userMapper.updateById(user);
        if (Constants.STATUS_DISABLED.equals(status) && student.getUserId() != null) {
            tokenProvider.invalidateToken(student.getUserId());
        }
        log.info("学生 {} 账号状态变更为 {}", student.getStuNo(), status);
    }

    /**
     * 按登录用户ID反查学生档案。
     *
     * <p>令牌中只有 {@code sys_user.id}，业务表用 {@code student.id}，
     * 选课、退课、我的课表等入口都需要这层转换。</p>
     *
     * <p>加 {@code LIMIT 1} 兜底，避免历史重复数据让 {@code getOne} 抛异常。</p>
     *
     * @param userId 登录用户ID
     * @return 学生档案，无对应记录时返回 {@code null}
     */
    @Override
    public Student getByUserId(Long userId) {
        return getOne(Wrappers.<Student>lambdaQuery()
                .eq(Student::getUserId, userId)
                .last("LIMIT 1"));
    }
}
