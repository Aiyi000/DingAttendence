package com.attendance.workflow;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 字段权限 DTO —— 宜搭流程设计器里“设置字段权限”：申请表单上某个字段在该节点可见/可改。
 * field 取值：申请表单字段，如 durationHours（时长）、reason（事由）、subType（请假类型）、makeupDate（补卡日期）。
 * permission：EDIT 可编辑 / VIEW 仅查看 / HIDDEN 隐藏。
 */
@Data
@Accessors(chain = true)
public class FlowFieldPermissionDto {
    private String field;
    private String permission;
}
