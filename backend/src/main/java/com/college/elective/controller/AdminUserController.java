package com.college.elective.controller;

import com.college.elective.aspect.OperationLog;
import com.college.elective.common.PageResult;
import com.college.elective.common.Result;
import com.college.elective.entity.SysLog;
import com.college.elective.service.LoginLockService;
import com.college.elective.service.SelectionSwitchService;
import com.college.elective.service.SysLogService;
import com.college.elective.service.SysUserService;
import com.college.elective.vo.LoginLockVO;
import com.college.elective.vo.SelectionSwitchVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 管理员系统管理接口：操作日志、密码重置、缓存开关。
 */
@Tag(name = "11-系统管理（管理员）", description = "操作日志、密码重置、选课开关")
@RestController
@RequestMapping("/admin/system")
@RequiredArgsConstructor
public class AdminUserController {

    private final SysLogService sysLogService;
    private final SysUserService sysUserService;
    private final LoginLockService loginLockService;
    private final SelectionSwitchService selectionSwitchService;

    @Operation(summary = "分页查询操作日志")
    @GetMapping("/logs")
    public Result<PageResult<SysLog>> pageLogs(
            @RequestParam(defaultValue = "1") Long pageNum,
            @RequestParam(defaultValue = "20") Long pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String module,
            @RequestParam(required = false) Integer success) {
        return Result.success(sysLogService.pageLogs(pageNum, pageSize, keyword, module, success));
    }

    @Operation(summary = "操作日志的业务模块列表",
            description = "取日志中实际出现过的模块，供筛选下拉使用，避免前端硬编码")
    @GetMapping("/logs/modules")
    public Result<List<String>> logModules() {
        return Result.success(sysLogService.listModules());
    }

    @Operation(summary = "清理历史操作日志")
    @OperationLog(module = "系统管理", operation = "清理操作日志")
    @DeleteMapping("/logs")
    public Result<Void> cleanLogs(@RequestParam(defaultValue = "90") Integer days) {
        sysLogService.cleanExpiredLogs(days);
        return Result.success(days + " 天前的历史日志已清理完成", null);
    }

    @Operation(summary = "重置用户密码")
    @OperationLog(module = "系统管理", operation = "重置用户密码", saveParam = false)
    @PutMapping("/users/{userId}/password")
    public Result<Void> resetPassword(@PathVariable Long userId,
                                      @RequestParam(defaultValue = "123456") String newPassword) {
        sysUserService.resetPassword(userId, newPassword);
        return Result.success("密码重置成功", null);
    }

    @Operation(summary = "切换选课开关", description = "open-开启选课 off-关闭选课")
    @OperationLog(module = "系统管理", operation = "切换选课开关")
    @PutMapping("/selection-switch/{state}")
    public Result<Void> switchSelection(@PathVariable String state) {
        boolean on = !"off".equalsIgnoreCase(state);
        selectionSwitchService.switchTo(on);
        return Result.success("选课开关已" + (on ? "开启" : "关闭"), null);
    }

    @Operation(summary = "查询选课开关状态", description = "返回 Redis 动态开关原始值：on/off")
    @GetMapping("/selection-switch")
    public Result<String> selectionSwitch() {
        return Result.success(selectionSwitchService.isSwitchOn() ? "on" : "off");
    }

    @Operation(summary = "查询选课通道综合状态",
        description = "合并 Redis 开关、配置开关、当前学期状态与选课时间窗口，给出学生实际能否选课及不可用原因")
    @GetMapping("/selection-switch/status")
    public Result<SelectionSwitchVO> selectionSwitchStatus() {
        return Result.success(selectionSwitchService.getStatus());
    }

    // ==================== 登录失败锁定 ====================

    @Operation(summary = "查询登录失败锁定",
        description = "列出 Redis 中仍存在的失败计数：ACCOUNT 为「账号+来源IP」（阈值 5），IP 为「来源IP」跨账号累计（阈值 30）")
    @GetMapping("/login-locks")
    public Result<List<LoginLockVO>> loginLocks() {
        return Result.success(loginLockService.listLocks());
    }

    @Operation(summary = "按账号解除登录锁定", description = "清除该账号在所有来源 IP 下的失败计数")
    @OperationLog(module = "系统管理", operation = "解除登录锁定(账号)")
    @DeleteMapping("/login-locks/account/{username}")
    public Result<Integer> unlockAccount(@PathVariable String username) {
        int removed = loginLockService.unlockAccount(username);
        return Result.success(removed > 0
            ? "已解除该账号的登录锁定（清理 " + removed + " 条计数）"
            : "该账号当前未被锁定", removed);
    }

    @Operation(summary = "按来源IP解除登录锁定",
        description = "清除该 IP 的跨账号计数，以及该 IP 下的账号维度计数")
    @OperationLog(module = "系统管理", operation = "解除登录锁定(IP)")
    @DeleteMapping("/login-locks/ip/{ip}")
    public Result<Integer> unlockIp(@PathVariable String ip) {
        int removed = loginLockService.unlockIp(ip);
        return Result.success(removed > 0
            ? "已解除该来源 IP 的登录锁定（清理 " + removed + " 条计数）"
            : "该来源 IP 当前未被锁定", removed);
    }

    @Operation(summary = "清除全部登录失败计数",
        description = "用于批量解封；会同时清空账号维度与 IP 维度，操作会记入审计日志")
    @OperationLog(module = "系统管理", operation = "清除全部登录锁定")
    @DeleteMapping("/login-locks")
    public Result<Integer> unlockAll() {
        int removed = loginLockService.unlockAll();
        return Result.success("已清除全部登录失败计数（" + removed + " 条）", removed);
    }
}
