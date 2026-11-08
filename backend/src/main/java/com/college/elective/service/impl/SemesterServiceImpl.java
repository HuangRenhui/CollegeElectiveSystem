package com.college.elective.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.college.elective.common.BusinessException;
import com.college.elective.common.Constants;
import com.college.elective.common.PageResult;
import com.college.elective.common.ResultCode;
import com.college.elective.entity.Course;
import com.college.elective.entity.Semester;
import com.college.elective.mapper.CourseMapper;
import com.college.elective.mapper.SemesterMapper;
import com.college.elective.service.SemesterService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 学期服务实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SemesterServiceImpl extends ServiceImpl<SemesterMapper, Semester> implements SemesterService {

    private final CourseMapper courseMapper;

    /**
     * 分页查询学期列表。
     *
     * <p>排序固定为「当前学期优先，其次按开课日期倒序」，因此学生端与教务端的
     * 下拉框顺序一致，不会因人而异。</p>
     *
     * @param pageNum  页码，为 {@code null} 或非正数时由分页插件归一化为 1
     * @param pageSize 每页条数，上限 {@code Pages.MAX_SIZE}
     * @param keyword  学期名称模糊匹配，为空则不过滤
     */
    @Override
    public PageResult<Semester> pageSemesters(Long pageNum, Long pageSize, String keyword) {
        IPage<Semester> page = page(new Page<>(pageNum, pageSize), Wrappers.<Semester>lambdaQuery()
                .like(StrUtil.isNotBlank(keyword), Semester::getSemesterName, keyword)
                .orderByDesc(Semester::getIsCurrent)
                .orderByDesc(Semester::getStartDate));
        return PageResult.of(page);
    }

    /**
     * 查询全部学期（不分页），供下拉选择使用。
     *
     * <p>学期总数量级很小（每年 2 个），这里刻意不分页：
     * 分页反而会让前端下拉框拿不全。</p>
     */
    @Override
    public List<Semester> listAll() {
        return list(Wrappers.<Semester>lambdaQuery()
                .orderByDesc(Semester::getIsCurrent)
                .orderByDesc(Semester::getStartDate));
    }

    /**
     * 获取当前学期。
     *
     * <p>{@code is_current=1} 理论上全表唯一（切换时会先把其它学期的标记清零），
     * 但历史数据可能残留多条，因此加 {@code LIMIT 1} 兜底，
     * 避免 {@code getOne} 在多行时直接抛异常。</p>
     *
     * @return 当前学期，未设置时返回 {@code null}
     */
    @Override
    public Semester getCurrentSemester() {
        return getOne(Wrappers.<Semester>lambdaQuery()
                .eq(Semester::getIsCurrent, 1)
                .last("LIMIT 1"));
    }

    /**
     * 获取当前学期ID，未设置当前学期时返回 {@code null}。
     *
     * <p>调用方需自行处理 {@code null}（例如新增课程时提示「请先设置当前学期」），
     * 这里不抛异常是为了让「查询类」方法保持无副作用。</p>
     */
    @Override
    public Long getCurrentSemesterId() {
        Semester semester = getCurrentSemester();
        return semester == null ? null : semester.getId();
    }

    /**
     * 新增或修改学期。
     *
     * <p>校验顺序：日期区间 → 志愿填报窗口 → 评价开放窗口 → 学期编码唯一 →
     * 默认值填充 → 落库 → 若标记为当前学期则同步切换。</p>
     *
     * <p><b>三处容易忽略的细节</b>：</p>
     * <ul>
     *   <li>志愿填报窗口要求「结束严格晚于开始」：相等会写出零长度窗口，
     *       学生端倒计时立即结束但阶段仍显示「填报中」；</li>
     *   <li>评价开放时间要求同时设置或同时留空：只设一端会让
     *       {@code Semester#inReviewPeriod()} 静默按「不限制」处理，属教务误配；</li>
     *   <li>修改时若清空了评价时间，需显式 {@code set null}：
     *       MyBatis-Plus 默认 NOT_NULL 更新策略不会写 null，
     *       否则「清空评价窗口」这个操作实际不生效。</li>
     * </ul>
     *
     * @param semester 学期实体，{@code id} 为空表示新增
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveSemester(Semester semester) {
        if (semester.getStartDate() != null && semester.getEndDate() != null
                && semester.getStartDate().isAfter(semester.getEndDate())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "开始日期不能晚于结束日期");
        }
        // 相等会写出零长度填报窗口（学生端倒计时立即结束，阶段却仍是填报中），故要求严格晚于
        if (semester.getWishStartTime() != null && semester.getWishEndTime() != null
                && !semester.getWishEndTime().isAfter(semester.getWishStartTime())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "志愿填报截止时间必须晚于开始时间");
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
        log.info("保存学期成功: {}", semester.getSemesterName());
    }

    /**
     * 把指定学期设为当前学期。
     *
     * <p>「当前学期」是全局单值标记，因此必须先清零其它学期再置位，
     * 两步放在同一事务里，避免中间态出现「两个当前学期」或「没有当前学期」。
     * 若只做置位不做清零，一旦历史数据残留多条 {@code is_current=1}，
     * {@code getCurrentSemester()} 取到哪个学期将变得不确定。</p>
     *
     * @param id 目标学期ID
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void setCurrent(Long id) {
        Semester semester = getById(id);
        BusinessException.throwIf(semester == null, ResultCode.SEMESTER_NOT_FOUND);

        // 清除其他学期的当前标记
        update(Wrappers.<Semester>lambdaUpdate()
                .set(Semester::getIsCurrent, 0)
                .eq(Semester::getIsCurrent, 1));

        update(Wrappers.<Semester>lambdaUpdate()
                .set(Semester::getIsCurrent, 1)
                .eq(Semester::getId, id));

        log.info("当前学期已设置为: {}", semester.getSemesterName());
    }

    /**
     * 删除学期（逻辑删除）。
     *
     * <p>删除前有两道保护：当前学期不允许删除；学期下存在课程则不允许删除。
     * 后者是为了避免课程变成「孤儿」，其 {@code semester_id} 指向一条已删记录，
     * 导致选课、课表、成绩等模块查不到学期信息。</p>
     *
     * <p><b>为什么要改写学期编码</b>：逻辑删除只是把 {@code deleted} 置位，
     * 数据行仍占用唯一索引 {@code uk_semester_code}。若不解绑，
     * 同编码的学期在重新创建时会撞唯一键报错。这里把编码改写为
     * {@code #D{id}#{原编码}} 并截断到 30 字符以适配字段长度。</p>
     *
     * @param id 学期ID
     */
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

        // 逻辑删除行仍占用 uk_semester_code，不释放则同编码学期无法重建
        String tombstone = "#D" + id + "#" + semester.getSemesterCode();
        Semester rename = new Semester();
        rename.setId(id);
        rename.setSemesterCode(tombstone.length() > 30 ? tombstone.substring(0, 30) : tombstone);
        updateById(rename);

        removeById(id);
        log.info("删除学期成功: {}", semester.getSemesterName());
    }
}
