package com.college.elective.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.college.elective.common.PageResult;
import com.college.elective.dto.StudentDTO;
import com.college.elective.entity.Student;

import java.util.Collection;

/**
 * 学生管理服务。
 */
public interface StudentService extends IService<Student> {

    /**
     * 分页查询学生。
     */
    PageResult<Student> pageStudents(Long pageNum, Long pageSize, String keyword,
                                     Long deptId, Long majorId, Integer gradeYear);

    /**
     * 查询学生详情。
     */
    Student getStudentDetail(Long id);

    /**
     * 新增学生（同时创建登录账号，初始密码为学号）。
     */
    void createStudent(StudentDTO dto);

    /**
     * 修改学生信息。
     */
    void updateStudent(StudentDTO dto);

    /**
     * 删除学生（同时禁用账号）。
     */
    void deleteStudent(Long id);

    /**
     * 启用/禁用学生账号。
     */
    void updateStatus(Long id, Integer status);

    /**
     * 根据用户ID查询学生。
     */
    Student getByUserId(Long userId);

    /**
     * 重算指定学生的已获总学分（{@code student.total_credit}）。
     *
     * <p>口径：已修完（{@code status = 2}）且及格（{@code score >= 60}）的课程学分之和。</p>
     *
     * <p><b>调用时机</b>：成绩发布 / 撤回后必须调用，否则该列会与学生实际的
     * 已修课程脱节（历史上正是因为缺了这一步，列表只能靠实时统计兜底）。</p>
     *
     * @param studentIds 学生ID集合（为空时直接返回）
     */
    void refreshTotalCredit(Collection<Long> studentIds);

    /**
     * 全量重算已获总学分，用于历史数据校正。
     *
     * <p>全表一条 UPDATE 完成（内部按学生分组聚合），不逐人回表。</p>
     *
     * @return 影响行数
     */
    int refreshAllTotalCredit();
}
