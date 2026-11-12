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
import java.util.Collection;
import java.util.List;
import java.util.Objects;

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

    @Override
    public PageResult<Student> pageStudents(Long pageNum, Long pageSize, String keyword,
                                            Long deptId, Long majorId, Integer gradeYear) {
        IPage<Student> page = baseMapper.selectStudentPage(
                new Page<>(pageNum, pageSize), keyword, deptId, majorId, gradeYear);
        return PageResult.of(page);
    }

    @Override
    public void refreshTotalCredit(Collection<Long> studentIds) {
        if (studentIds == null || studentIds.isEmpty()) {
            return;
        }
        List<Long> ids = studentIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        int rows = baseMapper.refreshTotalCredit(ids);
        log.info("[已修学分] 重算完成，学生数={}，影响行数={}", ids.size(), rows);
    }

    @Override
    public int refreshAllTotalCredit() {
        // 传 null 表示全量：用于历史数据校正（本列在成绩发布链路接入前没有任何写入来源）
        int rows = baseMapper.refreshTotalCredit(null);
        log.info("[已修学分] 全量重算完成，影响行数={}", rows);
        return rows;
    }

    @Override
    public Student getStudentDetail(Long id) {
        Student student = baseMapper.selectStudentDetail(id);
        BusinessException.throwIf(student == null, ResultCode.STUDENT_NOT_FOUND);
        return student;
    }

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
        // 个人学分上限：留空表示使用系统默认上限（elective.selection.max-credit）
        student.setCreditLimit(dto.getCreditLimit());
        save(student);

        log.info("新增学生成功: {} ({})，初始密码 {}",
                dto.getRealName(), dto.getStuNo(), DEFAULT_PASSWORD);
    }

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
        student.setCreditLimit(dto.getCreditLimit());
        updateById(student);
        if (dto.getCreditLimit() == null) {
            // updateById 默认忽略 null，清空「个人上限」必须显式 set，
            // 否则把上限改回「跟随系统默认」是无效操作
            lambdaUpdate()
                    .eq(Student::getId, dto.getId())
                    .set(Student::getCreditLimit, null)
                    .update();
        }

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

    @Override
    public Student getByUserId(Long userId) {
        return getOne(Wrappers.<Student>lambdaQuery()
                .eq(Student::getUserId, userId)
                .last("LIMIT 1"));
    }
}
