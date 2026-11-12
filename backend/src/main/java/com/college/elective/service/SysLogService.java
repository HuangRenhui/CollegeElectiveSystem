package com.college.elective.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.college.elective.common.PageResult;
import com.college.elective.entity.SysLog;

import java.util.List;

/**
 * 操作日志服务。
 */
public interface SysLogService extends IService<SysLog> {

    /**
     * 异步保存操作日志。
     */
    void saveAsync(SysLog sysLog);

    /**
     * 分页查询操作日志。
     */
    PageResult<SysLog> pageLogs(Long pageNum, Long pageSize, String keyword, String module, Integer success);

    /**
     * 清空指定天数之前的历史日志。
     */
    void cleanExpiredLogs(int days);

    /**
     * 查询日志中出现过的业务模块，供筛选下拉使用。
     *
     * @return 模块名列表（去重、按名称排序）
     */
    List<String> listModules();
}
