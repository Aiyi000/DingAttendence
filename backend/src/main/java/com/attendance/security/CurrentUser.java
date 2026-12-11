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
    /**
     * 是否可写数据（排班/人员/请假单等）：
     * 人事（HR）除班次管理外严格只读——即使某 HR 账号被登记为某部门负责人，
     * 也不能改该部门排班；部门负责人编辑权只属于角色为 DEPT_MANAGER 的账号。
     * HR 唯一的写操作是班次管理、审批流中的审批/驳回（第 2 步）与提交自己的申请单，
     * 其余写接口由拦截器统一返回 403。
     */
    public boolean canWrite() { return role != Role.HR; }
}
