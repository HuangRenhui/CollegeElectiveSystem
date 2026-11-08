package com.college.elective.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.college.elective.common.BusinessException;
import com.college.elective.common.Constants;
import com.college.elective.common.PageResult;
import com.college.elective.common.ResultCode;
import com.college.elective.dto.TeacherDTO;
import com.college.elective.entity.Course;
import com.college.elective.entity.SysUser;
import com.college.elective.entity.Teacher;
import com.college.elective.mapper.CourseMapper;
import com.college.elective.mapper.SysUserMapper;
import com.college.elective.mapper.TeacherMapper;
import com.college.elective.security.JwtTokenProvider;
import com.college.elective.service.TeacherService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 教师管理服务实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TeacherServiceImpl extends ServiceImpl<TeacherMapper, Teacher> implements TeacherService {

    private static final String DEFAULT_PASSWORD = "123456";

    private final SysUserMapper userMapper;
    private final CourseMapper courseMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider tokenProvider;

    /**
     * 分页查询教师列表（含院系名称等关联字段）。
     *
     * <p>走自定义 XML 查询而非 {@code list()}：教师表只存 {@code dept_id}，
     * 列表页需要直接展示院系名称，用关联查询避免前端再发 N 次请求。</p>
     *
     * @param pageNum  页码，非正数由分页插件归一化
     * @param pageSize 每页条数，上限 {@code Pages.MAX_SIZE}
     * @param keyword  工号/姓名模糊匹配，为空不过滤
     * @param deptId   所属院系精确匹配，为空不过滤
     * @param title    职称精确匹配，为空不过滤
     */
    @Override
    public PageResult<Teacher> pageTeachers(Long pageNum, Long pageSize, String keyword,
                                            Long deptId, String title) {
        IPage<Teacher> page = baseMapper.selectTeacherPage(
                new Page<>(pageNum, pageSize), keyword, deptId, title);
        return PageResult.of(page);
    }

    /**
     * 查询教师详情。
     *
     * @param id 教师ID
     * @return 教师详情
     */
    @Override
    public Teacher getTeacherDetail(Long id) {
        Teacher teacher = baseMapper.selectTeacherDetail(id);
        BusinessException.throwIf(teacher == null, ResultCode.TEACHER_NOT_FOUND);
        return teacher;
    }

    /**
     * 查询教师下拉选项，可按院系过滤。
     *
     * <p>复用分页查询取第 1 页 500 条，而不是另写一个不分页的 SQL：
     * 下拉框必须保证「结果条数可控」，直接 {@code list()} 在教师规模扩大后会把整表拉回。</p>
     *
     * @param deptId 所属院系，为空则返回全部（最多 500 条）
     */
    @Override
    public List<Teacher> listOptions(Long deptId) {
        return baseMapper.selectTeacherPage(new Page<>(1, 500), null, deptId, null).getRecords();
    }

    /**
     * 新增教师，同时创建对应的登录账号。
     *
     * <p>教师是「业务实体 + 登录账号」两条记录，因此做了双向唯一校验：
     * 工号在 {@code teacher} 表唯一，且该工号作为 {@code sys_user.username} 也唯一
     * （师生共用一张用户表，学生学号可能与工号撞车）。</p>
     *
     * <p>账号初始密码为固定值，且日志里会打出明文——这是为了便于教务首次分发账号，
     * 属于知情取舍；生产环境建议改为「首次登录强制改密」。</p>
     *
     * <p>两步插入在同一事务内，任一失败都会回滚，不会留下「有账号无教师」的孤儿数据。</p>
     *
     * @param dto 教师信息，{@code teacherNo} 同时作为登录账号
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void createTeacher(TeacherDTO dto) {
        validateTeacherNoUnique(dto.getTeacherNo(), null);
        validateUsernameUnique(dto.getTeacherNo(), null);

        SysUser user = new SysUser();
        user.setUsername(dto.getTeacherNo());
        user.setPassword(passwordEncoder.encode(DEFAULT_PASSWORD));
        user.setRealName(dto.getRealName());
        user.setRole(Constants.ROLE_TEACHER);
        user.setGender(dto.getGender() == null ? 0 : dto.getGender());
        user.setPhone(dto.getPhone());
        user.setEmail(dto.getEmail());
        user.setStatus(Constants.STATUS_ENABLED);
        userMapper.insert(user);

        Teacher teacher = new Teacher();
        teacher.setUserId(user.getId());
        teacher.setTeacherNo(dto.getTeacherNo());
        teacher.setDeptId(dto.getDeptId());
        teacher.setTitle(dto.getTitle());
        teacher.setResearchArea(dto.getResearchArea());
        save(teacher);

        log.info("新增教师成功: {} ({})，初始密码 {}", dto.getRealName(), dto.getTeacherNo(), DEFAULT_PASSWORD);
    }

    /**
     * 修改教师信息，同步更新登录账号资料（姓名/性别/联系方式）。
     *
     * <p>工号变更时 {@code sys_user.username} 一并更新，否则会出现
     * 「教师表显示新工号、登录仍用旧工号」的错位。校验时需排除自身：
     * 教师ID 排除自己，用户ID 排除自己，两个排除维度不同，不能共用。</p>
     *
     * <p>此处只更新教师与用户资料，<b>不改密码、不改角色</b>——
     * 角色变更属于权限操作，应由独立接口加审计完成。</p>
     *
     * @param dto 教师信息，{@code id} 必填
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateTeacher(TeacherDTO dto) {
        BusinessException.throwIf(dto.getId() == null, ResultCode.PARAM_ERROR, "教师ID不能为空");
        Teacher exist = getById(dto.getId());
        BusinessException.throwIf(exist == null, ResultCode.TEACHER_NOT_FOUND);
        validateTeacherNoUnique(dto.getTeacherNo(), dto.getId());
        validateUsernameUnique(dto.getTeacherNo(), exist.getUserId());

        Teacher teacher = new Teacher();
        teacher.setId(dto.getId());
        teacher.setTeacherNo(dto.getTeacherNo());
        teacher.setDeptId(dto.getDeptId());
        teacher.setTitle(dto.getTitle());
        teacher.setResearchArea(dto.getResearchArea());
        updateById(teacher);

        SysUser user = new SysUser();
        user.setId(exist.getUserId());
        user.setUsername(dto.getTeacherNo());
        user.setRealName(dto.getRealName());
        user.setGender(dto.getGender());
        user.setPhone(dto.getPhone());
        user.setEmail(dto.getEmail());
        userMapper.updateById(user);
    }

    /**
     * 校验工号在 teacher 表中是否唯一。
     *
     * @param teacherNo 待校验的工号
     * @param excludeId 需要排除的教师ID，编辑时传入自身ID以避免误判，新增时传 {@code null}
     */
    private void validateTeacherNoUnique(String teacherNo, Long excludeId) {
        Long count = baseMapper.selectCount(Wrappers.<Teacher>lambdaQuery()
                .eq(Teacher::getTeacherNo, teacherNo)
                .ne(excludeId != null, Teacher::getId, excludeId));
        BusinessException.throwIf(count != null && count > 0, ResultCode.DATA_ALREADY_EXISTS, "工号已存在");
    }

    /**
     * 校验工号作为登录账号是否唯一。
     *
     * <p>教师的工号会同时写入 {@code teacher.teacher_no} 与 {@code sys_user.username}，
     * 而 {@code sys_user} 为师生共用的用户表。仅校验 {@code teacher} 表无法覆盖
     * 「该工号已被学生学号或管理员账号占用」的情况，届时 {@code updateById} 会触发
     * 数据库唯一索引异常，返回给前端的报错难以理解。故此处单独校验一次，
     * 以便给出明确的业务提示。</p>
     *
     * @param username      待校验的登录账号（即工号）
     * @param excludeUserId 需要排除的用户ID，编辑时传入该教师原有的用户ID，新增时传 {@code null}
     */
    private void validateUsernameUnique(String username, Long excludeUserId) {
        Long count = userMapper.selectCount(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getUsername, username)
                .ne(excludeUserId != null, SysUser::getId, excludeUserId));
        BusinessException.throwIf(count != null && count > 0, ResultCode.USERNAME_EXISTS,
                "登录账号 " + username + " 已存在");
    }

    /**
     * 删除教师。
     *
     * <p>存在授课课程时直接拒绝：教师的 {@code id} 被课程引用，
     * 删除后课程会指向不存在的教师，课表与成绩模块都会出问题。</p>
     *
     * <p><b>用户账号不物理删除，只置为禁用并注销令牌</b>：
     * 物理删除会让历史操作日志中的操作人失去对应记录；
     * 禁用 + 注销则能立即阻止登录，同时保留审计链路。
     * 注销令牌是必须的——否则已登录的会话在账号禁用后仍能操作到令牌自然过期。</p>
     *
     * @param id 教师ID
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteTeacher(Long id) {
        Teacher teacher = getById(id);
        BusinessException.throwIf(teacher == null, ResultCode.TEACHER_NOT_FOUND);

        Long courseCount = courseMapper.selectCount(Wrappers.<Course>lambdaQuery()
                .eq(Course::getTeacherId, id));
        if (courseCount != null && courseCount > 0) {
            throw new BusinessException(ResultCode.OPERATION_FORBIDDEN,
                    "该教师仍有 " + courseCount + " 门授课课程，无法删除");
        }

        removeById(id);
        if (teacher.getUserId() != null) {
            SysUser user = new SysUser();
            user.setId(teacher.getUserId());
            user.setStatus(Constants.STATUS_DISABLED);
            userMapper.updateById(user);
            tokenProvider.invalidateToken(teacher.getUserId());
        }
        log.info("删除教师成功: {}", teacher.getTeacherNo());
    }

    /**
     * 启用/禁用教师账号。
     *
     * <p>状态落在 {@code sys_user.status} 而不是教师表：登录校验读的是用户表，
     * 只改教师表不会真正阻止登录。</p>
     *
     * <p>禁用时必须调用 {@code invalidateToken}：断言「禁用即下线」。
     * 若不注销，已签发的令牌在有效期内仍可正常访问，
     * 禁用操作要等令牌自然过期才生效。</p>
     *
     * @param id     教师ID
     * @param status 目标状态（1 启用 / 0 禁用）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateStatus(Long id, Integer status) {
        Teacher teacher = getById(id);
        BusinessException.throwIf(teacher == null, ResultCode.TEACHER_NOT_FOUND);

        SysUser user = new SysUser();
        user.setId(teacher.getUserId());
        user.setStatus(status);
        userMapper.updateById(user);
        if (Constants.STATUS_DISABLED.equals(status) && teacher.getUserId() != null) {
            tokenProvider.invalidateToken(teacher.getUserId());
        }
    }

    /**
     * 按登录用户ID反查教师档案。
     *
     * <p>用于「教师登录后查自己的课」这类场景：令牌里只有 {@code sys_user.id}，
     * 而业务表用 {@code teacher.id}，必须通过 {@code user_id} 转换。</p>
     *
     * <p>加 {@code LIMIT 1} 兜底：{@code user_id} 理论上唯一，
     * 但历史数据可能残留重复，{@code getOne} 在多行时会直接抛异常。</p>
     *
     * @param userId 登录用户ID
     * @return 教师档案，无对应记录时返回 {@code null}
     */
    @Override
    public Teacher getByUserId(Long userId) {
        return getOne(Wrappers.<Teacher>lambdaQuery()
                .eq(Teacher::getUserId, userId)
                .last("LIMIT 1"));
    }
}
