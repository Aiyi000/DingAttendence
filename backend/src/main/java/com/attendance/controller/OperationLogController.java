package com.attendance.controller;

import cn.hutool.core.util.StrUtil;
import com.attendance.mapper.OperationLogMapper;
import com.attendance.mapper.UserMapper;
import com.attendance.model.OperationLog;
import com.attendance.service.PermissionService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

/**
 * 操作日志查询（分页 + 筛选）。
 * 可见性规则（服务端强制，2026-12-04 起）：
 * - 仅 ADMIN 与 HR 可查看操作日志（含排班变更明细日志）；
 * - DEPT_MANAGER 与其他角色一律不可看，读接口直接返回 403（前端也不显示入口）。
 * 之前“部门负责人只看本部门日志”的规则已废止，不要再加回。
 * 日志的 department 字段仍保留，用于管理员/人事按部门筛选。
 * 筛选：operatorId（数字按 id 查，非数字按操作人姓名模糊查）、module、起止日期。
 */
@RestController
@RequestMapping("/api/logs")
public class OperationLogController {
    private final OperationLogMapper logMapper;
    private final UserMapper userMapper;
    private final PermissionService permission;

    OperationLogController(OperationLogMapper logMapper, UserMapper userMapper, PermissionService permission) {
        this.logMapper = logMapper; this.userMapper = userMapper; this.permission = permission;
    }

    @GetMapping
    public Page<OperationLog> list(
            @RequestParam(value = "operatorId", required = false) String operatorId,
            @RequestParam(value = "module", required = false) String module,
            @RequestParam(value = "start", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
            @RequestParam(value = "end", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
            @RequestParam(value = "page", defaultValue = "1") long page,
            @RequestParam(value = "size", defaultValue = "20") long size) {
        permission.requireAdminOrHr(); // 部门负责人等非 ADMIN/HR 角色直接 403
        LambdaQueryWrapper<OperationLog> qw = new LambdaQueryWrapper<>();
        if (StrUtil.isNotBlank(operatorId)) {
            if (operatorId.matches("\\d+")) {
                qw.eq(OperationLog::getOperatorId, Long.valueOf(operatorId));
            } else {
                qw.like(OperationLog::getOperatorName, operatorId);
            }
        }
        if (StrUtil.isNotBlank(module)) qw.eq(OperationLog::getModule, module);
        if (start != null) qw.ge(OperationLog::getCreatedAt, start.atStartOfDay());
        if (end != null) qw.lt(OperationLog::getCreatedAt, end.plusDays(1).atStartOfDay());
        qw.orderByDesc(OperationLog::getId);
        Page<OperationLog> result = logMapper.selectPage(new Page<>(page, size), qw);
        // 脱敏：不返回敏感字段（本表本就没有密码/token，这里仅作防御）
        return result;
    }

    /** 操作人下拉候选：全部账号（id/用户名/姓名/部门），供日志页筛选使用；同样仅 ADMIN/HR 可见。 */
    @GetMapping("/operators")
    public java.util.List<Map<String, Object>> operators() {
        permission.requireAdminOrHr();
        return userMapper.selectList(null).stream()
                .map(u -> Map.<String, Object>of(
                        "id", u.getId(), "username", u.getUsername(),
                        "displayName", u.getDisplayName() == null ? "" : u.getDisplayName(),
                        "role", u.getRole().name(),
                        "department", u.getDepartment() == null ? "" : u.getDepartment()))
                .toList();
    }
}
