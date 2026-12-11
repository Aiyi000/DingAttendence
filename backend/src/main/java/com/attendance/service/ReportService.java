package com.attendance.service;

import com.attendance.model.*;
import com.attendance.mapper.*;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;

/** 月度部门报表服务。 */
@Service
public class ReportService {
    private final EmployeeMapper employeeRepo;
    private final ScheduleMapper scheduleRepo;
    private final AttendanceRecordMapper recordRepo;
    private final DailyCheckMapper checkRepo;
    private final LeaveMapper leaveRepo;
    private final HolidayBalanceMapper balanceRepo;
    private final ShiftService shiftService;
    private final OvertimeConversionMapper conversionRepo;

    @Value("${attendance.check.late-tolerance-minutes:15}") private int lateTolerance;
    @Value("${attendance.check.early-tolerance-minutes:15}") private int earlyTolerance;

    ReportService(EmployeeMapper e, ScheduleMapper s, AttendanceRecordMapper r,
                  DailyCheckMapper c, LeaveMapper l, HolidayBalanceMapper b,
                  ShiftService sh, OvertimeConversionMapper conversionRepo) {
        this.employeeRepo = e; this.scheduleRepo = s; this.recordRepo = r;
        this.checkRepo = c; this.leaveRepo = l; this.balanceRepo = b;
        this.shiftService = sh; this.conversionRepo = conversionRepo;
    }

    /**
     * 本月已处理的加班转工时之和（overtimeDate 落在当月、status=DECIDED 的转换记录的 workHours）。
     * 只计入月度报表“实际工作时长”下的“加班转工时”单独一列，不改打卡核对、不影响迟到缺勤、
     * 不计入应出勤；actualHours 不动。
     */
    private double convertedWorkHours(Set<Long> empIds, LocalDate start, LocalDate end) {
        return conversionRepo.selectList(new LambdaQueryWrapper<OvertimeConversion>()
                        .eq(OvertimeConversion::getStatus, "DECIDED")
                        .ge(OvertimeConversion::getOvertimeDate, start)
                        .le(OvertimeConversion::getOvertimeDate, end)).stream()
                .filter(c -> empIds.contains(c.getEmployeeId()))
                .mapToDouble(OvertimeConversion::getWorkHours).sum();
    }

    public List<Map<String, Object>> monthlyReport(int year, int month) {
        LocalDate start = LocalDate.of(year, month, 1);
        LocalDate end = start.withDayOfMonth(start.lengthOfMonth());
        Map<String, List<Employee>> byDept = employeeRepo.selectList(null).stream()
                .collect(Collectors.groupingBy(e -> e.getDeptName() == null ? "未分部门" : e.getDeptName()));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (var entry : byDept.entrySet()) {
            Set<Long> empIds = entry.getValue().stream().map(Employee::getId).collect(Collectors.toSet());
            double scheduled = scheduleRepo.findByWorkDateBetween(start, end).stream()
                    .filter(s -> empIds.contains(s.getEmployeeId())).mapToDouble(Schedule::getScheduledHours).sum();
            double actual = recordRepo.findByWorkDateBetween(start, end).stream()
                    .filter(r -> empIds.contains(r.getEmployeeId())).mapToDouble(AttendanceRecord::getWorkHours).sum();
            List<DailyCheckResult> checks = checkRepo.findByWorkDateBetween(start, end).stream()
                    .filter(c -> empIds.contains(c.getEmployeeId())).toList();
            long normal = checks.stream().filter(c -> "NORMAL".equals(c.getStatus())).count();
            long abnormal = checks.stream().filter(c -> "ABNORMAL".equals(c.getStatus())).count();
            double leaveHours = leaveRepo.findApprovedInRange(start, end).stream()
                    .filter(l -> empIds.contains(l.getEmployeeId())).mapToDouble(LeaveRecord::getHours).sum();
            double remainingAnnual = entry.getValue().stream()
                    .mapToDouble(e -> balanceRepo.findByEmployeeIdAndBalanceYear(e.getId(), year)
                            .map(HolidayBalance::getAnnualRemaining).orElse(0.0)).sum();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("deptName", entry.getKey());
            row.put("employeeCount", entry.getValue().size());
            row.put("scheduledHours", Math.round(scheduled * 100.0) / 100.0);
            row.put("actualHours", Math.round(actual * 100.0) / 100.0);
            row.put("convertedWorkHours",
                    Math.round(convertedWorkHours(empIds, start, end) * 100.0) / 100.0);
            row.put("normalCount", normal);
            row.put("abnormalCount", abnormal);
            row.put("leaveHours", leaveHours);
            row.put("remainingAnnualLeaveHours", Math.round(remainingAnnual * 100.0) / 100.0);
            rows.add(row);
        }
        rows.sort(Comparator.comparing(r -> (String) r.get("deptName")));
        return rows;
    }

    /** 员工月度工时：排班小时 vs 实际工时（按部门、排班表行顺序、姓名排序，与月度明细一致）。 */
    public List<Map<String, Object>> employeeMonthlyHours(int year, int month) {
        LocalDate start = LocalDate.of(year, month, 1);
        LocalDate end = start.withDayOfMonth(start.lengthOfMonth());
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Employee> employees = new ArrayList<>(employeeRepo.selectList(null));
        employees.sort(Comparator.comparing(Employee::getDeptName, Comparator.nullsFirst(String::compareTo))
                .thenComparing(e -> e.getSortOrder() == null ? 0 : e.getSortOrder())
                .thenComparing(Employee::getName, Comparator.nullsFirst(String::compareTo)));
        for (Employee e : employees) {
            double scheduled = scheduleRepo.findByEmployeeIdAndWorkDateBetween(e.getId(), start, end)
                    .stream().mapToDouble(Schedule::getScheduledHours).sum();
            double actual = recordRepo.findByEmployeeIdAndWorkDateBetween(e.getId(), start, end)
                    .stream().mapToDouble(AttendanceRecord::getWorkHours).sum();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("employeeId", e.getId()); row.put("userid", e.getUserid()); row.put("name", e.getName());
            row.put("deptName", e.getDeptName());
            row.put("scheduledHours", Math.round(scheduled * 100.0) / 100.0);
            row.put("actualHours", Math.round(actual * 100.0) / 100.0);
            row.put("convertedWorkHours",
                    Math.round(convertedWorkHours(Set.of(e.getId()), start, end) * 100.0) / 100.0);
            rows.add(row);
        }
        return rows;
    }

    /**
     * 月度报表逐日明细：一个考勤组（groupId；为空/全部时为所有员工，可再按 dept 部门名过滤）× 一个月。
     * 返回 rows=员工、columns=当月每一天；每格含班次简称、排班小时、上下班打卡时间、实际工时、
     * 核对状态与不匹配原因。不匹配判定优先用已有的 DailyCheckResult；当天尚未核对时，
     * 按与 AttendanceCheckService 相同的规则（迟到/早退各 15 分钟容忍、跨夜班下班按次日算）
     * 现场推算，不写库。
     */
    public Map<String, Object> monthlyDetail(String groupId, String dept, int year, int month) {
        LocalDate first = LocalDate.of(year, month, 1);
        LocalDate last = first.withDayOfMonth(first.lengthOfMonth());
        List<Employee> employees = (groupId == null || groupId.isBlank() || "all".equals(groupId))
                ? employeeRepo.selectList(null) : employeeRepo.findByGroupId(groupId);
        if (dept != null && !dept.isBlank()) {
            // Stream.toList() 返回不可变列表，后面要 sort，必须包一层可变列表
            employees = new ArrayList<>(employees.stream().filter(e -> dept.equals(e.getDeptName())).toList());
        }
        employees.sort(Comparator.comparing(Employee::getDeptName, Comparator.nullsFirst(String::compareTo))
                .thenComparing(e -> e.getSortOrder() == null ? 0 : e.getSortOrder())
                .thenComparing(Employee::getName, Comparator.nullsFirst(String::compareTo)));
        Set<Long> empIds = employees.stream().map(Employee::getId).collect(Collectors.toSet());
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) days.add(d);

        Map<Long, Map<LocalDate, Schedule>> schedByEmp = new HashMap<>();
        for (Schedule s : scheduleRepo.findByWorkDateBetween(first, last)) {
            if (empIds.contains(s.getEmployeeId())) {
                schedByEmp.computeIfAbsent(s.getEmployeeId(), k -> new HashMap<>()).put(s.getWorkDate(), s);
            }
        }
        Map<Long, Map<LocalDate, AttendanceRecord>> recByEmp = new HashMap<>();
        for (AttendanceRecord r : recordRepo.findByWorkDateBetween(first, last)) {
            if (empIds.contains(r.getEmployeeId())) {
                recByEmp.computeIfAbsent(r.getEmployeeId(), k -> new HashMap<>()).put(r.getWorkDate(), r);
            }
        }
        Map<Long, Map<LocalDate, DailyCheckResult>> checkByEmp = new HashMap<>();
        for (DailyCheckResult c : checkRepo.findByWorkDateBetween(first, last)) {
            if (empIds.contains(c.getEmployeeId())) {
                checkByEmp.computeIfAbsent(c.getEmployeeId(), k -> new HashMap<>()).put(c.getWorkDate(), c);
            }
        }
        // 已批准请假：按员工展开到每一天
        Map<Long, Map<LocalDate, LeaveRecord>> leaveByEmp = new HashMap<>();
        for (LeaveRecord l : leaveRepo.findApprovedInRange(first, last)) {
            if (!empIds.contains(l.getEmployeeId())) continue;
            for (LocalDate d = l.getStartDate(); !d.isAfter(l.getEndDate()); d = d.plusDays(1)) {
                if (!d.isBefore(first) && !d.isAfter(last)) {
                    leaveByEmp.computeIfAbsent(l.getEmployeeId(), k -> new HashMap<>()).put(d, l);
                }
            }
        }

        List<Map<String, Object>> empRows = new ArrayList<>();
        for (Employee e : employees) {
            List<Map<String, Object>> cells = new ArrayList<>();
            double totalScheduled = 0, totalActual = 0, leaveHours = 0;
            long normal = 0, abnormal = 0, late = 0, early = 0, absent = 0;
            for (LocalDate d : days) {
                Schedule sch = schedByEmp.getOrDefault(e.getId(), Map.of()).get(d);
                AttendanceRecord rec = recByEmp.getOrDefault(e.getId(), Map.of()).get(d);
                DailyCheckResult chk = checkByEmp.getOrDefault(e.getId(), Map.of()).get(d);
                LeaveRecord leave = leaveByEmp.getOrDefault(e.getId(), Map.of()).get(d);
                Map<String, Object> cell = new LinkedHashMap<>();
                cell.put("date", d.toString());
                if (sch == null) {
                    cell.put("shiftName", "休");
                    cell.put("shiftStart", null); cell.put("shiftEnd", null);
                    cell.put("scheduledHours", 0);
                    cell.put("checkIn", rec == null || rec.getCheckIn() == null ? null : rec.getCheckIn().toString());
                    cell.put("checkOut", rec == null || rec.getCheckOut() == null ? null : rec.getCheckOut().toString());
                    cell.put("actualHours", rec == null ? 0 : rec.getWorkHours());
                    cell.put("status", "REST"); cell.put("mismatch", false); cell.put("reason", "");
                    cell.put("segments", List.of());
                } else {
                    totalScheduled += sch.getScheduledHours();
                    cell.put("shiftName", sch.getShiftName() == null ? "" : sch.getShiftName());
                    cell.put("shiftStart", sch.getStartTime() == null ? null : sch.getStartTime().toString());
                    cell.put("shiftEnd", sch.getEndTime() == null ? null : sch.getEndTime().toString());
                    cell.put("scheduledHours", sch.getScheduledHours());
                    cell.put("checkIn", rec == null || rec.getCheckIn() == null ? null : rec.getCheckIn().toString());
                    cell.put("checkOut", rec == null || rec.getCheckOut() == null ? null : rec.getCheckOut().toString());
                    if (leave != null) {
                        // 已批准请假覆盖当天：与每日核对一致，记正常（请假），实际工时 0
                        cell.put("actualHours", 0);
                        cell.put("status", "NORMAL"); cell.put("mismatch", false);
                        cell.put("reason", "请假（" + leaveTypeName(leave.getType()) + "）");
                        cell.put("segments", SegmentCheck.defsView(defsOf(sch)));
                        leaveHours += leave.getHours() / Math.max(1, leaveDurationDays(leave));
                        normal++;
                    } else if (chk != null) {
                        cell.put("actualHours", chk.getActualHours());
                        totalActual += chk.getActualHours();
                        boolean bad = "ABNORMAL".equals(chk.getStatus());
                        cell.put("status", chk.getStatus());
                        cell.put("mismatch", bad);
                        cell.put("reason", chk.getReason() == null ? "" : chk.getReason());
                        cell.put("segments", chk.getSegmentDetails());
                        if (bad) abnormal++; else normal++;
                    } else if (d.isAfter(LocalDate.now())) {
                        // 未来的排班日：还没到打卡时间，不算异常也不计入正常/异常
                        cell.put("actualHours", 0);
                        cell.put("status", "PENDING"); cell.put("mismatch", false);
                        cell.put("reason", "未到打卡日");
                        cell.put("segments", SegmentCheck.defsView(defsOf(sch)));
                    } else {
                        // 当天尚未核对：按每日核对相同规则（逐段）现场推算（不写库）
                        SegmentCheck.DayResult verdict = evaluateDay(sch, rec);
                        cell.put("actualHours", verdict.actualHours());
                        totalActual += verdict.actualHours();
                        boolean bad = "ABNORMAL".equals(verdict.status());
                        cell.put("status", verdict.status());
                        cell.put("mismatch", bad);
                        cell.put("reason", verdict.reason());
                        cell.put("segments", SegmentCheck.toMaps(verdict.segments()));
                        if (bad) abnormal++; else normal++;
                    }
                }
                // 汇总口径（与 SegmentCheck 的原因文本一致）：原因含“迟到”计迟到、含“早退”计早退、
                // 含“缺勤（无打卡记录）”计缺勤；一天可同时计迟到与早退；请假/休息/未到打卡日不计入
                String dayReason = cell.get("reason") == null ? "" : String.valueOf(cell.get("reason"));
                if (dayReason.contains("迟到")) late++;
                if (dayReason.contains("早退")) early++;
                if (dayReason.contains("缺勤")) absent++;
                cells.add(cell);
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("employeeId", e.getId()); row.put("userid", e.getUserid()); row.put("name", e.getName());
            row.put("deptName", e.getDeptName() == null ? "" : e.getDeptName());
            row.put("totalScheduledHours", Math.round(totalScheduled * 100.0) / 100.0);
            row.put("totalActualHours", Math.round(totalActual * 100.0) / 100.0);
            row.put("normalCount", normal); row.put("abnormalCount", abnormal);
            row.put("lateCount", late); row.put("earlyCount", early); row.put("absentCount", absent);
            row.put("leaveHours", Math.round(leaveHours * 100.0) / 100.0);
            row.put("remainingAnnualLeaveHours", Math.round(balanceRepo
                    .findByEmployeeIdAndBalanceYear(e.getId(), year)
                    .map(HolidayBalance::getAnnualRemaining).orElse(0.0) * 100.0) / 100.0);
            row.put("cells", cells);
            empRows.add(row);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("groupId", groupId == null ? "all" : groupId);
        out.put("dept", dept == null ? "" : dept);
        out.put("year", year); out.put("month", month);
        out.put("days", days.stream().map(LocalDate::toString).toList());
        out.put("employees", empRows);
        return out;
    }

    /** 排班对应的段定义（有班次用班次的段，否则按起止时间拼成一段）。 */
    private List<SegmentCheck.SegDef> defsOf(Schedule sch) {
        if (sch.getShiftId() != null) {
            Shift shift = shiftService.getOrNull(sch.getShiftId());
            return shift == null ? SegmentCheck.singleSegment(sch.getStartTime(), sch.getEndTime())
                    : SegmentCheck.segmentsOf(shift);
        }
        return SegmentCheck.singleSegment(sch.getStartTime(), sch.getEndTime());
    }

    /**
     * 与 AttendanceCheckService.runCheck 相同的核对规则（逐段，纯推算，不写库）：
     * 每段单独匹配上下班打卡，迟到/早退超过容忍分钟数=该段异常；跨夜段下班按次日算。
     */
    private SegmentCheck.DayResult evaluateDay(Schedule sch, AttendanceRecord rec) {
        List<LocalTime> punches = rec == null ? List.of() : rec.getPunches();
        return SegmentCheck.evaluate(defsOf(sch), punches, sch.getWorkDate(), lateTolerance, earlyTolerance);
    }

    private int leaveDurationDays(LeaveRecord l) {
        if (l.getStartDate() == null || l.getEndDate() == null) return 1;
        return (int) (l.getEndDate().toEpochDay() - l.getStartDate().toEpochDay() + 1);
    }

    private String leaveTypeName(String t) {
        return switch (t == null ? "" : t) {
            case "ANNUAL" -> "年假"; case "SICK" -> "病假"; case "PERSONAL" -> "事假"; default -> "其他假";
        };
    }
}
