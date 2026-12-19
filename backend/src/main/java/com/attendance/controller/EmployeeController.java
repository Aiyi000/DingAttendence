package com.attendance.controller;

import com.attendance.log.OperationLog;
import com.attendance.log.OperationLogService;
import com.attendance.model.*;
import com.attendance.mapper.*;
import com.attendance.service.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/employees")
public class EmployeeController {
    private final EmployeeMapper repo;
    private final AttendanceGroupMapper groupRepo;
    private final DingTalkService dingTalk;
    private final PermissionService permission;
    private final OperationLogService logService;
    EmployeeController(EmployeeMapper r, AttendanceGroupMapper g, DingTalkService d, PermissionService p,
                       OperationLogService logService) {
        this.repo = r; this.groupRepo = g; this.dingTalk = d; this.permission = p;
        this.logService = logService;
    }

    /** 人员列表：部门负责人只能看到本部门员工；按部门、部门内顺序、姓名排序。 */
    @GetMapping public List<Employee> list() {
        List<Employee> list = new ArrayList<>(permission.filterEmployees(repo.selectList(null)));
        list.sort(Comparator.comparing(Employee::getDeptName, Comparator.nullsFirst(String::compareTo))
                .thenComparing(e -> e.getSortOrder() == null ? 0 : e.getSortOrder())
                .thenComparing(Employee::getName, Comparator.nullsFirst(String::compareTo)));
        return list;
    }

    /** 部门名列表（班次适用部门下拉用）：部门负责人/普通员工只看到本部门。 */
    @GetMapping("/departments")
    public List<String> departments() {
        var me = permission.me();
        if (me.isEmployee()) return me.department() == null ? List.of() : List.of(me.department());
        String scope = permission.deptScope();
        if (scope != null) return List.of(scope);
        return repo.findDistinctDeptNames();
    }

    /**
     * 调整某部门员工在排班表里的行顺序：body {deptName, employeeIds（该部门员工按新顺序排好的 id 列表）}。
     * 仅 ADMIN 与该部门的负责人可调；HR 只读（拦截器已拦 PUT，服务端再校验一次）。
     * 未列出的该部门员工排到列表之后（保持原相对顺序）。
     * 日志记新旧顺序对照（不用 @OperationLog 的固定文案，因为旧顺序要保存前先快照）。
     */
    @PutMapping("/order")
    public Map<String, Object> reorder(@RequestBody Map<String, Object> body) {
        String deptName = body.get("deptName") == null ? "" : String.valueOf(body.get("deptName"));
        if (deptName.isBlank()) throw new IllegalStateException("请指定部门");
        com.attendance.security.CurrentUser me = permission.me();
        if (!me.isAdmin()) {
            if (!me.isDeptManager() || !deptName.equals(me.department())) {
                throw new com.attendance.security.ForbiddenException("仅管理员与该部门负责人可调整本部门员工顺序");
            }
        }
        @SuppressWarnings("unchecked")
        List<Long> ids = ((List<?>) body.getOrDefault("employeeIds", List.of())).stream()
                .map(o -> Long.valueOf(o.toString())).toList();
        List<Employee> deptEmps = repo.findByDeptName(deptName);
        Set<Long> deptIds = new HashSet<>();
        deptEmps.forEach(e -> deptIds.add(e.getId()));
        if (ids.size() != new HashSet<>(ids).size()) throw new IllegalStateException("员工 id 不能重复");
        for (Long id : ids) {
            if (!deptIds.contains(id)) throw new IllegalStateException("员工 " + id + " 不属于 " + deptName);
        }
        // 旧顺序快照（按当前 sortOrder）：调完后写进日志做新旧对照
        List<Employee> oldOrdered = new ArrayList<>(deptEmps);
        oldOrdered.sort(Comparator.comparing((Employee e) -> e.getSortOrder() == null ? 0 : e.getSortOrder())
                .thenComparing(Employee::getId));
        String oldOrder = oldOrdered.stream().map(Employee::getName).collect(java.util.stream.Collectors.joining("、"));
        Map<Long, Integer> pos = new HashMap<>();
        for (int i = 0; i < ids.size(); i++) pos.put(ids.get(i), i);
        // 未列出的员工排到后面，保持原相对顺序
        List<Employee> rest = deptEmps.stream().filter(e -> !pos.containsKey(e.getId()))
                .sorted(Comparator.comparing((Employee e) -> e.getSortOrder() == null ? 0 : e.getSortOrder())
                        .thenComparing(Employee::getId)).toList();
        for (Employee e : rest) pos.put(e.getId(), pos.size());
        for (Map.Entry<Long, Integer> e : pos.entrySet()) {
            Employee emp = new Employee();
            emp.setId(e.getKey());
            emp.setSortOrder(e.getValue());
            repo.updateById(emp);
        }
        Map<Long, String> names = new HashMap<>();
        deptEmps.forEach(e -> names.put(e.getId(), e.getName()));
        List<Long> newIds = new ArrayList<>(ids);
        rest.forEach(e -> newIds.add(e.getId()));
        String newOrder = newIds.stream().map(id -> names.getOrDefault(id, String.valueOf(id)))
                .collect(java.util.stream.Collectors.joining("、"));
        String detail = oldOrder.equals(newOrder)
                ? "调整部门员工在排班表中的顺序：" + deptName + " " + oldOrder + "（顺序无变化）"
                : "调整部门员工在排班表中的顺序：" + deptName + " " + oldOrder + " → " + newOrder;
        logService.log("人员", "调整排班员工顺序", "EMPLOYEE", null, detail, deptName);
        return Map.of("deptName", deptName, "count", ids.size());
    }

    /**
     * 考勤组列表（排班/月报下拉用）：部门负责人只看到含本部门员工的组，人数按本部门计；
     * 管理员/HR 还能看到刚建好、暂无成员的自定义考勤组（人数 0），
     * 否则空组在考勤组管理页建好了，排班和月报的下拉里却找不到。
     */
    @GetMapping("/groups")
    public List<Map<String, Object>> groups() {
        List<Employee> visible = permission.filterEmployees(repo.selectList(null));
        Map<String, Long> counts = new LinkedHashMap<>();
        for (Employee e : visible) {
            String gid = e.getGroupId() == null || e.getGroupId().isBlank() ? "未分组" : e.getGroupId();
            counts.merge(gid, 1L, Long::sum);
        }
        var me = permission.me();
        if (me.isAdmin() || me.isHr()) {
            for (AttendanceGroup g : groupRepo.selectList(null)) {
                if (g.getGroupId() != null && !g.getGroupId().isBlank()) {
                    counts.putIfAbsent(g.getGroupId(), 0L);
                }
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (var entry : counts.entrySet()) {
            String name = groupRepo.findByGroupId(entry.getKey())
                    .map(AttendanceGroup::getName).orElse(entry.getKey());
            out.add(Map.of("groupId", entry.getKey(), "name", name, "employeeCount", entry.getValue()));
        }
        out.sort(Comparator.comparing(m -> (String) m.get("groupId")));
        return out;
    }

    @GetMapping("/{id}")
    public Employee get(@PathVariable("id") Long id) {
        Employee e = repo.selectById(id);
        if (e == null) throw new IllegalStateException("员工不存在：id=" + id);
        if (!permission.inScope(e)) throw new com.attendance.security.ForbiddenException("无权查看其他部门的员工");
        return e;
    }

    /** 同步钉钉人员（写操作，仅管理员；人事由拦截器拦）。 */
    @PostMapping("/sync-dingtalk")
    @OperationLog(module = "人员", action = "同步钉钉人员", detail = "同步钉钉人员（考勤组 {0}）")
    public List<Employee> sync(@RequestParam(value = "groupId", required = false) String groupId) {
        permission.requireAdmin();
        return dingTalk.syncEmployees(groupId);
    }

    @PostMapping("/seed") public List<Employee> seed() {
        permission.requireAdmin();
        return dingTalk.syncMockEmployees("demo-group");
    }
}
