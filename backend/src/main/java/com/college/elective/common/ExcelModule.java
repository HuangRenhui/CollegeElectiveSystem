package com.college.elective.common;

import lombok.Getter;

import java.util.List;

/**
 * Excel 导入模块定义：表头、填写说明与编码。
 *
 * <p>表头顺序即列顺序，导入时按位置取值——**调整表头必须同步改解析代码**，
 * 否则会出现「数据串列」。模板与解析共用本枚举，避免两边各写一份。</p>
 */
@Getter
public enum ExcelModule {

    COURSE("course", "课程", "课程管理",
        List.of("课程代码", "课程名称", "学期编码", "院系编码", "教师工号",
            "学分", "学时", "课程类型", "考核方式", "容量", "教材", "课程简介"),
        List.of(
            new String[]{"课程代码", "必填", "全校唯一，如 CS1001"},
            new String[]{"课程名称", "必填", "如 数据结构"},
            new String[]{"学期编码", "必填", "与学期管理中的编码一致，如 2026-2027-1"},
            new String[]{"院系编码", "必填", "与院系管理中的编码一致，如 CS"},
            new String[]{"教师工号", "选填", "与教师管理中的工号一致；留空表示暂不指定授课教师"},
            new String[]{"学分", "必填", "不小于 0.5 的小数，如 3 或 2.5"},
            new String[]{"学时", "必填", "正整数，如 48"},
            new String[]{"课程类型", "必填", "必修 / 选修 / 公选（也接受 REQUIRED / ELECTIVE / PUBLIC）"},
            new String[]{"考核方式", "选填", "考试 / 考查，留空默认「考试」"},
            new String[]{"容量", "必填", "正整数，如 60"},
            new String[]{"教材", "选填", "教材名称"},
            new String[]{"课程简介", "选填", "不超过 500 字"})),

    STUDENT("student", "学生", "学生管理",
        List.of("学号", "姓名", "性别", "手机号", "邮箱", "院系编码", "专业编码", "班级", "年级", "入学年份"),
        List.of(
            new String[]{"学号", "必填", "全校唯一，同时作为登录账号，如 2026010101"},
            new String[]{"姓名", "必填", "如 张三"},
            new String[]{"性别", "选填", "男 / 女，留空为未知"},
            new String[]{"手机号", "选填", "11 位手机号"},
            new String[]{"邮箱", "选填", "如 zhangsan@example.com"},
            new String[]{"院系编码", "必填", "与院系管理中的编码一致"},
            new String[]{"专业编码", "必填", "与专业管理中的编码一致，且须属于所选院系"},
            new String[]{"班级", "选填", "如 计科2026-1"},
            new String[]{"年级", "选填", "1~8 的整数，留空默认 1"},
            new String[]{"入学年份", "选填", "如 2026"})),

    TEACHER("teacher", "教师", "教师管理",
        List.of("工号", "姓名", "性别", "手机号", "邮箱", "院系编码", "职称", "研究方向"),
        List.of(
            new String[]{"工号", "必填", "全校唯一，同时作为登录账号，如 T1001"},
            new String[]{"姓名", "必填", "如 李四"},
            new String[]{"性别", "选填", "男 / 女，留空为未知"},
            new String[]{"手机号", "选填", "11 位手机号"},
            new String[]{"邮箱", "选填", "如 lisi@example.com"},
            new String[]{"院系编码", "必填", "与院系管理中的编码一致"},
            new String[]{"职称", "选填", "如 教授 / 副教授 / 讲师"},
            new String[]{"研究方向", "选填", "如 分布式系统"})),

    DEPARTMENT("department", "院系", "基础信息-院系",
        List.of("院系编码", "院系名称", "负责人", "联系电话", "描述", "排序"),
        List.of(
            new String[]{"院系编码", "必填", "全校唯一，如 CS"},
            new String[]{"院系名称", "必填", "如 计算机学院"},
            new String[]{"负责人", "选填", "院长姓名"},
            new String[]{"联系电话", "选填", "办公电话"},
            new String[]{"描述", "选填", "院系简介"},
            new String[]{"排序", "选填", "整数，越小越靠前，留空为 0"})),

    MAJOR("major", "专业", "基础信息-专业",
        List.of("专业编码", "专业名称", "院系编码", "培养层次", "学制", "描述"),
        List.of(
            new String[]{"专业编码", "必填", "全校唯一，如 CS01"},
            new String[]{"专业名称", "必填", "如 计算机科学与技术"},
            new String[]{"院系编码", "必填", "与院系管理中的编码一致"},
            new String[]{"培养层次", "选填", "本科 / 专科 / 研究生，留空为本科"},
            new String[]{"学制", "选填", "整数年数，如 4"},
            new String[]{"描述", "选填", "专业简介"})),

    CLASSROOM("classroom", "教室", "基础信息-教室",
        List.of("教室编号", "楼栋", "容量", "教室类型", "状态"),
        List.of(
            new String[]{"教室编号", "必填", "全校唯一，如 A101"},
            new String[]{"楼栋", "选填", "如 第一教学楼"},
            new String[]{"容量", "必填", "正整数，如 60"},
            new String[]{"教室类型", "选填", "普通 / 多媒体 / 实验室 / 体育馆（默认 普通）"},
            new String[]{"状态", "选填", "可用 / 停用（默认 可用）"}));

    /** 接口路径里的模块标识 */
    private final String code;
    /** 中文名，用于文件名与提示 */
    private final String title;
    /** 分组名，用于日志与页面提示 */
    private final String group;
    /** 表头（即列顺序） */
    private final List<String> headers;
    /** 填写说明：[列名, 是否必填, 说明] */
    private final List<String[]> guide;

    ExcelModule(String code, String title, String group, List<String> headers, List<String[]> guide) {
        this.code = code;
        this.title = title;
        this.group = group;
        this.headers = headers;
        this.guide = guide;
    }

    public static ExcelModule of(String code) {
        for (ExcelModule module : values()) {
            if (module.code.equalsIgnoreCase(code)) {
                return module;
            }
        }
        throw new BusinessException(ResultCode.PARAM_ERROR, "不支持的导入模块：" + code);
    }
}
