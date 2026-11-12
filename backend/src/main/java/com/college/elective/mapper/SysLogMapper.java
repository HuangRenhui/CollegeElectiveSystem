package com.college.elective.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.college.elective.entity.SysLog;
import org.apache.ibatis.annotations.Mapper;

import java.util.List;

/**
 * 操作日志 Mapper。
 */
@Mapper
public interface SysLogMapper extends BaseMapper<SysLog> {

    /**
     * 查询日志中出现过的业务模块（去重、按名称排序）。
     *
     * <p>模块名由各接口的 {@code @OperationLog(module = ...)} 决定，前端不应硬编码，
     * 否则新增模块后筛选项里选不到。</p>
     *
     * @return 模块名列表
     */
    List<String> selectDistinctModules();
}
