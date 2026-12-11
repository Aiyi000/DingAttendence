package com.attendance.controller;

import com.attendance.log.OperationLog;
import com.attendance.model.Shift;
import com.attendance.security.ForbiddenException;
import com.attendance.service.PermissionService;
import com.attendance.service.ShiftService;
import org.springframework.web.bind.annotation.*;
import java.util.List;

/**
 * 班次管理：班次按部门分配适用范围——全部部门可用，或仅指定部门可用。
 * 列表：部门负责人只能看到本部门可用的班次；ADMIN/HR 看全部。
 * 新建 / 编辑 / 删除仅管理员与人事（HR 可管班次是其只读规则的唯一例外，
 * 改一个班次会影响相关部门的排班与核对；部门负责人不可改班次）。
 */
@RestController
@RequestMapping("/api/shifts")
public class ShiftController {
    private final ShiftService service;
    private final PermissionService permission;
    ShiftController(ShiftService s, PermissionService p) { this.service = s; this.permission = p; }

    /** 班次列表：部门负责人只看到本部门可用的班次。 */
    @GetMapping public List<Shift> list() {
        String scope = permission.deptScope();
        return scope == null ? service.listAll() : service.listAll().stream()
                .filter(s -> service.isAssignedToDept(s, scope)).toList();
    }

    /** 已启用班次：可按部门过滤（?dept=技术部）；部门负责人只能查本部门。 */
    @GetMapping("/enabled")
    public List<Shift> listEnabled(@RequestParam(value = "dept", required = false) String dept) {
        String scope = permission.deptScope();
        if (dept != null) {
            if (scope != null && !scope.equals(dept)) throw new ForbiddenException("无权查看其他部门的班次");
            return service.listEnabledForDept(dept);
        }
        return scope == null ? service.listEnabled() : service.listEnabledForDept(scope);
    }

    @GetMapping("/{id}")
    public Shift get(@PathVariable("id") Long id) {
        Shift s = service.get(id);
        String scope = permission.deptScope();
        if (scope != null && !service.isAvailableForDept(s, scope)) {
            throw new ForbiddenException("该班次不适用于您管理的部门");
        }
        return s;
    }

    @PostMapping
    @OperationLog(module = "班次", action = "新建班次", detail = "新建班次 {0.name}（{0.code}）", targetType = "SHIFT", targetIdExpr = "return.id")
    public Shift create(@RequestBody Shift shift) {
        permission.requireShiftManager();
        shift.setId(null); return service.save(shift);
    }

    @PutMapping("/{id}")
    @OperationLog(module = "班次", action = "编辑班次", detail = "编辑班次 {1.name}（{1.code}）", targetType = "SHIFT", targetIdExpr = "0")
    public Shift update(@PathVariable("id") Long id, @RequestBody Shift shift) {
        permission.requireShiftManager();
        shift.setId(id); return service.save(shift);
    }

    @DeleteMapping("/{id}")
    @OperationLog(module = "班次", action = "删除班次", detail = "删除班次", targetType = "SHIFT", targetIdExpr = "0")
    public void delete(@PathVariable("id") Long id) {
        permission.requireShiftManager();
        service.delete(id);
    }
}
