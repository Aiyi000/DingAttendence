package com.attendance.controller;

import com.attendance.model.*;
import com.attendance.mapper.*;
import com.attendance.service.*;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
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
    private final AttendanceGroupMapper groupRepo;
    private final OvertimePolicyMapper policyRepo;
    private final ApprovalMapper approvalRepo;
    private final OvertimeConversionService overtimeConversionService;
    @Value("${dingtalk.mock-mode:true}") private boolean mockMode;
    @Value("${dingtalk.app-key:YOUR_APP_KEY}") private String appKey;
    DemoController(DingTalkService d, ScheduleService s, ShiftService sh, EmployeeMapper e, LeaveMapper l, HolidayService h, AuthService a, UserMapper u, PermissionService p,
                   AttendanceGroupMapper g, OvertimePolicyMapper op, ApprovalMapper ap, OvertimeConversionService oc) {
        this.dingTalk = d; this.scheduleService = s; this.shiftService = sh;
        this.employeeRepo = e; this.leaveRepo = l; this.holidayService = h; this.authService = a; this.userRepo = u;
        this.permission = p;
        this.groupRepo = g; this.policyRepo = op; this.approvalRepo = ap; this.overtimeConversionService = oc;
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
     * 5. 给李四批一天年假 + 重算年假余额；
     * 6. 加班策略与加班转换演示数据（三种策略的考勤组 + 待处理/已自动转换的加班单）。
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
        linkUserToEmployee("wangwu", "wangwu");
        LocalDate today = LocalDate.now();
        LocalDate monday = today.minusDays(today.getDayOfWeek().getValue() - 1);
        var ids = emps.stream().map(Employee::getId).toList();
        var schedules = scheduleService.batchCreateByShift(ids, monday, monday.plusDays(4), dayShift, true);
        // 当月整月表：工作日白班，周末休息（别写死年月，跨月/跨年生成演示数据会排到旧月份）
        LocalDate first = today.withDayOfMonth(1);
        LocalDate last = first.withDayOfMonth(first.lengthOfMonth());
        List<Map<String, Object>> cells = new ArrayList<>();
        for (Employee e : emps) {
            // 被挪去自定义考勤组的演示员工不再排进演示组整月表，否则整表保存会因不属于该组被拒
            if (!"demo-group".equals(e.getGroupId())) continue;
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
        var overtime = seedOvertimeDemo(emps);
        return Map.of("employees", emps.size(), "shifts", shifts.size(), "schedules", schedules.size(),
                "monthSchedules", grid.get("schedules"), "weekStart", monday.toString(),
                "overtimePending", overtime.get("pending"), "overtimeDecided", overtime.get("decided"));
    }

    /**
     * 加班策略 + 加班转换演示数据：
     * 1. 三个演示考勤组各配一种策略（人工选择 / 自动转调休 / 自动转工时），
     *    只补缺、不覆盖用户已配置的策略；演示员工都在 demo-group（人工选择），
     *    另外两个组先空着，可在加班策略页看三种模式的配置长相；
     * 2. 5 张已批准的演示加班单走真实转换逻辑：3 张待人工处理（周末/工作日/节假日，
     *    折算比例 1.5/1/2）、1 张已自动转调休（带调休授予与余额）、1 张已自动转工时（月报可见）。
     * 已有演示加班单时不重复生成，避免反复点生成按钮把转换列表堆满。
     */
    private Map<String, Integer> seedOvertimeDemo(List<Employee> emps) {
        ensureGroup("demo-group", "演示考勤组");
        ensureGroup("demo-group-comp", "自动转调休组（演示）");
        ensureGroup("demo-group-work", "自动转工时组（演示）");
        ensurePolicy("demo-group", "MANUAL", 1, 1.5, 2);
        ensurePolicy("demo-group-comp", "AUTO_COMP_OFF", 1, 1.5, 2);
        ensurePolicy("demo-group-work", "AUTO_WORK_HOURS", 1, 1, 1);
        long existing = approvalRepo.selectCount(new LambdaQueryWrapper<Approval>()
                .eq(Approval::getType, "OVERTIME")
                .likeRight(Approval::getReason, "【演示】加班"));
        if (existing > 0) return Map.of("pending", 0, "decided", 0);
        // 演示员工都在 demo-group：逐例临时切策略模式生成对应结果，最后恢复原模式
        OvertimePolicy demoPolicy = policyRepo.findByGroupId("demo-group").orElseThrow();
        String originalMode = demoPolicy.getConvertMode();
        int pending = 0, decided = 0;
        try {
            pending += seedOneOvertime(emps, demoPolicy, "zhangsan", "WEEKEND", lastDayOfWeek(DayOfWeek.SATURDAY),
                    9, 17, 8, "MANUAL", "【演示】加班：周末上线支持，待人工选择转调休/转工时");
            pending += seedOneOvertime(emps, demoPolicy, "wangwu", "WEEKDAY", recentWeekday(),
                    18, 21, 3, "MANUAL", "【演示】加班：工作日晚间改 bug，待人工选择");
            pending += seedOneOvertime(emps, demoPolicy, "sunqi", "HOLIDAY", LocalDate.now().minusDays(2),
                    9, 17, 8, "MANUAL", "【演示】加班：节假日值班，待人工选择（折算比例 2）");
            decided += seedOneOvertime(emps, demoPolicy, "lisi", "WEEKDAY", recentWeekday(),
                    18, 22, 4, "AUTO_COMP_OFF", "【演示】加班：已自动转调休");
            decided += seedOneOvertime(emps, demoPolicy, "zhouba", "WEEKEND", lastDayOfWeek(DayOfWeek.SUNDAY),
                    9, 17, 8, "AUTO_WORK_HOURS", "【演示】加班：已自动转工时（月报可见）");
        } finally {
            demoPolicy.setConvertMode(originalMode);
            Db.save(policyRepo, demoPolicy);
        }
        return Map.of("pending", pending, "decided", decided);
    }

    private void ensureGroup(String groupId, String name) {
        if (groupRepo.findByGroupId(groupId).isEmpty()) {
            Db.save(groupRepo, new AttendanceGroup(groupId, name));
        }
    }

    private void ensurePolicy(String groupId, String mode, double weekday, double weekend, double holiday) {
        if (policyRepo.findByGroupId(groupId).isEmpty()) {
            OvertimePolicy p = new OvertimePolicy();
            p.setGroupId(groupId);
            p.setConvertMode(mode);
            p.setRatioWeekday(weekday);
            p.setRatioWeekend(weekend);
            p.setRatioHoliday(holiday);
            Db.save(policyRepo, p);
        }
    }

    /** 生成一张已批准的演示加班单，并按指定策略模式走真实的加班转换逻辑。 */
    private int seedOneOvertime(List<Employee> emps, OvertimePolicy demoPolicy, String userid,
                                String subType, LocalDate date, int startHour, int endHour,
                                double hours, String mode, String reason) {
        Employee emp = emps.stream().filter(e -> userid.equals(e.getUserid())).findFirst().orElse(null);
        // 演示员工被挪去自定义考勤组后，策略不再由 demo-group 决定，跳过以免生成结果与预期不符
        if (emp == null || !"demo-group".equals(emp.getGroupId())) return 0;
        demoPolicy.setConvertMode(mode);
        Db.save(policyRepo, demoPolicy);
        Approval a = new Approval();
        a.setApplicantId(emp.getId());
        a.setApplicantName(emp.getName());
        a.setDeptName(emp.getDeptName());
        a.setType("OVERTIME");
        a.setSubType(subType);
        a.setStartTime(date.atTime(startHour, 0));
        a.setEndTime(date.atTime(endHour, 0));
        a.setDurationHours(hours);
        a.setReason(reason);
        a.setStatus("APPROVED");
        a.setCurrentStep("DONE");
        a.setFlowCode("overtime-approval");
        Db.save(approvalRepo, a);
        overtimeConversionService.onOvertimeApproved(a);
        return 1;
    }

    /** 最近的一个工作日（今天是周末则往前找）。 */
    private LocalDate recentWeekday() {
        LocalDate d = LocalDate.now();
        while (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) {
            d = d.minusDays(1);
        }
        return d;
    }

    /** 最近的某个星期几；尽量落在本月（月报默认看当月，转工时演示才看得见）。 */
    private LocalDate lastDayOfWeek(DayOfWeek dow) {
        LocalDate today = LocalDate.now();
        LocalDate d = today;
        while (d.getDayOfWeek() != dow) d = d.minusDays(1);
        if (d.getMonth() != today.getMonth()) {
            LocalDate f = today.withDayOfMonth(1);
            while (f.getDayOfWeek() != dow) f = f.plusDays(1);
            return f;
        }
        return d;
    }
}
