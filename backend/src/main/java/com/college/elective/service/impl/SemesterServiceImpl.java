package com.college.elective.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.college.elective.common.BusinessException;
import com.college.elective.common.Constants;
import com.college.elective.common.PageResult;
import com.college.elective.common.RedisKeys;
import com.college.elective.common.ResultCode;
import com.college.elective.entity.Course;
import com.college.elective.entity.Semester;
import com.college.elective.mapper.CourseMapper;
import com.college.elective.mapper.SemesterMapper;
import com.college.elective.service.SemesterService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * 学期服务实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SemesterServiceImpl extends ServiceImpl<SemesterMapper, Semester> implements SemesterService {

    private final CourseMapper courseMapper;
    private final StringRedisTemplate stringRedisTemplate;

    @Override
    public PageResult<Semester> pageSemesters(Long pageNum, Long pageSize, String keyword) {
        IPage<Semester> page = page(new Page<>(pageNum, pageSize), Wrappers.<Semester>lambdaQuery()
                .like(StrUtil.isNotBlank(keyword), Semester::getSemesterName, keyword)
                .orderByDesc(Semester::getIsCurrent)
                .orderByDesc(Semester::getStartDate));
        return PageResult.of(page);
    }

    @Override
    public List<Semester> listAll() {
        return list(Wrappers.<Semester>lambdaQuery()
                .orderByDesc(Semester::getIsCurrent)
                .orderByDesc(Semester::getStartDate));
    }

    @Override
    public Semester getCurrentSemester() {
        return getOne(Wrappers.<Semester>lambdaQuery()
                .eq(Semester::getIsCurrent, 1)
                .last("LIMIT 1"));
    }

    @Override
    public Long getCurrentSemesterId() {
        Semester semester = getCurrentSemester();
        return semester == null ? null : semester.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveSemester(Semester semester) {
        if (semester.getStartDate() != null && semester.getEndDate() != null
                && semester.getStartDate().isAfter(semester.getEndDate())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "开始日期不能晚于结束日期");
        }
        if (semester.getSelectStartTime() != null && semester.getSelectEndTime() != null
                && semester.getSelectStartTime().isAfter(semester.getSelectEndTime())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "选课开始时间不能晚于选课结束时间");
        }
        // 评价开放时间：语义为「同时设置才生效，同时留空表示不限制」，
        // 只设置其一会导致 Semester#inReviewPeriod() 静默按「不限制」处理，属教务误配，故直接拦截
        boolean reviewStartSet = semester.getReviewStartTime() != null;
        boolean reviewEndSet = semester.getReviewEndTime() != null;
        if (reviewStartSet != reviewEndSet) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "评价开放开始时间与结束时间需同时设置或同时留空");
        }
        if (reviewStartSet && semester.getReviewStartTime().isAfter(semester.getReviewEndTime())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "评价开放开始时间不能晚于评价开放结束时间");
        }

        Long count = baseMapper.selectCount(Wrappers.<Semester>lambdaQuery()
                .eq(Semester::getSemesterCode, semester.getSemesterCode())
                .ne(semester.getId() != null, Semester::getId, semester.getId()));
        BusinessException.throwIf(count != null && count > 0, ResultCode.DATA_ALREADY_EXISTS,
                "学期编码 " + semester.getSemesterCode() + " 已存在");

        if (semester.getTotalWeeks() == null) {
            semester.setTotalWeeks(20);
        }
        if (semester.getIsCurrent() == null) {
            semester.setIsCurrent(0);
        }
        if (semester.getStatus() == null) {
            semester.setStatus(Constants.SEMESTER_STATUS_NOT_START);
        }
        // 「选课中」的学期必须同时是当前学期：当前学期是选课校验、首页抢课时间、
        // 学生端倒计时与选课开关状态的唯一基准。若允许两者分离，就会出现
        // 「列表里显示选课中、首页却显示另一个已结束学期的时间」这类矛盾
        if (Constants.SEMESTER_STATUS_SELECTING.equals(semester.getStatus())) {
            Semester leaving = getCurrentSemester();
            if (leaving != null && !Objects.equals(leaving.getId(), semester.getId())) {
                ensureSelectionNotRunning(leaving, "把该学期设为当前学期");
            }
            semester.setIsCurrent(1);
        }

        if (semester.getId() == null) {
            save(semester);
        } else {
            updateById(semester);
            // MyBatis-Plus 默认 NOT_NULL 更新策略不会把 null 写入数据库，
            // 「清空评价开放时间（改回不限制）」需显式置空，否则清空后旧窗口仍然生效
            if (!reviewStartSet) {
                update(Wrappers.<Semester>lambdaUpdate()
                        .set(Semester::getReviewStartTime, null)
                        .set(Semester::getReviewEndTime, null)
                        .eq(Semester::getId, semester.getId()));
            }
        }

        if (Integer.valueOf(1).equals(semester.getIsCurrent())) {
            setCurrent(semester.getId());
        }
        clearSemesterCache();
        log.info("保存学期成功: {}", semester.getSemesterName());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void setCurrent(Long id) {
        Semester semester = getById(id);
        BusinessException.throwIf(semester == null, ResultCode.SEMESTER_NOT_FOUND);

        // 正在选课期间不允许切换当前学期：切换会同时改变选课时间窗口、课程集合与
        // 选课开关的判定基准，学生会在选课过程中被切到另一个学期，已选数据与余量缓存随之错位
        Semester leaving = getCurrentSemester();
        if (leaving != null && !Objects.equals(leaving.getId(), id)) {
            ensureSelectionNotRunning(leaving, "切换当前学期");
        }

        // 清除其他学期的当前标记
        update(Wrappers.<Semester>lambdaUpdate()
                .set(Semester::getIsCurrent, 0)
                .eq(Semester::getIsCurrent, 1));

        update(Wrappers.<Semester>lambdaUpdate()
                .set(Semester::getIsCurrent, 1)
                .eq(Semester::getId, id));

        clearSemesterCache();
        log.info("当前学期已设置为: {}", semester.getSemesterName());
    }

    /**
     * 启动校准：保证「选课中」的学期就是当前学期。
     *
     * <p>历史数据里可能存在「当前学期已结束、另一个学期状态为选课中」的组合，
     * 此时首页抢课时间、学生端倒计时、选课校验都取当前学期，与实际正在选课的学期不一致，
     * 表现为「列表显示选课中、首页显示已结束」。启动时若有且仅有一个选课中的学期，
     * 且当前学期不是它，则自动纠正。</p>
     *
     * <p>存在多条「选课中」属于数据异常，不自动猜测，交由管理员处理。</p>
     */
    @EventListener(ApplicationReadyEvent.class)
    public void alignCurrentSemester() {
        try {
            Semester current = getCurrentSemester();
            if (current != null && Constants.SEMESTER_STATUS_SELECTING.equals(current.getStatus())) {
                return;
            }
            List<Semester> selecting = list(Wrappers.<Semester>lambdaQuery()
                    .eq(Semester::getStatus, Constants.SEMESTER_STATUS_SELECTING));
            if (selecting.size() != 1) {
                return;
            }
            Semester target = selecting.get(0);
            setCurrent(target.getId());
            log.info("[学期校准] 选课中的学期「{}」不是当前学期，已自动设为当前", target.getSemesterName());
        } catch (Exception e) {
            log.warn("[学期校准] 启动检查失败，本次跳过", e);
        }
    }

    /**
     * 校验「正在选课」的学期不允许被切走。
     *
     * <p>口径与 {@code SelectionSwitchService} 一致：Redis 开关不是 {@code off}
     * （键不存在按开启处理）、学期状态为「选课中」、且当前时间处于选课时间窗口内，
     * 三者同时满足才算学生真的在选课。</p>
     *
     * <p>开关只是「预开」而时间窗口未到时（管理端显示「已开启（未生效）」），
     * 学生本来就无法提交选课，此时切换当前学期是安全的，不拦截。</p>
     *
     * @param leaving 即将被切走的当前学期
     * @param action  被拒绝的动作描述，用于拼出可执行的提示
     */
    private void ensureSelectionNotRunning(Semester leaving, String action) {
        if (leaving == null
                || !Constants.SEMESTER_STATUS_SELECTING.equals(leaving.getStatus())
                || !leaving.inSelectionPeriod()) {
            return;
        }
        String state = stringRedisTemplate.opsForValue().get(RedisKeys.SELECTION_SWITCH);
        if ("off".equalsIgnoreCase(state)) {
            return;
        }
        throw new BusinessException(ResultCode.OPERATION_FORBIDDEN,
                "当前学期「" + leaving.getSemesterName() + "」正在选课中，"
                        + "请先在「数据概览」关闭抢课通道，再" + action);
    }

    /**
     * 清理学期相关缓存。学期变更会导致统计维度与选课窗口判断发生变化，
     * 因此需要移除缓存，使后续请求重新从数据库加载。
     */
    private void clearSemesterCache() {
        stringRedisTemplate.delete(RedisKeys.CURRENT_SEMESTER);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteSemester(Long id) {
        Semester semester = getById(id);
        BusinessException.throwIf(semester == null, ResultCode.SEMESTER_NOT_FOUND);
        BusinessException.throwIf(Integer.valueOf(1).equals(semester.getIsCurrent()),
                ResultCode.OPERATION_FORBIDDEN, "当前学期不允许删除");

        Long courseCount = courseMapper.selectCount(Wrappers.<Course>lambdaQuery()
                .eq(Course::getSemesterId, id));
        if (courseCount != null && courseCount > 0) {
            throw new BusinessException(ResultCode.OPERATION_FORBIDDEN,
                    "该学期下存在 " + courseCount + " 门课程，无法删除");
        }

        // 逻辑删除后 uk_semester_code 仍被占用，不释放则同编码学期永远无法重建
        // （例如「误删后重建 2026-2027-1」会直接撞唯一键）。墓碑值带主键，天然唯一
        String tombstone = "#D" + id + "#" + semester.getSemesterCode();
        Semester rename = new Semester();
        rename.setId(id);
        rename.setSemesterCode(tombstone.length() > 30 ? tombstone.substring(0, 30) : tombstone);
        updateById(rename);

        removeById(id);
        clearSemesterCache();
        log.info("删除学期成功: {}", semester.getSemesterName());
    }
}
