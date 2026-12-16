package com.attendance.controller;

import com.attendance.model.*;
import com.attendance.mapper.*;
import com.attendance.service.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/demo")
public class DemoController {
    private final DingTalkService dingTalk;
    private final ScheduleService scheduleService;
    private final ShiftService shiftService;
    private final EmployeeMapper employeeRepo;
    private final LeaveMapper leaveRepo;
    private final HolidayService holidayService;
    private final AuthService authService;
    private final UserMapper userRepo;
    private final PermissionService permission;
    @Value("${dingtalk.mock-mode:true}") private boolean mockMode;
    @Value("${dingtalk.app-key:YOUR_APP_KEY}") private String appKey;
    DemoController(DingTalkService d, ScheduleService s, ShiftService sh, EmployeeMapper e, LeaveMapper l, HolidayService h, AuthService a, UserMapper u, PermissionService p) {
        this.dingTalk = d; this.scheduleService = s; this.shiftService = sh;
        this.employeeRepo = e; this.leaveRepo = l; this.holidayService = h; this.authService = a; this.userRepo = u;
        this.permission = p;
    }

    /** 与 SaTokenConfig 同一口径：演示模式（mock 或未填 AppKey）免登录开放；真实模式仅管理员。 */
    private boolean isMockMode() {
        return mockMode || appKey == null || appKey.isBlank() || appKey.equals("YOUR_APP_KEY");
    }
    /**
     * 一键生成演示数据：
     * 1. 创建 3 个演示班次（白班 / 夜班（跨夜）/ 半天班）；
     * 2. 同步 8 名员工（demo-group）；
     * 3. 本周按白班批量排班；
     * 4. 给演示组排一份当月整月表（工作日白班，周末休息）；
     * 5. 给李四批一天年假 + 重算年假余额。
     */
    /** 演示账号关联员工档案（审批申请人解析：employeeId -> 用户名等于钉钉 userid -> 本部门首人）。 */
    private void linkUserToEmployee(String username, String userid) {
        var user = userRepo.findByUsername(username);
        var emp = employeeRepo.findByUserid(userid);
        if (user.isPresent() && emp.isPresent()
                && !emp.get().getId().equals(user.get().getEmployeeId())) {
            user.get().setEmployeeId(emp.get().getId());
            Db.save(userRepo, user.get());
        }
    }

    @PostMapping("/seed")
    public Map<String, Object> seed() {
        // 真实模式下生成演示数据会覆盖排班并写入已批准请假，仅管理员可执行（SaTokenConfig 注释约定的校验）。
        if (!isMockMode()) permission.requireAdmin();
        authService.ensureSeedUsersForDemo(); // 演示账号（admin / hr / 各部门负责人）；显式生成演示数据时才补齐，普通重启不复活已删账号
        var shifts = shiftService.ensureSeedShifts();
        Shift dayShift = shifts.stream().filter(s -> "DAY".equals(s.getCode())).findFirst().orElseThrow();
        var emps = dingTalk.syncMockEmployees("demo-group");
        // 演示账号关联员工档案（审批申请的申请人解析用）：部门负责人关联本部门第一名员工
        linkUserToEmployee("techmgr", "zhangsan");
        linkUserToEmployee("hrmgr", "zhaoliu");
        linkUserToEmployee("finmgr", "zhouba");
        linkUserToEmployee("hr", "sunqi");
        LocalDate today = LocalDate.now();
        LocalDate monday = today.minusDays(today.getDayOfWeek().getValue() - 1);
        var ids = emps.stream().map(Employee::getId).toList();
        var schedules = scheduleService.batchCreateByShift(ids, monday, monday.plusDays(4), dayShift, true);
        // 当月整月表：工作日白班，周末休息（别写死年月，跨月/跨年生成演示数据会排到旧月份）
        LocalDate first = today.withDayOfMonth(1);
        LocalDate last = first.withDayOfMonth(first.lengthOfMonth());
        List<Map<String, Object>> cells = new ArrayList<>();
        for (Employee e : emps) {
            for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) {
                if (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) continue;
                cells.add(Map.of("employeeId", e.getId(), "date", d.toString(), "shiftId", dayShift.getId()));
            }
        }
        var grid = scheduleService.saveMonthGrid("demo-group", today.getYear(), today.getMonthValue(), cells);
        // 给李四请一天年假（已批准，用于演示“请假=正常”）
        Employee lisi = emps.stream().filter(e -> "lisi".equals(e.getUserid())).findFirst().orElse(emps.get(1));
        LeaveRecord leave = new LeaveRecord();
        leave.setEmployeeId(lisi.getId()); leave.setStartDate(monday.plusDays(1)); leave.setEndDate(monday.plusDays(1));
        leave.setType("ANNUAL"); leave.setHours(8); leave.setStatus("APPROVED"); leave.setReason("年假演示");
        Db.save(leaveRepo, leave);
        holidayService.deductOnApprove(leave);
        holidayService.recalculateYear(today.getYear());
        return Map.of("employees", emps.size(), "shifts", shifts.size(), "schedules", schedules.size(),
                "monthSchedules", grid.get("schedules"), "weekStart", monday.toString());
    }
}
