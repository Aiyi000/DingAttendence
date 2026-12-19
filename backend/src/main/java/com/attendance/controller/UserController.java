package com.attendance.controller;

import com.attendance.log.OperationLog;
import com.attendance.model.Role;
import com.attendance.model.User;
import com.attendance.service.AuthService;
import com.attendance.service.PermissionService;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 账号管理：读接口仅管理员与人事可查看；写接口（新建/编辑/重置密码/启停用/删除）仅管理员。 */
@RestController
@RequestMapping("/api/users")
public class UserController {
    private final AuthService authService;
    private final PermissionService permission;

    UserController(AuthService authService, PermissionService permission) {
        this.authService = authService; this.permission = permission;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        permission.requireAdminOrHr();
        return authService.listUsers().stream().map(AuthService::publicUser).toList();
    }

    @GetMapping("/managers")
    public Map<String, Map<String, Object>> managers() {
        permission.requireAdminOrHr();
        return authService.managersByDepartment();
    }

    /** 选人下拉（登录用户可用，供审批提交时“发起人自选”节点选人）：仅公开姓名/部门/角色，不含密码。
     * 注意：这不是权限配置页的读接口，而是提交申请表单的选人接口，故不对 ADMIN/HR 设限；
     * 权限配置页本身只调上面的 list/managers/roles（均已限 ADMIN/HR）。 */
    @GetMapping("/select")
    public List<Map<String, Object>> select() {
        return authService.listUsers().stream().filter(User::isEnabled)
                .map(AuthService::publicUser).toList();
    }

    @GetMapping("/roles")
    public List<Map<String, String>> roles() {
        permission.requireAdminOrHr(); // 仅管理员与人事可查看权限配置
        return List.of(
                Map.of("value", "ADMIN", "label", "管理员"),
                Map.of("value", "HR", "label", "人事"),
                Map.of("value", "DEPT_MANAGER", "label", "部门负责人"),
                Map.of("value", "EMPLOYEE", "label", "普通员工"));
    }

    @PostMapping
    @OperationLog(module = "权限管理", action = "新建账号", detail = "新建账号 {0.username}（{0.role}）", targetType = "USER", targetIdExpr = "return.id", deptExpr = "return.department")
    public Map<String, Object> create(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return AuthService.publicUser(authService.saveUser(fromBody(body, null),
                (String) body.get("password")));
    }

    @PutMapping("/{id}")
    @OperationLog(module = "权限管理", action = "编辑账号", detail = "编辑账号 {1.username}（{1.role}）", targetType = "USER", targetIdExpr = "0", deptExpr = "1.department")
    public Map<String, Object> update(@PathVariable("id") Long id, @RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return AuthService.publicUser(authService.saveUser(fromBody(body, id),
                (String) body.get("password")));
    }

    @PostMapping("/{id}/reset-password")
    @OperationLog(module = "权限管理", action = "重置密码", detail = "重置账号密码（新密码不记录）", targetType = "USER", targetIdExpr = "0")
    public Map<String, Object> resetPassword(@PathVariable("id") Long id, @RequestBody Map<String, String> body) {
        permission.requireAdmin();
        authService.resetPassword(id, body.get("password"));
        return Map.of("ok", true);
    }

    @PostMapping("/{id}/toggle-enabled")
    @OperationLog(module = "权限管理", action = "启用/停用账号", detail = "切换账号启用状态为 {1.enabled}", targetType = "USER", targetIdExpr = "0")
    public Map<String, Object> toggleEnabled(@PathVariable("id") Long id, @RequestBody Map<String, Boolean> body) {
        permission.requireAdmin();
        return AuthService.publicUser(authService.setEnabled(id, Boolean.TRUE.equals(body.get("enabled"))));
    }

    @DeleteMapping("/{id}")
    @OperationLog(module = "权限管理", action = "删除账号", detail = "删除账号", targetType = "USER", targetIdExpr = "0")
    public Map<String, Object> delete(@PathVariable("id") Long id) {
        permission.requireAdmin();
        authService.deleteUser(id);
        return Map.of("ok", true);
    }

    private User fromBody(Map<String, Object> body, Long id) {
        User u = new User();
        u.setId(id);
        u.setUsername((String) body.get("username"));
        u.setDisplayName((String) body.get("displayName"));
        u.setRole(body.get("role") == null ? null : Role.valueOf((String) body.get("role")));
        Object dept = body.get("department");
        u.setDepartment(dept == null || dept.toString().isBlank() ? null : dept.toString());
        Object empId = body.get("employeeId");
        u.setEmployeeId(empId == null || empId.toString().isBlank() ? null : Long.valueOf(empId.toString()));
        Object enabled = body.get("enabled");
        u.setEnabled(enabled == null || Boolean.parseBoolean(enabled.toString()));
        return u;
    }
}
