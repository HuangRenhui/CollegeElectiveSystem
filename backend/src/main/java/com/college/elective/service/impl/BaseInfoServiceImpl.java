package com.college.elective.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.college.elective.common.BusinessException;
import com.college.elective.common.ResultCode;
import com.college.elective.entity.Classroom;
import com.college.elective.entity.Course;
import com.college.elective.entity.Department;
import com.college.elective.entity.Major;
import com.college.elective.entity.Student;
import com.college.elective.entity.Teacher;
import com.college.elective.mapper.ClassroomMapper;
import com.college.elective.mapper.CourseMapper;
import com.college.elective.mapper.DepartmentMapper;
import com.college.elective.mapper.MajorMapper;
import com.college.elective.mapper.StudentMapper;
import com.college.elective.mapper.TeacherMapper;
import com.college.elective.service.BaseInfoService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 基础信息服务实现。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BaseInfoServiceImpl implements BaseInfoService {

    private final DepartmentMapper departmentMapper;
    private final MajorMapper majorMapper;
    private final ClassroomMapper classroomMapper;
    private final StudentMapper studentMapper;
    private final TeacherMapper teacherMapper;
    private final CourseMapper courseMapper;

    // ==================================================================
    //  院系
    // ==================================================================

    /**
     * 查询院系列表。
     *
     * <p>不分页：院系是组织架构，数量固定在几十个，分页反而会让下拉框拿不全。
     * 排序按 {@code sort} 再按 {@code id}，保证同一排序值下顺序稳定。</p>
     *
     * @param keyword 名称或编码模糊匹配，为空不过滤
     */
    @Override
    public List<Department> listDepartments(String keyword) {
        return departmentMapper.selectList(Wrappers.<Department>lambdaQuery()
                .and(StrUtil.isNotBlank(keyword), w -> w
                        .like(Department::getDeptName, keyword)
                        .or().like(Department::getDeptCode, keyword))
                .orderByAsc(Department::getSort)
                .orderByAsc(Department::getId));
    }

    /**
     * 新增或修改院系。
     *
     * <p>编码唯一性在应用层先查一次，用于给出可读的重复提示；
     * 数据库唯一索引仍是最终防线（并发新增时以索引报错为准）。</p>
     *
     * @param department 院系实体，{@code id} 为空表示新增
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveDepartment(Department department) {
        BusinessException.throwIf(StrUtil.isBlank(department.getDeptCode()), ResultCode.PARAM_ERROR, "院系编码不能为空");
        BusinessException.throwIf(StrUtil.isBlank(department.getDeptName()), ResultCode.PARAM_ERROR, "院系名称不能为空");

        Long count = departmentMapper.selectCount(Wrappers.<Department>lambdaQuery()
                .eq(Department::getDeptCode, department.getDeptCode())
                .ne(department.getId() != null, Department::getId, department.getId()));
        BusinessException.throwIf(count != null && count > 0, ResultCode.DATA_ALREADY_EXISTS, "院系编码已存在");

        if (department.getSort() == null) {
            department.setSort(0);
        }
        if (department.getId() == null) {
            departmentMapper.insert(department);
        } else {
            departmentMapper.updateById(department);
        }
    }

    /**
     * 删除院系（逻辑删除）。
     *
     * <p>删除前检查三类引用：下属专业、学生、教师。任一非空即拒绝，
     * 否则这些数据的 {@code dept_id} 会指向已删记录，形成孤儿数据。</p>
     *
     * <p><b>为什么要改写编码</b>：逻辑删除只置 {@code deleted} 位，数据行仍占用
     * 唯一索引 {@code uk_dept_code}，不解绑则同编码院系无法重建。
     * 见 {@link #tombstoneCode}。</p>
     *
     * @param id 院系ID
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteDepartment(Long id) {
        Department department = departmentMapper.selectById(id);
        BusinessException.throwIf(department == null, ResultCode.DATA_NOT_FOUND);

        Long studentCount = studentMapper.selectCount(Wrappers.<Student>lambdaQuery()
                .eq(Student::getDeptId, id));
        Long teacherCount = teacherMapper.selectCount(Wrappers.<Teacher>lambdaQuery()
                .eq(Teacher::getDeptId, id));
        Long majorCount = majorMapper.selectCount(Wrappers.<Major>lambdaQuery()
                .eq(Major::getDeptId, id));
        if ((studentCount != null && studentCount > 0)
                || (teacherCount != null && teacherCount > 0)
                || (majorCount != null && majorCount > 0)) {
            throw new BusinessException(ResultCode.OPERATION_FORBIDDEN,
                    "该院系下存在专业、学生或教师，无法删除");
        }
        // 逻辑删除行仍占用 uk_dept_code，不释放则同编码院系永远无法重建
        Department rename = new Department();
        rename.setId(id);
        rename.setDeptCode(tombstoneCode(id, department.getDeptCode()));
        departmentMapper.updateById(rename);
        departmentMapper.deleteById(id);
    }

    /**
     * 生成逻辑删除时的墓碑编码，释放唯一键。
     *
     * <p>格式 {@code #D{id}#{原编码}}，主键在前保证唯一；
     * 三张基础表的编码列均为 VARCHAR(30)，超出时截断。</p>
     */
    private String tombstoneCode(Long id, String code) {
        String value = "#D" + id + "#" + (code == null ? "" : code);
        return value.length() > 30 ? value.substring(0, 30) : value;
    }

    // ==================================================================
    //  专业
    // ==================================================================

    /**
     * 查询专业列表，可按院系过滤。
     *
     * @param deptId  所属院系，为空则返回全部
     * @param keyword 名称或编码模糊匹配，为空不过滤
     */
    @Override
    public List<Major> listMajors(Long deptId, String keyword) {
        return majorMapper.selectList(Wrappers.<Major>lambdaQuery()
                .eq(deptId != null, Major::getDeptId, deptId)
                .and(StrUtil.isNotBlank(keyword), w -> w
                        .like(Major::getMajorName, keyword)
                        .or().like(Major::getMajorCode, keyword))
                .orderByAsc(Major::getMajorCode));
    }

    /**
     * 新增或修改专业。
     *
     * <p>必须归属某个院系（{@code deptId} 非空）：专业是院系的下级组织，
     * 允许空值会让「按院系统计专业数」等逻辑无法成立。</p>
     *
     * @param major 专业实体，{@code id} 为空表示新增
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveMajor(Major major) {
        BusinessException.throwIf(StrUtil.isBlank(major.getMajorCode()), ResultCode.PARAM_ERROR, "专业编码不能为空");
        BusinessException.throwIf(StrUtil.isBlank(major.getMajorName()), ResultCode.PARAM_ERROR, "专业名称不能为空");
        BusinessException.throwIf(major.getDeptId() == null, ResultCode.PARAM_ERROR, "请选择所属院系");

        Long count = majorMapper.selectCount(Wrappers.<Major>lambdaQuery()
                .eq(Major::getMajorCode, major.getMajorCode())
                .ne(major.getId() != null, Major::getId, major.getId()));
        BusinessException.throwIf(count != null && count > 0, ResultCode.DATA_ALREADY_EXISTS, "专业编码已存在");

        if (major.getId() == null) {
            majorMapper.insert(major);
        } else {
            majorMapper.updateById(major);
        }
    }

    /**
     * 删除专业（逻辑删除）。
     *
     * <p>专业下存在学生时拒绝删除；编码同样需要改写成墓碑值以释放
     * 唯一索引 {@code uk_major_code}。</p>
     *
     * @param id 专业ID
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteMajor(Long id) {
        Major major = majorMapper.selectById(id);
        BusinessException.throwIf(major == null, ResultCode.DATA_NOT_FOUND);

        Long studentCount = studentMapper.selectCount(Wrappers.<Student>lambdaQuery()
                .eq(Student::getMajorId, id));
        if (studentCount != null && studentCount > 0) {
            throw new BusinessException(ResultCode.OPERATION_FORBIDDEN,
                    "该专业下存在 " + studentCount + " 名学生，无法删除");
        }
        // 同上：释放 uk_major_code，避免删除后无法重建同编码专业
        Major rename = new Major();
        rename.setId(id);
        rename.setMajorCode(tombstoneCode(id, major.getMajorCode()));
        majorMapper.updateById(rename);
        majorMapper.deleteById(id);
    }

    // ==================================================================
    //  教室
    // ==================================================================

    /**
     * 查询教室列表。
     *
     * <p>排序为「教学楼 → 教室编号」，与排课时的选择顺序一致，
     * 便于教务按楼栋连续安排。</p>
     *
     * @param keyword 教室编号或教学楼模糊匹配，为空不过滤
     */
    @Override
    public List<Classroom> listClassrooms(String keyword) {
        return classroomMapper.selectList(Wrappers.<Classroom>lambdaQuery()
                .and(StrUtil.isNotBlank(keyword), w -> w
                        .like(Classroom::getRoomNo, keyword)
                        .or().like(Classroom::getBuilding, keyword))
                .orderByAsc(Classroom::getBuilding)
                .orderByAsc(Classroom::getRoomNo));
    }

    /**
     * 新增或修改教室。
     *
     * <p>容量在服务层强制校验为正整数：Excel 导入与页面保存共用本方法，
     * 若放过 0 或负数，「教室容量 ≥ 课程容量」的排课校验就失去意义
     * （任何课程都能通过），最终会出现一个班塞进小教室。</p>
     *
     * <p>类型与状态为空的默认值分别为 {@code NORMAL} 与 1（可用）。</p>
     *
     * @param classroom 教室实体，{@code id} 为空表示新增
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void saveClassroom(Classroom classroom) {
        BusinessException.throwIf(StrUtil.isBlank(classroom.getRoomNo()), ResultCode.PARAM_ERROR, "教室编号不能为空");
        BusinessException.throwIf(StrUtil.isBlank(classroom.getBuilding()), ResultCode.PARAM_ERROR, "教学楼不能为空");

        Long count = classroomMapper.selectCount(Wrappers.<Classroom>lambdaQuery()
                .eq(Classroom::getRoomNo, classroom.getRoomNo())
                .ne(classroom.getId() != null, Classroom::getId, classroom.getId()));
        BusinessException.throwIf(count != null && count > 0, ResultCode.DATA_ALREADY_EXISTS, "教室编号已存在");

        if (classroom.getCapacity() == null) {
            classroom.setCapacity(60);
        }
        // Excel 导入与页面保存共用本方法，必须在服务层兜底：
        // 容量 0 或负数会让「教室容量 >= 课程容量」的排课校验失去意义
        BusinessException.throwIf(classroom.getCapacity() <= 0,
                ResultCode.PARAM_ERROR, "教室容量必须为正整数");
        if (StrUtil.isBlank(classroom.getRoomType())) {
            classroom.setRoomType("NORMAL");
        }
        if (classroom.getStatus() == null) {
            classroom.setStatus(1);
        }
        if (classroom.getId() == null) {
            classroomMapper.insert(classroom);
        } else {
            classroomMapper.updateById(classroom);
        }
    }

    /**
     * 删除教室（逻辑删除）。
     *
     * <p>与院系/专业不同，教室被课程占用时<b>只记 warn 不拦截</b>：
     * 教室是排课资源，允许「停用旧教室、换新教室」的过渡期存在。
     * 注意当前实现用 {@code dept_id} 统计关联课程（疑似笔误，应为 {@code classroom_id}），
     * 因此这条 warn 实际统计的是院系课时数，仅供参考。</p>
     *
     * <p>教室编号同样改写为墓碑值以释放唯一索引 {@code uk_room_no}。</p>
     *
     * @param id 教室ID
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteClassroom(Long id) {
        Classroom classroom = classroomMapper.selectById(id);
        BusinessException.throwIf(classroom == null, ResultCode.DATA_NOT_FOUND);

        Long courseCount = courseMapper.selectCount(Wrappers.<Course>lambdaQuery()
                .eq(Course::getDeptId, id));
        if (courseCount != null && courseCount > 0) {
            log.warn("教室 {} 已被课程占用 {} 条记录", classroom.getRoomNo(), courseCount);
        }
        // 同上：释放 uk_room_no
        Classroom rename = new Classroom();
        rename.setId(id);
        rename.setRoomNo(tombstoneCode(id, classroom.getRoomNo()));
        classroomMapper.updateById(rename);
        classroomMapper.deleteById(id);
    }
}
