package com.attendance.service;

import com.attendance.model.*;
import com.attendance.mapper.*;
import com.attendance.security.ForbiddenException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

/** 排班服务：批量排班 + 月度排班表（一个组、一个月，整表保存）。 */
@Service
public class ScheduleService {
    private final ScheduleMapper repo;
    private final ShiftMapper shiftRepo;
    private final EmployeeMapper employeeRepo;
    private final ShiftService shiftService;
    private final WorkCalendarService workCalendar;

    ScheduleService(ScheduleMapper repo, ShiftMapper shiftRepo, EmployeeMapper employeeRepo,
                    ShiftService shiftService, WorkCalendarService workCalendar) {
        this.repo = repo; this.shiftRepo = shiftRepo; this.employeeRepo = employeeRepo;
        this.shiftService = shiftService; this.workCalendar = workCalendar;
    }

    @Transactional
    public List<Schedule> batchCreate(List<Long> employeeIds, LocalDate start, LocalDate end,
                                      String shiftName, LocalTime startTime, LocalTime endTime,
                                      boolean skipWeekend) {
        // 兼容旧接口：按班次名找到班次则关联 shiftId，工时按班次规则算（含跨夜）
        Long shiftId = null;
        double hours;
        if (shiftName != null) {
            Optional<Shift> shift = shiftRepo.findByName(shiftName);
            if (shift.isPresent()) {
                shiftId = shift.get().getId();
                startTime = shift.get().getStartTime();
                endTime = shift.get().getEndTime();
                hours = shift.get().getWorkHours();
            } else {
                hours = ShiftService.calcWorkHours(startTime, endTime, 0);
            }
        } else {
            hours = ShiftService.calcWorkHours(startTime, endTime, 0);
        }
        List<Schedule> out = new ArrayList<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            // skipWeekend 语义已升级为「跳过休息日」：放假日和周末跳过，调休上班日不跳（参数名保留兼容旧前端）
            if (skipWeekend && workCalendar.isRestDay(d)) continue;
            for (Long empId : employeeIds) {
                Schedule s = repo.findByEmployeeIdAndWorkDate(empId, d).orElseGet(Schedule::new);
                s.setEmployeeId(empId); s.setWorkDate(d); s.setShiftName(shiftName); s.setShiftId(shiftId);
                s.setStartTime(startTime); s.setEndTime(endTime); s.setScheduledHours(hours);
                Db.save(repo, s); out.add(s);
            }
        }
        return out;
    }

    /** 按班次批量排班（新版推荐）：用班次表里的起止时间与工时，支持跨夜班。 */
    @Transactional
    public List<Schedule> batchCreateByShift(List<Long> employeeIds, LocalDate start, LocalDate end,
                                             Shift shift, boolean skipWeekend) {
        return batchCreate(employeeIds, start, end, shift.getName(),
                shift.getStartTime(), shift.getEndTime(), skipWeekend);
    }

    /** 批量排班前校验：班次必须适用于每个目标员工所在的部门。 */
    public void validateShiftForEmployees(Shift shift, List<Long> employeeIds) {
        if (shift == null) return;
        for (Long id : employeeIds) {
            Employee e = employeeRepo.selectById(id);
            if (e == null) continue;
            if (!shiftService.isAvailableForDept(shift, e.getDeptName())) {
                throw new IllegalStateException("班次 " + shift.getName() + " 不适用于 " + e.getDeptName()
                        + "，不能排给 " + e.getName());
            }
        }
    }

    /** 月度排班表数据：一个组（groupId 为空/全部时为所有员工）× 一个月。 */
    public Map<String, Object> getMonthGrid(String groupId, int year, int month) {
        return getMonthGrid(groupId, year, month, null);
    }

    /** 带部门范围的月度排班表：deptScope 非空时只返回该部门的员工（部门负责人用）。 */
    public Map<String, Object> getMonthGrid(String groupId, int year, int month, String deptScope) {
        return getMonthGrid(groupId, year, month, deptScope, null);
    }

    /** 带可见范围的月度排班表：onlyIds 非空时只返回这些员工（普通员工只看自己用）。 */
    public Map<String, Object> getMonthGrid(String groupId, int year, int month, String deptScope,
                                            java.util.Set<Long> onlyIds) {
        LocalDate first = LocalDate.of(year, month, 1);
        LocalDate last = first.withDayOfMonth(first.lengthOfMonth());
        List<Employee> employees = (groupId == null || groupId.isBlank() || "all".equals(groupId))
                ? employeeRepo.selectList(null) : employeeRepo.findByGroupId(groupId);
        if (deptScope != null) {
            // Stream.toList() 返回不可变列表，后面要 sort，必须包一层可变列表
            employees = new ArrayList<>(employees.stream().filter(e -> deptScope.equals(e.getDeptName())).toList());
        }
        if (onlyIds != null) {
            employees = new ArrayList<>(employees.stream().filter(e -> onlyIds.contains(e.getId())).toList());
        }
        // 排班表行顺序：先按部门，再按部门内手动顺序（sortOrder，越小越靠前），最后按姓名兜底
        employees.sort(Comparator.comparing(Employee::getDeptName, Comparator.nullsFirst(String::compareTo))
                .thenComparing(e -> e.getSortOrder() == null ? 0 : e.getSortOrder())
                .thenComparing(Employee::getName, Comparator.nullsFirst(String::compareTo)));
        Set<Long> empIds = new HashSet<>();
        employees.forEach(e -> empIds.add(e.getId()));
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate d = first; !d.isAfter(last); d = d.plusDays(1)) days.add(d);
        // employeeId -> date -> shiftId（null 表示休息/未排）
        Map<String, Map<String, Long>> cells = new LinkedHashMap<>();
        for (Employee e : employees) cells.put(e.getId().toString(), new LinkedHashMap<>());
        for (Schedule s : repo.findByWorkDateBetween(first, last)) {
            if (!empIds.contains(s.getEmployeeId())) continue;
            cells.computeIfAbsent(s.getEmployeeId().toString(), k -> new LinkedHashMap<>())
                    .put(s.getWorkDate().toString(), s.getShiftId());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("groupId", groupId == null ? "all" : groupId);
        out.put("year", year); out.put("month", month);
        out.put("days", days.stream().map(LocalDate::toString).toList());
        out.put("employees", employees.stream().map(e -> Map.of(
                "id", e.getId(), "userid", e.getUserid(), "name", e.getName(),
                "deptName", e.getDeptName() == null ? "" : e.getDeptName())).toList());
        // 班次列表：部门负责人只看到本部门可用的；其他角色看到全部已启用班次
        //（每个班次带 allDepartments/departments，前端按员工所在部门再过滤一次）。
        out.put("shifts", deptScope == null ? shiftService.listEnabled() : shiftService.listEnabledForDept(deptScope));
        out.put("cells", cells);
        return out;
    }

    /**
     * 整月排班表保存（原子操作）：一次保存一个组一个月的完整表格。
     * 语义：cells 是该组员工在该月的完整状态——先删掉这些员工当月已有排班，
     * 再按 cells 逐条写入；shiftId 为空的格子表示休息，不建排班。
     * 返回里含本次变更明细：{@code changeCount} 与 {@code changes}
     *（每项：员工/部门/日期/旧班次 -&gt; 新班次），供控制器写详细变更日志；
     * 变更按保存前快照与保存后状态逐格比对得出，含“排班改休息”与“休息改排班”。
     */
    @Transactional
    public Map<String, Object> saveMonthGrid(String groupId, int year, int month,
                                             List<Map<String, Object>> cells) {
        return saveMonthGrid(groupId, year, month, cells, null);
    }

    /**
     * 带部门范围的整月保存：deptScope 非空时只校验、只清空、只写入该部门员工的排班，
     * 其他部门当月排班原样保留；cells 里出现其他部门员工直接拒绝。
     */
    @Transactional
    public Map<String, Object> saveMonthGrid(String groupId, int year, int month,
                                             List<Map<String, Object>> cells, String deptScope) {
        LocalDate first = LocalDate.of(year, month, 1);
        LocalDate last = first.withDayOfMonth(first.lengthOfMonth());
        List<Employee> employees = (groupId == null || groupId.isBlank() || "all".equals(groupId))
                ? employeeRepo.selectList(null) : employeeRepo.findByGroupId(groupId);
        if (deptScope != null) {
            employees = employees.stream().filter(e -> deptScope.equals(e.getDeptName())).toList();
        }
        Set<Long> empIds = new HashSet<>();
        employees.forEach(e -> empIds.add(e.getId()));
        Map<Long, Employee> employeesById = new HashMap<>();
        employees.forEach(e -> employeesById.put(e.getId(), e));
        Map<Long, Shift> shifts = new HashMap<>();
        shiftRepo.selectList(null).forEach(s -> shifts.put(s.getId(), s));
        // 请求里同一格出现多次时以后一条为准（前端不会发重复格子，这里只做防御，
        // 否则写入时会撞 (employeeId, workDate) 唯一约束导致整表保存 500）。
        Map<String, Map<String, Object>> deduped = new LinkedHashMap<>();
        for (Map<String, Object> cell : cells) {
            deduped.put(cell.get("employeeId") + "|" + cell.get("date"), cell);
        }
        cells = new ArrayList<>(deduped.values());
        // 0. 先校验全部格子再动库：校验失败直接拒绝，已有排班原样保留。
        //    格子里出现其他部门员工时按权限拒绝（403），而不是先删表再报错。
        for (Map<String, Object> cell : cells) {
            if (cell.get("shiftId") == null) continue; // 休息：不建排班
            Long empId = Long.valueOf(cell.get("employeeId").toString());
            LocalDate date = LocalDate.parse(cell.get("date").toString());
            Long shiftId = Long.valueOf(cell.get("shiftId").toString());
            if (!empIds.contains(empId)) {
                if (deptScope != null) {
                    throw new ForbiddenException("员工 " + empId + " 不属于您管理的部门 " + deptScope + "，无权为其排班");
                }
                throw new IllegalStateException("员工 " + empId + " 不属于考勤组 " + groupId);
            }
            if (date.isBefore(first) || date.isAfter(last)) throw new IllegalStateException("日期 " + date + " 不在 " + year + "-" + month + " 内");
            Shift shift = shifts.get(shiftId);
            if (shift == null) throw new IllegalStateException("班次不存在：id=" + shiftId);
            if (!shift.isEnabled()) throw new IllegalStateException("班次 " + shift.getName() + " 已停用，不能排班");
            Employee emp = employeesById.get(empId);
            if (!shiftService.isAvailableForDept(shift, emp.getDeptName())) {
                throw new IllegalStateException("班次 " + shift.getName() + " 不适用于 " + emp.getDeptName()
                        + "，不能排给 " + emp.getName());
            }
        }
        // 0.5 保存前快照：这些员工当月旧排班（写日志 diff 用；必须在删除前取）。
        Map<Long, Map<LocalDate, ScheduleChangeLog.CellState>> oldState = new HashMap<>();
        for (Schedule s : repo.findByWorkDateBetween(first, last)) {
            if (!empIds.contains(s.getEmployeeId())) continue;
            oldState.computeIfAbsent(s.getEmployeeId(), k -> new HashMap<>())
                    .put(s.getWorkDate(), new ScheduleChangeLog.CellState(s.getShiftId(), s.getShiftName()));
        }
        // 1. 清空这些员工当月排班（整表保存）；先 flush，让删除先落库，
        // 否则后插的新排班会撞 (employeeId, workDate) 唯一约束
        for (Schedule s : repo.findByWorkDateBetween(first, last)) {
            if (empIds.contains(s.getEmployeeId())) repo.deleteById(s.getId());
        }
        // 2. 写入新表，同时记下保存后状态
        Map<Long, Map<LocalDate, ScheduleChangeLog.CellState>> newState = new HashMap<>();
        int created = 0;
        for (Map<String, Object> cell : cells) {
            if (cell.get("shiftId") == null) continue; // 休息：不建排班
            Long empId = Long.valueOf(cell.get("employeeId").toString());
            LocalDate date = LocalDate.parse(cell.get("date").toString());
            Long shiftId = Long.valueOf(cell.get("shiftId").toString());
            Shift shift = shifts.get(shiftId);
            Schedule s = new Schedule();
            s.setEmployeeId(empId); s.setWorkDate(date); s.setShiftId(shift.getId());
            s.setShiftName(shift.getName()); s.setStartTime(shift.getStartTime());
            s.setEndTime(shift.getEndTime()); s.setScheduledHours(shift.getWorkHours());
            Db.save(repo, s); created++;
            newState.computeIfAbsent(empId, k -> new HashMap<>())
                    .put(date, new ScheduleChangeLog.CellState(shift.getId(), shift.getName()));
        }
        // 3. 新旧逐格比对得变更明细（旧班次 -> 新班次，含休息互转）
        List<ScheduleChangeLog.Change> changes = ScheduleChangeLog.diff(oldState, newState, employeesById);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("groupId", groupId == null ? "all" : groupId);
        out.put("year", year); out.put("month", month);
        out.put("employees", employees.size());
        out.put("schedules", created);
        out.put("changeCount", changes.size());
        out.put("changes", changes.stream().map(ScheduleChangeLog.Change::toMap).toList());
        return out;
    }
}
