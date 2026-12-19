package com.attendance.controller;

import com.attendance.log.OperationLog;
import com.attendance.mapper.AttendanceGroupMapper;
import com.attendance.mapper.EmployeeMapper;
import com.attendance.mapper.OvertimePolicyMapper;
import com.attendance.model.AttendanceGroup;
import com.attendance.model.Employee;
import com.attendance.service.Db;
import com.attendance.service.PermissionService;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 自定义考勤组管理：管理员/HR 可新建、改名、改成员（删除仅管理员，与假期类型/加班策略同一口径）。
 * 一人只在一个考勤组（Employee.groupId 单值）：把人选进新组即自动从原组移出；
 * 从组里移除的人变为未分组。钉钉同步只给新员工设组，不覆盖已有分组（见 DingTalkService）。
 * 列表合并 attendance_groups 表里的组与员工身上已有的 groupId（钉钉同步带进来但还没建档的组），
 * 后者编辑保存时自动建档。
 */
@RestController
@RequestMapping("/api/attendance-groups")
public class AttendanceGroupController {
    private final AttendanceGroupMapper groupMapper;
    private final EmployeeMapper employeeMapper;
    private final OvertimePolicyMapper policyMapper;
    private final PermissionService permission;

    AttendanceGroupController(AttendanceGroupMapper groupMapper, EmployeeMapper employeeMapper,
                              OvertimePolicyMapper policyMapper, PermissionService permission) {
        this.groupMapper = groupMapper;
        this.employeeMapper = employeeMapper;
        this.policyMapper = policyMapper;
        this.permission = permission;
    }

    /**
     * 考勤组列表（含成员名单与加班策略模式）；部门负责人与普通员工只读。
     * 部门负责人只能看到含本部门员工的组、成员也只列本部门的（与人员列表、排班/月报下拉同一口径），
     * 否则这个接口会绕过部门范围，把其他部门的成员名单全露出来；
     * 管理员/HR 看全部（含暂无成员的空组，考勤组管理页要用）。
     * 人员管理页靠它做 groupId→组名映射，部门负责人本部门员工所在的组都在返回里，不受影响。
     */
    @GetMapping
    public List<Map<String, Object>> list() {
        Map<String, AttendanceGroup> rows = new LinkedHashMap<>();
        for (AttendanceGroup g : groupMapper.selectList(null)) {
            if (g.getGroupId() != null && !g.getGroupId().isBlank()) rows.put(g.getGroupId(), g);
        }
        Map<String, List<Employee>> members = new LinkedHashMap<>();
        for (Employee e : permission.filterEmployees(employeeMapper.selectList(null))) {
            String gid = e.getGroupId();
            if (gid == null || gid.isBlank()) continue;
            members.computeIfAbsent(gid, k -> new ArrayList<>()).add(e);
        }
        Set<String> groupIds = new LinkedHashSet<>();
        // 空组（暂无成员）只有管理员/HR 可见；部门负责人/普通员工只看到含可见成员的组
        //（deptScope 对 EMPLOYEE 也是 null，不能拿它当「全部可见」判断）
        var me = permission.me();
        if (me.isAdmin() || me.isHr()) groupIds.addAll(rows.keySet());
        groupIds.addAll(members.keySet());
        List<Map<String, Object>> out = new ArrayList<>();
        for (String gid : groupIds) {
            AttendanceGroup row = rows.get(gid);
            List<Employee> ms = members.getOrDefault(gid, List.of());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("groupId", gid);
            m.put("name", row != null && row.getName() != null && !row.getName().isBlank() ? row.getName() : gid);
            m.put("deptName", row == null ? null : row.getDeptName());
            m.put("memberCount", ms.size());
            List<Map<String, Object>> memberRows = new ArrayList<>();
            for (Employee e : ms) {
                memberRows.add(Map.of("id", e.getId(), "name", e.getName(),
                        "deptName", e.getDeptName() == null ? "" : e.getDeptName()));
            }
            m.put("members", memberRows);
            m.put("convertMode", policyMapper.findByGroupId(gid)
                    .map(p -> p.getConvertMode()).orElse("MANUAL"));
            out.add(m);
        }
        out.sort(Comparator.comparing(m -> (String) m.get("groupId")));
        return out;
    }

    /** 新建考勤组：body {name, memberIds[]}，成员从原组自动移出。 */
    @PostMapping
    @Transactional
    @OperationLog(module = "考勤组", action = "新建考勤组", detail = "新建自定义考勤组")
    public Map<String, Object> create(@RequestBody Map<String, Object> body) {
        permission.requireAdminOrHr();
        String name = requireName(body);
        requireUniqueName(name, null);
        String groupId = "grp-" + UUID.randomUUID().toString().substring(0, 8);
        while (groupMapper.findByGroupId(groupId).isPresent()) {
            groupId = "grp-" + UUID.randomUUID().toString().substring(0, 8);
        }
        Db.save(groupMapper, new AttendanceGroup(groupId, name));
        int count = assignMembers(groupId, memberIds(body));
        return Map.of("groupId", groupId, "name", name, "memberCount", count);
    }

    /** 改名 + 全量替换成员：body {name, memberIds[]}；被移出的人变为未分组。 */
    @PutMapping("/{groupId}")
    @Transactional
    @OperationLog(module = "考勤组", action = "编辑考勤组", detail = "编辑考勤组 {0} 的名称与成员")
    public Map<String, Object> update(@PathVariable("groupId") String groupId,
                                      @RequestBody Map<String, Object> body) {
        permission.requireAdminOrHr();
        String name = requireName(body);
        requireUniqueName(name, groupId);
        AttendanceGroup row = groupMapper.findByGroupId(groupId)
                .orElseGet(() -> new AttendanceGroup(groupId, name));
        row.setName(name);
        Db.save(groupMapper, row);
        Set<Long> wanted = new LinkedHashSet<>(memberIds(body));
        for (Employee e : employeeMapper.findByGroupId(groupId)) {
            if (!wanted.contains(e.getId())) {
                employeeMapper.update(null, new LambdaUpdateWrapper<Employee>()
                        .eq(Employee::getId, e.getId())
                        .set(Employee::getGroupId, null));
            }
        }
        int count = assignMembers(groupId, new ArrayList<>(wanted));
        return Map.of("groupId", groupId, "name", name, "memberCount", count);
    }

    /** 删除考勤组（仅管理员）：成员变为未分组，该组的加班策略一并删除。 */
    @DeleteMapping("/{groupId}")
    @Transactional
    @OperationLog(module = "考勤组", action = "删除考勤组", detail = "删除考勤组 {0}，成员变为未分组")
    public Map<String, Object> delete(@PathVariable("groupId") String groupId) {
        permission.requireAdmin();
        int cleared = employeeMapper.update(null, new LambdaUpdateWrapper<Employee>()
                .eq(Employee::getGroupId, groupId)
                .set(Employee::getGroupId, null));
        policyMapper.findByGroupId(groupId).ifPresent(p -> policyMapper.deleteById(p.getId()));
        groupMapper.findByGroupId(groupId).ifPresent(g -> groupMapper.deleteById(g.getId()));
        return Map.of("groupId", groupId, "clearedMembers", cleared);
    }

    private String requireName(Map<String, Object> body) {
        String name = body.get("name") == null ? "" : String.valueOf(body.get("name")).trim();
        if (name.isBlank()) throw new IllegalStateException("考勤组名称不能为空");
        return name;
    }

    private void requireUniqueName(String name, String excludeGroupId) {
        for (AttendanceGroup g : groupMapper.selectList(null)) {
            if (excludeGroupId != null && excludeGroupId.equals(g.getGroupId())) continue;
            if (name.equals(g.getName())) throw new IllegalStateException("已有同名考勤组：" + name);
        }
    }

    private List<Long> memberIds(Map<String, Object> body) {
        List<Long> ids = new ArrayList<>();
        if (body.get("memberIds") instanceof List<?> list) {
            for (Object o : list) {
                if (o != null) ids.add(Long.valueOf(String.valueOf(o)));
            }
        }
        return ids;
    }

    /** 把所选员工划入该组（自动从原组移出）；返回实际划入人数。 */
    private int assignMembers(String groupId, List<Long> ids) {
        if (ids.isEmpty()) return 0;
        List<Employee> employees = employeeMapper.selectBatchIds(ids);
        if (employees.size() != new LinkedHashSet<>(ids).size()) {
            throw new IllegalStateException("所选员工中有不存在的记录，请刷新后重试");
        }
        for (Employee e : employees) {
            if (!groupId.equals(e.getGroupId())) {
                e.setGroupId(groupId);
                Db.save(employeeMapper, e);
            }
        }
        return employees.size();
    }
}
