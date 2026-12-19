package com.attendance.controller;

import com.attendance.log.OperationLogService;
import com.attendance.mapper.*;
import com.attendance.model.*;
import com.attendance.security.ForbiddenException;
import com.attendance.service.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

/**
 * 排班接口。排班变更日志（见 {@link ScheduleChangeLog}）：
 * 每次保存/批量排班都按保存前快照与保存后状态逐格比对，记下每处变更
 *（员工、日期、旧班次 -&gt; 新班次，含休息互转），摘要 + 完整 diff JSON 写进操作日志
 *（模块“排班”，日志页可展开查看）；一次操作涉及多个部门时按部门各记一条，
 * department 取变更所属部门，供管理员/人事按部门筛选。
 * 可见性：操作日志仅 ADMIN 与 HR 可查看（见 OperationLogController），
 * 部门负责人与普通员工调 GET /api/logs 会返回 403。
 */
@RestController
@RequestMapping("/api/schedules")
public class ScheduleController {
    private final ScheduleMapper repo;
    private final ScheduleService service;
    private final ShiftMapper shiftRepo;
    private final EmployeeMapper employeeRepo;
    private final AttendanceGroupMapper groupMapper;
    private final PermissionService permission;
    private final OperationLogService logService;
    ScheduleController(ScheduleMapper r, ScheduleService s, ShiftMapper sr, EmployeeMapper er,
                       AttendanceGroupMapper g, PermissionService p, OperationLogService logService) {
        this.repo = r; this.service = s; this.shiftRepo = sr; this.employeeRepo = er;
        this.groupMapper = g; this.permission = p; this.logService = logService;
    }

    /** 排班列表：部门负责人只能看到本部门员工的排班。 */
    @GetMapping public List<Schedule> list(@RequestParam(value = "date", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(value = "employeeId", required = false) Long employeeId) {
        if (employeeId != null) permission.requireEmployeeInScope(employeeId);
        List<Schedule> all = date != null ? repo.findByWorkDate(date) : repo.selectList(null);
        Set<Long> scoped = permission.scopedEmployeeIds();
        if (scoped == null) return all;
        return all.stream().filter(s -> scoped.contains(s.getEmployeeId())).toList();
    }

    /**
     * 批量排班：部门负责人只能给本部门员工排班。
     * 日志：保存前后逐格比对的详细变更（不再是旧的粗粒度“批量排班（起止）”一条），
     * 按部门各记一条；无变更时记一条“无变更”。
     */
    @PostMapping("/batch")
    public List<Schedule> batch(@RequestBody Map<String, Object> body) {
        permission.requireAdminHrOrDeptManager(); // 普通员工不可改排班（拦截器之外再拦一层）
        @SuppressWarnings("unchecked")
        List<Long> ids = ((List<?>) body.get("employeeIds")).stream().map(o -> Long.valueOf(o.toString())).toList();
        permission.requireEmployeesInScope(ids);
        LocalDate start = LocalDate.parse((String) body.get("startDate"));
        LocalDate end = LocalDate.parse((String) body.get("endDate"));
        boolean skipWeekend = Boolean.parseBoolean(String.valueOf(body.getOrDefault("skipWeekend", "true")));
        // 保存前快照（记日志 diff 用）
        Map<Long, Map<LocalDate, ScheduleChangeLog.CellState>> oldState = snapshot(ids, start, end);
        String shiftName;
        List<Schedule> result;
        if (body.get("shiftId") != null) {
            Shift shift = shiftRepo.selectById(Long.valueOf(body.get("shiftId").toString()));
            if (shift == null) throw new IllegalStateException("班次不存在");
            service.validateShiftForEmployees(shift, ids);
            shiftName = shift.getName();
            result = service.batchCreateByShift(ids, start, end, shift, skipWeekend);
        } else {
            shiftName = (String) body.getOrDefault("shiftName", "白班");
            shiftRepo.findByName(shiftName).ifPresent(shift -> service.validateShiftForEmployees(shift, ids));
            LocalTime st = LocalTime.parse((String) body.getOrDefault("startTime", "09:00"));
            LocalTime et = LocalTime.parse((String) body.getOrDefault("endTime", "18:00"));
            result = service.batchCreate(ids, start, end, shiftName, st, et, skipWeekend);
        }
        // 保存后状态与快照比对，按部门写详细变更日志
        List<Map<String, Object>> changes =
                ScheduleChangeLog.diff(oldState, snapshot(ids, start, end), employeesById(ids))
                        .stream().map(ScheduleChangeLog.Change::toMap).toList();
        String scope = start + " 至 " + end + " · " + shiftName + (skipWeekend ? "（跳过周末）" : "");
        logScheduleChanges("批量排班", scope, "SCHEDULE", null, changes, null);
        return result;
    }

    /** 月度排班表：部门负责人只看到本部门员工的格子；普通员工只看到自己一行。 */
    @GetMapping("/grid")
    public Map<String, Object> grid(@RequestParam(value = "groupId", required = false) String groupId,
                                    @RequestParam("year") int year,
                                    @RequestParam("month") int month) {
        java.util.Set<Long> onlyIds = permission.me().isEmployee()
                ? permission.scopedEmployeeIds() : null;
        return service.getMonthGrid(groupId, year, month, permission.deptScope(), onlyIds);
    }

    /**
     * 月度排班表保存：部门负责人只能保存本部门员工的格子，其他部门当月排班不受影响。
     * 日志：逐格 diff（员工、日期、旧班次 -&gt; 新班次），按部门各记一条；
     * body 里可选的 {@code operations} 是前端排班页随保存发来的界面操作记录
     *（单格修改/批量框选/整行/整列/复制上周等，见 Scheduling.vue），
     * 一并写进日志 JSON 的 operations 字段，说明“这次变更是怎么排出来的”。
     */
    @PostMapping("/grid")
    public Map<String, Object> saveGrid(@RequestBody Map<String, Object> body) {
        permission.requireAdminHrOrDeptManager(); // 普通员工不可改排班（拦截器之外再拦一层）
        String groupId = (String) body.getOrDefault("groupId", "all");
        int year = Integer.parseInt(String.valueOf(body.get("year")));
        int month = Integer.parseInt(String.valueOf(body.get("month")));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> cells = (List<Map<String, Object>>) body.getOrDefault("cells", List.of());
        List<Map<String, Object>> operations = parseOperations(body.get("operations"));
        Map<String, Object> result = service.saveMonthGrid(groupId, year, month, cells, permission.deptScope());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> changes =
                (List<Map<String, Object>>) result.getOrDefault("changes", List.of());
        String scope = groupDisplayName(groupId) + " " + year + "年" + month + "月";
        logScheduleChanges("保存月度排班", scope, "GROUP", groupId, changes, operations);
        return result;
    }

    /** 某批员工在某日期范围的排班快照：employeeId -&gt;（日期 -&gt; 班次状态），缺 key 即休息。 */
    private Map<Long, Map<LocalDate, ScheduleChangeLog.CellState>> snapshot(
            List<Long> employeeIds, LocalDate start, LocalDate end) {
        Map<Long, Map<LocalDate, ScheduleChangeLog.CellState>> state = new HashMap<>();
        for (Long id : employeeIds) {
            for (Schedule s : repo.findByEmployeeIdAndWorkDateBetween(id, start, end)) {
                state.computeIfAbsent(id, k -> new HashMap<>())
                        .put(s.getWorkDate(), new ScheduleChangeLog.CellState(s.getShiftId(), s.getShiftName()));
            }
        }
        return state;
    }

    private Map<Long, Employee> employeesById(List<Long> ids) {
        Map<Long, Employee> out = new HashMap<>();
        for (Long id : ids) {
            Employee e = employeeRepo.selectById(id);
            if (e != null) out.put(id, e);
        }
        return out;
    }

    /** 前端随保存发来的界面操作记录（List&lt;Map&gt;），非列表或非法项直接忽略。 */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> parseOperations(Object raw) {
        if (!(raw instanceof List<?> list)) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : list) {
            if (o instanceof Map<?, ?> m) out.add((Map<String, Object>) m);
        }
        return out;
    }

    /** 考勤组显示名（找不到时用 groupId；"all" 为“全部员工”）。 */
    private String groupDisplayName(String groupId) {
        if (groupId == null || "all".equals(groupId)) return "全部员工";
        return groupMapper.findByGroupId(groupId).map(AttendanceGroup::getName).orElse(groupId);
    }

    /** 按部门各写一条排班变更日志（changeMaps 为 Change.toMap() 的列表）。
     * 无变更时仍记一条“无变更”，归属部门取操作人部门范围，否则取考勤组部门
     *（"all" 则为全局日志，仅 ADMIN/HR 可见——日志本就仅他们可见）。
     */
    private void logScheduleChanges(String operation, String scopeText, String targetType, String targetId,
                                    List<Map<String, Object>> changeMaps,
                                    List<Map<String, Object>> operations) {
        if (changeMaps == null || changeMaps.isEmpty()) {
            String dept = permission.deptScope();
            if (dept == null && "GROUP".equals(targetType) && targetId != null && !"all".equals(targetId)) {
                dept = groupMapper.findByGroupId(targetId).map(AttendanceGroup::getDeptName).orElse(null);
            }
            logService.log("排班", operation, targetType, targetId,
                    ScheduleChangeLog.buildDetail(operation, scopeText, List.of(), operations), dept);
            return;
        }
        Map<String, List<Map<String, Object>>> byDept = new LinkedHashMap<>();
        for (Map<String, Object> c : changeMaps) {
            String dept = c.get("department") == null ? "" : String.valueOf(c.get("department"));
            byDept.computeIfAbsent(dept, k -> new ArrayList<>()).add(c);
        }
        for (Map.Entry<String, List<Map<String, Object>>> e : byDept.entrySet()) {
            String dept = e.getKey().isEmpty() ? permission.deptScope() : e.getKey();
            logService.log("排班", operation, targetType, targetId,
                    ScheduleChangeLog.buildDetail(operation, scopeText, e.getValue(), operations), dept);
        }
    }
}
