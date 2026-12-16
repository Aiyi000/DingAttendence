package com.attendance.controller;

import com.attendance.log.OperationLog;
import com.attendance.model.*;
import com.attendance.mapper.*;
import com.attendance.service.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/holiday-balances")
public class HolidayController {
    private final HolidayBalanceMapper repo;
    private final HolidayService service;
    private final EmployeeMapper employeeRepo;
    private final PermissionService permission;
    HolidayController(HolidayBalanceMapper r, HolidayService s, EmployeeMapper e, PermissionService p) {
        this.repo = r; this.service = s; this.employeeRepo = e; this.permission = p;
    }

    /** 假期余额：部门负责人只能看到本部门员工。 */
    @GetMapping public List<Map<String, Object>> list(@RequestParam(value = "year", required = false) Integer yearParam) {
        int year = yearParam != null ? yearParam : LocalDate.now().getYear();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Employee e : permission.filterEmployees(employeeRepo.selectList(null))) {
            HolidayBalance b = service.getOrCreate(e.getId(), year);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("employeeId", e.getId()); m.put("userid", e.getUserid()); m.put("name", e.getName());
            m.put("deptName", e.getDeptName()); m.put("year", year);
            m.put("annualTotal", b.getAnnualTotal()); m.put("annualUsed", b.getAnnualUsed());
            m.put("annualRemaining", b.getAnnualRemaining());
            m.put("annualTotalDays", b.getAnnualTotal() / 8.0);
            m.put("annualRemainingDays", b.getAnnualRemaining() / 8.0);
            m.put("sickUsed", b.getSickUsed()); m.put("personalUsed", b.getPersonalUsed());
            out.add(m);
        }
        return out;
    }

    /** 重新计算本年年假（全局操作，仅管理员；人事由拦截器拦）。 */
    @PostMapping("/recalculate")
    @OperationLog(module = "假期余额", action = "重算年假余额", detail = "重算 {0} 年年假余额")
    public List<HolidayBalance> recalc(@RequestParam(value = "year", required = false) Integer yearParam) {
        int year = yearParam != null ? yearParam : LocalDate.now().getYear();
        permission.requireAdmin();
        return service.recalculateYear(year);
    }
}
