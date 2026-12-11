package com.attendance.workflow;

import lombok.Data;
import lombok.experimental.Accessors;

import java.util.List;

/**
 * 条件组 DTO —— 组内多个条件为 AND 关系。
 * 对应钉钉设计器条件分支里一个分支下的一组"且"条件。
 * groups：嵌套条件组（与 conditions 一起按 AND 计算；顶层组之间是 OR）。
 */
@Data
@Accessors(chain = true)
public class FlowConditionGroupDto {

    /** 组内条件列表（AND） */
    private List<FlowConditionDto> conditions;

    /** 嵌套条件组（与 conditions 一起按 AND 计算） */
    private List<FlowConditionGroupDto> groups;
}
