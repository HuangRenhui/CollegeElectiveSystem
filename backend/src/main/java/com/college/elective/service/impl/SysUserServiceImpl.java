package com.college.elective.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.college.elective.common.BusinessException;
import com.college.elective.common.Constants;
import com.college.elective.common.RedisKeys;
import com.college.elective.common.RedisValueUtils;
import com.college.elective.common.ResultCode;
import com.college.elective.dto.ChangePasswordDTO;
import com.college.elective.dto.LoginDTO;
import com.college.elective.entity.Department;
import com.college.elective.entity.Major;
import com.college.elective.entity.Student;
import com.college.elective.entity.SysUser;
import com.college.elective.entity.Teacher;
import com.college.elective.mapper.DepartmentMapper;
import com.college.elective.mapper.MajorMapper;
import com.college.elective.mapper.SysUserMapper;
import com.college.elective.security.JwtTokenProvider;
import com.college.elective.security.LoginUser;
import com.college.elective.security.SecurityUtils;
import com.college.elective.service.StudentService;
import com.college.elective.service.SysUserService;
import com.college.elective.service.TeacherService;
import com.college.elective.vo.LoginVO;
import com.college.elective.vo.UserInfoVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 用户与认证服务实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SysUserServiceImpl extends ServiceImpl<SysUserMapper, SysUser> implements SysUserService {

    // 锁定阈值与锁定时长统一放在 Constants：管理端「登录锁定」列表按同一口径判断是否达阈值

    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider tokenProvider;
    private final StringRedisTemplate stringRedisTemplate;
    private final StudentService studentService;
    private final TeacherService teacherService;
    private final DepartmentMapper departmentMapper;
    private final MajorMapper majorMapper;
    /** 登录失败计数原子脚本（INCR + EXPIRE 合并执行） */
    private final DefaultRedisScript<Long> recordLoginFailScript;

    /**
     * 账号密码登录（含双层失败限流与令牌签发）。
     *
     * <p><b>为什么先占位再校验密码</b>：失败计数必须在验密之前原子自增（Lua INCR+EXPIRE），
     * 否则并发请求会同时读到旧值而一起通过阈值判断，把「N 次上限」放大成 N 倍。
     * 若后续判定不属于密码错误（IP 已被限、账号被禁用），会回退这次占位，
     * 保证计数只反映真实的密码错误。</p>
     */
    @Override
    public LoginVO login(LoginDTO loginDTO, String clientIp) {
        String username = StrUtil.trim(loginDTO.getUsername());
        String ip = StrUtil.blankToDefault(clientIp, "unknown");

        // 失败计数按「账号 + 来源IP」统计：只锁住攻击者这条来源，
        // 不会因为别人连错密码就把受害者的账号锁死（否则任何人可锁死管理员）
        String accountFailKey = RedisKeys.LOGIN_FAIL_ACCOUNT + username + ":" + ip;
        String ipFailKey = RedisKeys.LOGIN_FAIL_IP + ip;

        // 阈值判断分两步：
        // 1) 先读一次做快速失败——已锁定的账号反复请求时不再累加计数；
        // 2) 校验密码前用 Lua 原子自增「占位」，再判断自增结果。
        //    如果像原来那样「先读后写」，并发请求会同时读到旧值而一起通过阈值判断，
        //    把「5 次上限」放大成 N 次。
        int accountFailCount = readFailCount(accountFailKey);
        if (accountFailCount >= Constants.MAX_LOGIN_FAIL) {
            throw accountLocked();
        }
        long accountAttempts = recordLoginFail(accountFailKey);
        if (accountAttempts > Constants.MAX_LOGIN_FAIL) {
            throw accountLocked();
        }

        int ipFailCount = readFailCount(ipFailKey);
        if (ipFailCount >= Constants.MAX_LOGIN_FAIL_PER_IP) {
            // 尚未校验密码，回退刚占用的账号计数，避免把「IP 被限」算成密码错误
            releaseLoginAttempt(accountFailKey);
            throw new BusinessException(ResultCode.LOGIN_ATTEMPT_LIMITED,
                    "该来源登录失败次数过多，已临时限制访问；可稍后重试或联系管理员解除限制");
        }

        SysUser user = getOne(Wrappers.<SysUser>lambdaQuery()
                .eq(SysUser::getUsername, username)
                .last("LIMIT 1"));

        if (user == null || !passwordEncoder.matches(loginDTO.getPassword(), user.getPassword())) {
            // 账号维度已在上方占位，这里只累加 IP 维度
            recordLoginFail(ipFailKey);
            throw new BusinessException(ResultCode.LOGIN_FAILED);
        }

        if (Constants.STATUS_DISABLED.equals(user.getStatus())) {
            // 密码正确但账号被禁用：不属于密码错误，回退账号计数
            releaseLoginAttempt(accountFailKey);
            throw new BusinessException(ResultCode.ACCOUNT_DISABLED);
        }

        // 登录成功：清除失败计数，避免历史失败次数影响后续登录。
        // IP 维度计数不在成功时清零：它统计的是该来源的整体可疑程度，
        // 只在窗口期自然过期，否则攻击者用已知的正确账号即可反复重置计数
        stringRedisTemplate.delete(accountFailKey);
        // 计数键删除后必须同步摘除索引成员，否则管理端会留下「计数为空」的幽灵记录
        stringRedisTemplate.opsForZSet().remove(RedisKeys.LOGIN_FAIL_INDEX, accountFailKey);
        cacheUserExtension(user);

        String token = tokenProvider.generateToken(user.getId(), user.getUsername(), user.getRole());

        // 记录本次登录痕迹（时间与 IP），供安全审计追溯
        SysUser update = new SysUser();
        update.setId(user.getId());
        update.setLastLoginTime(LocalDateTime.now());
        update.setLastLoginIp(clientIp);
        updateById(update);

        log.info("用户登录成功: {} ({}) IP={}", user.getUsername(), user.getRole(), clientIp);

        return LoginVO.builder()
                .token(token)
                .tokenType("Bearer")
                .expiresIn(tokenProvider.getExpireSeconds())
                .userId(user.getId())
                .username(user.getUsername())
                .realName(user.getRealName())
                .role(user.getRole())
                .avatar(user.getAvatar())
                .build();
    }

    /**
     * 读取失败计数，脏值按 0 处理。
     *
     * <p>计数 key 由脚本维护，理论上恒为整数；但人工排查时可能写入非数字，
     * 直接 {@code Integer.parseInt} 会让登录接口 500（登录功能整体不可用），
     * 这里按「无失败记录」兜底。</p>
     */
    private int readFailCount(String key) {
        Integer count = RedisValueUtils.parseInt(stringRedisTemplate.opsForValue().get(key));
        return count == null ? 0 : count;
    }

    /**
     * 累加一次登录尝试，返回累加后的次数。
     *
     * <p>失败次数累加 1；若本次为首次累加（计数为 1），
     * 则设置 {@code LOGIN_LOCK_MINUTES} 分钟的过期时间作为锁定窗口。
     * 窗口内失败次数达到阈值后被临时锁定，待 Key 过期后自动解锁。</p>
     *
     * <p>计数、TTL 与「失败计数索引」的登记由 {@code lua/record_login_fail.lua}
     * 在同一次 Redis 执行中完成。若拆为多条命令，一旦在中间发生连接中断，
     * Key 将已创建却未设置 TTL，导致账号被永久锁定；索引与计数也可能不一致。</p>
     *
     * <p><b>返回值用于并发控制</b>：调用方先累加再判断是否超过阈值，
     * 依赖 Redis 单线程执行 INCR 的原子性，避免「先读后写」被并发绕过。</p>
     *
     * @param failKey 登录失败计数在 Redis 中的键
     * @return 累加后的次数；脚本异常时返回 0（按未超限处理，不阻断登录）
     */
    private long recordLoginFail(String failKey) {
        // 过期时间以秒为单位传入脚本（ARGV 仅接受字符串）
        long expireSeconds = Constants.LOGIN_LOCK_MINUTES * 60;
        List<String> keys = Arrays.asList(failKey, RedisKeys.LOGIN_FAIL_INDEX);
        Long count = stringRedisTemplate.execute(
                recordLoginFailScript,
                keys,
                String.valueOf(expireSeconds),
                String.valueOf(System.currentTimeMillis()));
        return count == null ? 0L : count;
    }

    /**
     * 回退一次「占位」的登录尝试。
     *
     * <p>用于密码尚未校验就提前返回的分支（来源 IP 被限、账号被禁用），
     * 避免把非密码错误计入该账号的失败次数。</p>
     *
     * @param failKey 登录失败计数在 Redis 中的键
     */
    private void releaseLoginAttempt(String failKey) {
        try {
            Long remaining = stringRedisTemplate.opsForValue().decrement(failKey);
            if (remaining != null && remaining <= 0) {
                // 回退后计数归零：键与索引一并清掉，否则会留下一条「0 次失败」的记录，
                // 管理端列表里显示为无意义条目，且该键会继续存活到窗口结束
                stringRedisTemplate.delete(failKey);
                stringRedisTemplate.opsForZSet().remove(RedisKeys.LOGIN_FAIL_INDEX, failKey);
            }
        } catch (Exception e) {
            // 回退失败不应阻断登录流程，最坏情况只是多算一次失败
            log.warn("回退登录失败计数失败: key={}", failKey, e);
        }
    }

    /**
     * 账号因失败次数过多被锁定的统一异常。
     */
    private BusinessException accountLocked() {
        return new BusinessException(ResultCode.ACCOUNT_DISABLED,
                "登录失败次数过多，账号已临时锁定 " + Constants.LOGIN_LOCK_MINUTES
                    + " 分钟；可稍后重试或联系管理员解除锁定");
    }

    /**
     * 缓存学生的 studentId/teacherId/deptId，供 JWT 过滤器还原登录上下文。
     */
    private void cacheUserExtension(SysUser user) {
        Map<String, String> extension = new HashMap<>(4);
        if (Constants.ROLE_STUDENT.equals(user.getRole())) {
            Student student = studentService.getByUserId(user.getId());
            if (student != null) {
                extension.put("studentId", String.valueOf(student.getId()));
                extension.put("deptId", String.valueOf(student.getDeptId()));
            }
        } else if (Constants.ROLE_TEACHER.equals(user.getRole())) {
            Teacher teacher = teacherService.getByUserId(user.getId());
            if (teacher != null) {
                extension.put("teacherId", String.valueOf(teacher.getId()));
                extension.put("deptId", String.valueOf(teacher.getDeptId()));
            }
        }
        if (!extension.isEmpty()) {
            String key = RedisKeys.AUTH_USER + user.getId();
            stringRedisTemplate.opsForHash().putAll(key, extension);
            stringRedisTemplate.expire(key, tokenProvider.getExpireSeconds(), TimeUnit.SECONDS);
        }
    }

    @Override
    public void logout() {
        SecurityUtils.getLoginUserOptional().ifPresent(loginUser -> {
            tokenProvider.invalidateToken(loginUser.getUserId());
            stringRedisTemplate.delete(RedisKeys.AUTH_USER + loginUser.getUserId());
            log.info("用户退出登录: {}", loginUser.getUsername());
        });
    }

    @Override
    public UserInfoVO getCurrentUserInfo() {
        LoginUser loginUser = SecurityUtils.getLoginUser();
        SysUser user = getById(loginUser.getUserId());
        BusinessException.throwIf(user == null, ResultCode.USER_NOT_FOUND);

        UserInfoVO vo = new UserInfoVO();
        vo.setUserId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setRealName(user.getRealName());
        vo.setRole(user.getRole());
        vo.setGender(user.getGender());
        vo.setPhone(user.getPhone());
        vo.setEmail(user.getEmail());
        vo.setAvatar(user.getAvatar());

        if (Constants.ROLE_STUDENT.equals(user.getRole())) {
            Student student = studentService.getByUserId(user.getId());
            if (student != null) {
                vo.setStuNo(student.getStuNo());
                vo.setClassName(student.getClassName());
                vo.setTotalCredit(student.getTotalCredit());
                fillDeptAndMajor(vo, student.getDeptId(), student.getMajorId());
            }
        } else if (Constants.ROLE_TEACHER.equals(user.getRole())) {
            Teacher teacher = teacherService.getByUserId(user.getId());
            if (teacher != null) {
                vo.setTeacherNo(teacher.getTeacherNo());
                vo.setTitle(teacher.getTitle());
                fillDeptAndMajor(vo, teacher.getDeptId(), null);
            }
        }
        return vo;
    }

    private void fillDeptAndMajor(UserInfoVO vo, Long deptId, Long majorId) {
        if (deptId != null) {
            Department department = departmentMapper.selectById(deptId);
            if (department != null) {
                vo.setDeptName(department.getDeptName());
            }
        }
        if (majorId != null) {
            Major major = majorMapper.selectById(majorId);
            if (major != null) {
                vo.setMajorName(major.getMajorName());
            }
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void changePassword(ChangePasswordDTO dto) {
        if (!dto.getNewPassword().equals(dto.getConfirmPassword())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "两次输入的新密码不一致");
        }
        Long userId = SecurityUtils.getUserId();
        SysUser user = getById(userId);
        BusinessException.throwIf(user == null, ResultCode.USER_NOT_FOUND);

        if (!passwordEncoder.matches(dto.getOldPassword(), user.getPassword())) {
            throw new BusinessException(ResultCode.OLD_PASSWORD_ERROR);
        }
        if (passwordEncoder.matches(dto.getNewPassword(), user.getPassword())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "新密码不能与原密码相同");
        }

        SysUser update = new SysUser();
        update.setId(userId);
        update.setPassword(passwordEncoder.encode(dto.getNewPassword()));
        updateById(update);

        // 密码变更后强制重新登录
        tokenProvider.invalidateToken(userId);
        log.info("用户 {} 修改密码成功", user.getUsername());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void updateProfile(SysUser user) {
        Long userId = SecurityUtils.getUserId();
        SysUser update = new SysUser();
        update.setId(userId);
        update.setRealName(user.getRealName());
        update.setGender(user.getGender());
        update.setPhone(user.getPhone());
        update.setEmail(user.getEmail());
        update.setAvatar(user.getAvatar());
        updateById(update);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void resetPassword(Long userId, String newPassword) {
        SysUser user = getById(userId);
        BusinessException.throwIf(user == null, ResultCode.USER_NOT_FOUND);
        if (StrUtil.isBlank(newPassword) || newPassword.length() < 6) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "密码长度不能少于 6 位");
        }
        SysUser update = new SysUser();
        update.setId(userId);
        update.setPassword(passwordEncoder.encode(newPassword));
        updateById(update);
        tokenProvider.invalidateToken(userId);
        log.info("管理员重置用户 {} 的密码", user.getUsername());
    }
}
