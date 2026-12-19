package com.attendance.security;

import com.attendance.model.Role;

/**
 * 当前登录用户（由 PermissionService 从 Sa-Token 会话里解析出来）。
 * Service / Controller 通过它做服务端权限判定，不能只靠前端隐藏按钮。
 */
public record CurrentUser(Long userId, String username, String displayName,
                          Role role, String department, Long employeeId) {
    public boolean isAdmin() { return role == Role.ADMIN; }
    public boolean isHr() { return role == Role.HR; }
    public boolean isDeptManager() { return role == Role.DEPT_MANAGER; }
    public boolean isEmployee() { return role == Role.EMPLOYEE; }
    /**
     * 是否可写数据（排班/人员/请假单等）：只有管理员与部门负责人。
     * 人事（HR）除班次管理等白名单外严格只读——即使某 HR 账号被登记为某部门负责人，
     * 也不能改该部门排班；部门负责人编辑权只属于角色为 DEPT_MANAGER 的账号。
     * 普通员工（EMPLOYEE）同样不可写业务数据，只能提交/撤销自己的申请与审批动作，
     * 其余写接口由拦截器统一返回 403。
     */
    public boolean canWrite() { return role == Role.ADMIN || role == Role.DEPT_MANAGER; }
}
