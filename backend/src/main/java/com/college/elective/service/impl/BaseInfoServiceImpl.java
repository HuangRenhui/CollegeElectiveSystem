package com.college.elective.service.impl;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.college.elective.common.BusinessException;
import com.college.elective.common.ResultCode;
import com.college.elective.entity.Classroom;
import com.college.elective.entity.CourseSchedule;
import com.college.elective.entity.Department;
import com.college.elective.entity.Major;
import com.college.elective.entity.Student;
import com.college.elective.entity.Teacher;
import com.college.elective.mapper.ClassroomMapper;
import com.college.elective.mapper.CourseScheduleMapper;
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
    private final CourseScheduleMapper courseScheduleMapper;

    // ==================================================================
    //  院系
    // ==================================================================

    @Override
    public List<Department> listDepartments(String keyword) {
        return departmentMapper.selectList(Wrappers.<Department>lambdaQuery()
                .and(StrUtil.isNotBlank(keyword), w -> w
                        .like(Department::getDeptName, keyword)
                        .or().like(Department::getDeptCode, keyword))
                .orderByAsc(Department::getSort)
                .orderByAsc(Department::getId));
    }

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
     * <p>格式 {@code #D{id}#{原编码}}，主键在前保证唯一；三张基础表的编码列均为
     * VARCHAR(30)，超出时截断。</p>
     */
    private String tombstoneCode(Long id, String code) {
        String value = "#D" + id + "#" + (code == null ? "" : code);
        return value.length() > 30 ? value.substring(0, 30) : value;
    }

    // ==================================================================
    //  专业
    // ==================================================================

    @Override
    public List<Major> listMajors(Long deptId, String keyword) {
        return majorMapper.selectList(Wrappers.<Major>lambdaQuery()
                .eq(deptId != null, Major::getDeptId, deptId)
                .and(StrUtil.isNotBlank(keyword), w -> w
                        .like(Major::getMajorName, keyword)
                        .or().like(Major::getMajorCode, keyword))
                .orderByAsc(Major::getMajorCode));
    }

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

    @Override
    public List<Classroom> listClassrooms(String keyword) {
        return classroomMapper.selectList(Wrappers.<Classroom>lambdaQuery()
                .and(StrUtil.isNotBlank(keyword), w -> w
                        .like(Classroom::getRoomNo, keyword)
                        .or().like(Classroom::getBuilding, keyword))
                .orderByAsc(Classroom::getBuilding)
                .orderByAsc(Classroom::getRoomNo));
    }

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

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteClassroom(Long id) {
        Classroom classroom = classroomMapper.selectById(id);
        BusinessException.throwIf(classroom == null, ResultCode.DATA_NOT_FOUND);

        // 教室的引用方是排课明细（course_schedule.classroom_id），课程表没有教室列。
        // 此处曾误用 Course::getDeptId 统计，等于拿「院系ID = 教室ID」去数课程，
        // 既数不到真实占用，又会拦下毫不相干的删除。
        Long scheduleCount = courseScheduleMapper.selectCount(Wrappers.<CourseSchedule>lambdaQuery()
                .eq(CourseSchedule::getClassroomId, id));
        BusinessException.throwIf(scheduleCount != null && scheduleCount > 0,
                ResultCode.OPERATION_FORBIDDEN, "该教室已被课程排课引用，无法删除");
        // 同上：释放 uk_room_no
        Classroom rename = new Classroom();
        rename.setId(id);
        rename.setRoomNo(tombstoneCode(id, classroom.getRoomNo()));
        classroomMapper.updateById(rename);
        classroomMapper.deleteById(id);
    }
}
