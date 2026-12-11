package com.attendance.controller;

import com.attendance.log.OperationLog;
import com.attendance.mapper.EmployeeMapper;
import com.attendance.model.Employee;
import com.attendance.model.LeaveBalance;
import com.attendance.model.LeaveType;
import com.attendance.service.HolidayService;
import com.attendance.service.LeaveTypeService;
import com.attendance.service.PermissionService;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 通用假期余额：按员工 + 假期类型展示；重算仅管理员。 */
@RestController
@RequestMapping("/api/leave-balances")
public class LeaveBalanceController {
    private final EmployeeMapper employeeRepo;
    private final HolidayService service;
    private final LeaveTypeService leaveTypeService;
    private final PermissionService permission;

    LeaveBalanceController(EmployeeMapper e, HolidayService s,
                           LeaveTypeService leaveTypeService, PermissionService p) {
        this.employeeRepo = e; this.service = s;
        this.leaveTypeService = leaveTypeService; this.permission = p;
    }

    /** 通用余额列表：?year=；部门负责人只见本部门。 */
    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(value = "year", required = false) Integer year) {
        int y = year == null ? LocalDate.now().getYear() : year;
        List<Map<String, Object>> out = new ArrayList<>();
        List<LeaveType> types = leaveTypeService.listAll().stream()
                .filter(LeaveType::isNeedBalance).toList();
        for (Employee e : permission.filterEmployees(employeeRepo.selectList(null))) {
            for (LeaveType type : types) {
                LeaveBalance b = service.getOrCreateBalance(e.getId(), type.getCode(), y);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("employeeId", e.getId());
                m.put("userid", e.getUserid());
                m.put("name", e.getName());
                m.put("deptName", e.getDeptName());
                m.put("year", y);
                m.put("leaveTypeCode", type.getCode());
                m.put("leaveTypeName", type.getName());
                m.put("totalHours", b.getTotalHours());
                m.put("usedHours", b.getUsedHours());
                m.put("remainingHours", b.getRemainingHours());
                out.add(m);
            }
        }
        return out;
    }

    /** 重算通用余额（全局操作，仅管理员；旧 /api/holiday-balances/recalculate 不动）。 */
    @PostMapping("/recalculate")
    @OperationLog(module = "假期余额", action = "重算通用假期余额", detail = "重算 {0} 年通用假期余额")
    public List<LeaveBalance> recalc(@RequestParam(value = "year", required = false) Integer year) {
        permission.requireAdmin();
        int y = year == null ? LocalDate.now().getYear() : year;
        return service.recalculateGeneric(y);
    }
}
