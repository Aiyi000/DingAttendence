package com.attendance.model;

/** 系统角色：ADMIN 管理员（全部数据可看可改）；HR 人事（全部数据仅可查看，班次/假期类型/考勤组/加班策略可维护）；DEPT_MANAGER 部门负责人（仅本部门可看可改）；EMPLOYEE 普通员工（只看自己的数据，只能提交自己的申请）。 */
public enum Role {
    ADMIN("管理员"),
    HR("人事"),
    DEPT_MANAGER("部门负责人"),
    EMPLOYEE("普通员工");

    private final String label;
    Role(String label) { this.label = label; }
    public String getLabel() { return label; }
}
