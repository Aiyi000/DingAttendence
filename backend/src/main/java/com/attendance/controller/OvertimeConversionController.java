package com.attendance.controller;

import com.attendance.log.OperationLog;
import com.attendance.mapper.EmployeeMapper;
import com.attendance.mapper.OvertimeConversionMapper;
import com.attendance.mapper.UserMapper;
import com.attendance.model.Employee;
import com.attendance.model.OvertimeConversion;
import com.attendance.model.User;
import com.attendance.service.OvertimeConversionService;
import com.attendance.service.PermissionService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 加班转换处理：HR/ADMIN 看全部，DEPT_MANAGER 只看本部门；
 * 人工处理（decide）权限在 OvertimeConversionService 里再校验一次。
 */
@RestController
@RequestMapping("/api/overtime-conversions")
public class OvertimeConversionController {
    private final OvertimeConversionMapper mapper;
    private final OvertimeConversionService service;
    private final EmployeeMapper employeeMapper;
    private final UserMapper userMapper;
    private final PermissionService permission;

    OvertimeConversionController(OvertimeConversionMapper mapper, OvertimeConversionService service,
                                 EmployeeMapper employeeMapper, UserMapper userMapper, PermissionService permission) {
        this.mapper = mapper; this.service = service;
        this.employeeMapper = employeeMapper; this.userMapper = userMapper; this.permission = permission;
    }

    /** 转换记录列表：?status=PENDING/DECIDED；部门负责人只看本部门；普通员工只看自己的。 */
    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(value = "status", required = false) String status) {
        String scope = permission.deptScope();
        LambdaQueryWrapper<OvertimeConversion> qw = new LambdaQueryWrapper<>();
        if (status != null && !status.isBlank()) qw.eq(OvertimeConversion::getStatus, status);
        if (permission.me().isEmployee()) {
            Long selfId = permission.selfEmployeeId();
            qw.eq(OvertimeConversion::getEmployeeId, selfId == null ? -1L : selfId);
        } else if (scope != null) {
            qw.eq(OvertimeConversion::getDeptName, scope);
        }
        qw.orderByDesc(OvertimeConversion::getId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (OvertimeConversion c : mapper.selectList(qw)) {
            out.add(toRow(c));
        }
        return out;
    }

    /** 按审批单取转换记录：无记录返回 null，不要 404。 */
    @GetMapping("/by-approval/{approvalId}")
    public Map<String, Object> byApproval(@PathVariable("approvalId") Long approvalId) {
        OvertimeConversion c = mapper.findByApprovalId(approvalId).orElse(null);
        if (c == null) return null;
        if (permission.me().isEmployee()) {
            Long selfId = permission.selfEmployeeId();
            if (selfId == null || !selfId.equals(c.getEmployeeId())) {
                throw new com.attendance.security.ForbiddenException("无权查看他人的加班转换");
            }
            return toRow(c);
        }
        String scope = permission.deptScope();
        if (scope != null && !scope.equals(c.getDeptName())) {
            throw new com.attendance.security.ForbiddenException("无权查看其他部门的加班转换");
        }
        return toRow(c);
    }

    /** 人工处理：body {mode, compOffOvertimeHours, workOvertimeHours}。 */
    @PostMapping("/{id}/decide")
    @OperationLog(module = "加班转换", action = "处理加班转换", detail = "处理加班转换 {0}", targetType = "APPROVAL", targetIdExpr = "0")
    public OvertimeConversion decide(@PathVariable("id") Long id, @RequestBody Map<String, Object> body) {
        String mode = body.get("mode") == null ? null : String.valueOf(body.get("mode"));
        Double compOff = body.get("compOffOvertimeHours") == null ? null
                : Double.valueOf(String.valueOf(body.get("compOffOvertimeHours")));
        Double work = body.get("workOvertimeHours") == null ? null
                : Double.valueOf(String.valueOf(body.get("workOvertimeHours")));
        return service.decide(id, mode, compOff, work);
    }

    private Map<String, Object> toRow(OvertimeConversion c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("approvalId", c.getApprovalId());
        m.put("employeeId", c.getEmployeeId());
        Employee e = c.getEmployeeId() == null ? null : employeeMapper.selectById(c.getEmployeeId());
        m.put("employeeName", e == null ? null : e.getName());
        m.put("deptName", c.getDeptName());
        m.put("overtimeDate", c.getOvertimeDate());
        m.put("overtimeHours", c.getOvertimeHours());
        m.put("subType", c.getSubType());
        m.put("mode", c.getMode());
        m.put("status", c.getStatus());
        m.put("compOffHours", c.getCompOffHours());
        m.put("workHours", c.getWorkHours());
        m.put("ratioApplied", c.getRatioApplied());
        m.put("decidedBy", c.getDecidedBy());
        // 决定人姓名（只返 userId 时前端会直接显示数字，见验证记录）。
        User decidedByUser = c.getDecidedBy() == null ? null : userMapper.selectById(c.getDecidedBy());
        m.put("decidedByName", decidedByUser == null ? null
                : (decidedByUser.getDisplayName() == null || decidedByUser.getDisplayName().isBlank()
                        ? decidedByUser.getUsername() : decidedByUser.getDisplayName()));
        m.put("decidedAt", c.getDecidedAt());
        m.put("expiresAt", c.getExpiresAt());
        m.put("createdAt", c.getCreatedAt());
        m.put("updatedAt", c.getUpdatedAt());
        return m;
    }
}
