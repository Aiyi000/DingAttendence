package com.attendance.service;

import cn.dev33.satoken.stp.StpUtil;
import com.attendance.mapper.EmployeeMapper;
import com.attendance.mapper.UserMapper;
import com.attendance.model.Employee;
import com.attendance.model.User;
import com.attendance.security.CurrentUser;
import com.attendance.security.ForbiddenException;
import com.attendance.security.UnauthorizedException;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 服务端权限判定（唯一可信的判定点，前端隐藏按钮只是体验优化）。
 * 当前登录用户从 Sa-Token 会话里取（StpUtil.getLoginIdAsLong）。
 * 规则：ADMIN 全部可看可改；HR 全部可看、写操作由拦截器统一拦；
 * DEPT_MANAGER 仅能读写本部门（department == 员工 deptName）的数据；
 * EMPLOYEE 普通员工只能看自己的数据（selfEmployeeId 解析本人档案）。
 * 注意：部门负责人的管辖范围只看角色——HR 即使被登记为某部门负责人，
 * deptScope() 也返回 null（不受部门限制的读）且 canWrite() 为 false，
 * 绝不会因此获得该部门的编辑权。
 * 注意：deptScope() 返回 null 只表示「不是部门负责人」，不等于全部可见——
 * EMPLOYEE 的 deptScope 也是 null，凡是拿 deptScope 当可见范围用的地方
 * 必须同时处理 EMPLOYEE（scopedEmployeeIds/filterEmployees/inScope 已内置）。
 */
@Service
public class PermissionService {
    private final EmployeeMapper employeeMapper;
    private final UserMapper userMapper;

    PermissionService(EmployeeMapper employeeMapper, UserMapper userMapper) {
        this.employeeMapper = employeeMapper; this.userMapper = userMapper;
    }

    public CurrentUser me() {
        if (!StpUtil.isLogin()) throw new UnauthorizedException("未登录，请先登录");
        Long userId = StpUtil.getLoginIdAsLong();
        User u = userMapper.selectById(userId);
        if (u == null || !u.isEnabled()) throw new UnauthorizedException("登录已过期，请重新登录");
        return new CurrentUser(u.getId(), u.getUsername(), u.getDisplayName(),
                u.getRole(), u.getDepartment(), u.getEmployeeId());
    }

    /** 当前登录的 User 实体（供 /api/auth/me 返回完整用户信息）。 */
    public User meUser() {
        if (!StpUtil.isLogin()) throw new UnauthorizedException("未登录，请先登录");
        User u = userMapper.selectById(StpUtil.getLoginIdAsLong());
        if (u == null || !u.isEnabled()) throw new UnauthorizedException("登录已过期，请重新登录");
        return u;
    }

    public void requireAdmin() {
        if (!me().isAdmin()) throw new ForbiddenException("仅管理员可执行此操作");
    }

    /**
     * 仅管理员与人事可查看的内容（操作日志、用户/权限配置、流程自定义）：
     * 部门负责人与普通员工一律不可看，读接口直接返回 403。
     * 注意：HR 在这里只有查看权，写操作仍由 requireAdmin() 与 HR 只读拦截器拦下。
     */
    public void requireAdminOrHr() {
        CurrentUser u = me();
        if (!u.isAdmin() && !u.isHr()) throw new ForbiddenException("仅管理员与人事可查看");
    }

    /**
     * 班次管理权：管理员与人事可以新建/编辑/删除班次定义。
     * 这是 HR 只读规则的唯一例外——班次是排班的基础数据，人事需要维护；
     * 部门负责人不可改班次（班次是全局的，不归某个部门管）。
     */
    public void requireShiftManager() {
        CurrentUser u = me();
        if (!u.isAdmin() && !u.isHr()) {
            throw new ForbiddenException("仅管理员与人事可管理班次");
        }
    }

    /** 部门负责人管辖的部门名；仅角色为 DEPT_MANAGER 时返回部门，其余角色返回 null（不等于全部可见，EMPLOYEE 只看自己）。 */
    public String deptScope() {
        CurrentUser u = me();
        if (u.isDeptManager()) return u.department();
        return null;
    }

    /** 本人关联的员工档案 id：优先账号的 employeeId，其次按用户名等于钉钉 userid 兜底；解析不到返回 null。 */
    public Long selfEmployeeId() {
        CurrentUser u = me();
        if (u.employeeId() != null) return u.employeeId();
        return employeeMapper.findByUserid(u.username()).map(Employee::getId).orElse(null);
    }

    /** 管理员/人事/部门负责人可看的内容（月度报表等）；普通员工直接 403。 */
    public void requireAdminHrOrDeptManager() {
        if (me().isEmployee()) throw new ForbiddenException("普通员工无权查看此内容");
    }

    /** 是否在当前登录用户的可见范围内（ADMIN / HR 全部；DEPT_MANAGER 本部门；EMPLOYEE 仅自己）。 */
    public boolean inScope(Employee e) {
        if (e == null) return false;
        CurrentUser u = me();
        if (u.isEmployee()) {
            Long selfId = selfEmployeeId();
            return selfId != null && selfId.equals(e.getId());
        }
        String scope = deptScope();
        if (scope == null) return true;
        return scope.equals(e.getDeptName());
    }

    public boolean inScopeDept(String deptName) {
        CurrentUser u = me();
        if (u.isEmployee()) return deptName != null && deptName.equals(u.department());
        String scope = deptScope();
        if (scope == null) return true;
        return scope.equals(deptName);
    }

    public void requireEmployeeInScope(Long employeeId) {
        Employee e = employeeMapper.selectById(employeeId);
        if (e == null) throw new IllegalStateException("员工不存在：id=" + employeeId);
        if (!inScope(e)) throw new ForbiddenException("无权操作其他部门的员工数据");
    }

    public void requireEmployeesInScope(Collection<Long> employeeIds) {
        for (Long id : employeeIds) requireEmployeeInScope(id);
    }

    /** 可见员工 id 集合：ADMIN / HR 返回 null 表示全部；DEPT_MANAGER 本部门；EMPLOYEE 仅自己（解析不到档案时为空集）。 */
    public Set<Long> scopedEmployeeIds() {
        CurrentUser u = me();
        if (u.isEmployee()) {
            Long selfId = selfEmployeeId();
            return selfId == null ? Set.of() : Set.of(selfId);
        }
        String scope = deptScope();
        if (scope == null) return null;
        return employeeMapper.findByDeptName(scope).stream()
                .map(Employee::getId).collect(Collectors.toSet());
    }

    public List<Employee> filterEmployees(List<Employee> all) {
        CurrentUser u = me();
        if (u.isEmployee()) {
            Long selfId = selfEmployeeId();
            return selfId == null ? List.of()
                    : all.stream().filter(e -> selfId.equals(e.getId())).toList();
        }
        String scope = deptScope();
        if (scope == null) return all;
        return all.stream().filter(e -> scope.equals(e.getDeptName())).toList();
    }
}
