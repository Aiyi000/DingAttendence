package com.attendance.workflow;

import lombok.Data;
import lombok.experimental.Accessors;

import java.util.List;

/**
 * 发起节点配置 —— 宜搭发起人节点：谁可以提交 + 发起人字段权限。
 * submitScope：ALL 全部成员 / ROLE 指定角色 / USER 指定成员。
 * fieldPermissions：发起人在提交表单上各字段的权限（EDIT 可编辑 / VIEW 仅查看 / HIDDEN 隐藏）。
 */
@Data
@Accessors(chain = true)
public class FlowInitiatorDto {
    private String submitScope;
    private List<String> submitRoles;
    private List<Long> submitUserIds;
    private List<FlowFieldPermissionDto> fieldPermissions;
}
