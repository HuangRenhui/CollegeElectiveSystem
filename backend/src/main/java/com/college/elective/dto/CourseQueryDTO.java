package com.college.elective.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 课程分页查询条件。
 */
@Data
@Schema(description = "课程查询条件")
public class CourseQueryDTO {

    @Schema(description = "页码，从 1 开始")
    private Long pageNum = 1L;

    @Schema(description = "每页条数")
    private Long pageSize = 10L;

    @Schema(description = "课程名称（模糊匹配）")
    private String courseName;

    @Schema(description = "课程编号（模糊匹配）")
    private String courseCode;

    @Schema(description = "学期ID")
    private Long semesterId;

    @Schema(description = "院系ID")
    private Long deptId;

    @Schema(description = "教师ID")
    private Long teacherId;

    @Schema(description = "课程类型：REQUIRED/ELECTIVE/PUBLIC")
    private String courseType;

    @Schema(description = "状态：0-下架 1-正常 2-已结课")
    private Integer status;

    @Schema(description = "是否只看有余量的课程")
    private Boolean onlyAvailable;

    @Schema(description = "是否只看未选的课程（学生视角）")
    private Boolean onlyUnselected;

    /**
     * 学生选课页的列表筛选：all-全部 available-可选 full-已满 selected-已选。
     *
     * <p>为空等价于 all；只有学生端列表会传，管理端课程管理不传。</p>
     */
    @Schema(description = "选课列表筛选：all/available/full/selected，为空等价 all")
    private String selectionFilter;

    /**
     * 排除该学生已选修的课程（同学期 status 为 1/2）。
     *
     * <p>由服务层按登录态或路径参数注入，不接收前端传值：
     * 若允许前端指定，就可能通过改参数查别人的已选过滤结果。</p>
     */
    @Schema(description = "排除该学生已选修的课程（服务层注入，前端无需传）")
    private Long excludeStudentId;

    /**
     * 「已选/可选」筛选所依据的学生ID。
     *
     * <p>同样由服务层注入（学生端取登录态，管理端代选取路径参数），不接收前端传值，
     * 避免通过改参数绕过权限查看他人已选情况。</p>
     */
    @Schema(description = "筛选所依据的学生ID（服务层注入，前端无需传）")
    private Long filterStudentId;
}
