package com.attendance.controller;

import com.attendance.model.*;
import com.attendance.mapper.*;
import com.attendance.service.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/check")
public class CheckController {
    private final AttendanceCheckService service;
    private final DailyCheckMapper repo;
    private final PermissionService permission;
    CheckController(AttendanceCheckService s, DailyCheckMapper r, PermissionService p) {
        this.service = s; this.repo = r; this.permission = p;
    }

    /** 当日核对结果：部门负责人只能看到本部门员工。 */
    @GetMapping public List<DailyCheckResult> list(@RequestParam("date") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        List<DailyCheckResult> all = repo.findByWorkDate(date);
        Set<Long> scoped = permission.scopedEmployeeIds();
        if (scoped == null) return all;
        return all.stream().filter(c -> scoped.contains(c.getEmployeeId())).toList();
    }

    /** 手动触发当日核对：部门负责人只核对本部门员工。 */
    @PostMapping("/run")
    public List<DailyCheckResult> run(@RequestParam("date") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        Set<Long> scoped = permission.scopedEmployeeIds();
        return service.runCheck(date, scoped);
    }

    /** 每天凌晨 1 点自动核对前一天（定时任务，无登录上下文，不过滤）。 */
    @Scheduled(cron = "0 0 1 * * *")
    public void autoCheckYesterday() { service.runCheck(LocalDate.now().minusDays(1)); }
}
