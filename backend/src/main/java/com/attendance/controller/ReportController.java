package com.attendance.controller;

import com.attendance.model.*;
import com.attendance.service.*;
import com.attendance.security.ForbiddenException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/reports")
public class ReportController {
    private final ReportService service;
    private final PermissionService permission;
    ReportController(ReportService s, PermissionService p) { this.service = s; this.permission = p; }

    /** 部门月度报表：部门负责人只能看到本部门那一行；普通员工无权查看。 */
    @GetMapping("/monthly")
    public List<Map<String, Object>> monthly(@RequestParam("year") int year, @RequestParam("month") int month) {
        permission.requireAdminHrOrDeptManager();
        List<Map<String, Object>> rows = service.monthlyReport(year, month);
        String scope = permission.deptScope();
        if (scope == null) return rows;
        return rows.stream().filter(r -> scope.equals(r.get("deptName"))).toList();
    }

    /** 员工月度工时：部门负责人只能看到本部门员工；普通员工无权查看。 */
    @GetMapping("/monthly/employee-hours")
    public List<Map<String, Object>> employeeHours(@RequestParam("year") int year, @RequestParam("month") int month) {
        permission.requireAdminHrOrDeptManager();
        List<Map<String, Object>> rows = service.employeeMonthlyHours(year, month);
        String scope = permission.deptScope();
        if (scope == null) return rows;
        return rows.stream().filter(r -> scope.equals(r.get("deptName"))).toList();
    }

    /**
     * 月度报表逐日明细：部门负责人只能看本部门——请求了其他部门直接 403；
     * 未指定部门时默认看本部门。
     */
    @GetMapping("/monthly-detail")
    public Map<String, Object> monthlyDetail(@RequestParam(value = "groupId", required = false) String groupId,
                                             @RequestParam(value = "dept", required = false) String dept,
                                             @RequestParam("year") int year, @RequestParam("month") int month) {
        permission.requireAdminHrOrDeptManager();
        String scope = permission.deptScope();
        if (scope != null) {
            if (dept != null && !dept.isBlank() && !scope.equals(dept)) {
                throw new ForbiddenException("无权查看其他部门的月度报表");
            }
            dept = scope;
        }
        return service.monthlyDetail(groupId, dept, year, month);
    }
}
