package com.attendance.workflow;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

/**
 * 条件 DTO —— 一个简单的字段比较条件，对应 WarmFlow 的条件表达式。
 * WarmFlow 条件语法：op@@field|value，例如 gt@@days|3 表示 days > 3。
 *
 * 支持的字段（发起申请时由后端写入流程变量，见 ApprovalService）：
 *   days  —— 请假天数 / 出差天数（LEAVE、TRIP）
 *   hours —— 加班小时数（OVERTIME）、补卡相关（MAKEUP 用不到）
 *   subType —— 申请子类型（请假类型等）；dept —— 申请人部门名。
 *
 * 支持的运算符（宜搭条件分支 12 种）：
 *   gt（大于）、ge（大于等于）、lt（小于）、le（小于等于）、eq（等于）、ne（不等于）—— WarmFlow 原生；
 *   contains（包含）、notContains（不包含）—— WarmFlow like / notLike；
 *   hasValue（有值）、noValue（没有值）、in（等于任意一个）、notIn（不等于任意一个）
 *     —— WarmFlow 没有这些算子，后端在发起时用 Java 算出派生变量，边条件写成 eq@@派生变量|true（见 README）。
 * in / notIn 的候选值放在 values 里（也可写在 value 里用英文逗号分隔）。
 * 多个条件在同一个条件组内是 AND；多个条件组之间是 OR（见 FlowConditionGroupDto）；条件组可嵌套。
 */
@Getter
@Setter
@NoArgsConstructor
public class FlowConditionDto {
    private String field; // days | hours
    private String op;    // gt | ge | lt | le | eq | ne | contains | notContains | hasValue | noValue | in | notIn
    private String value; // 数值字符串，如 "3"、"1.5"；in/notIn 时也可写 "a,b,c"
    private List<String> values; // in / notIn 的候选值列表

    public FlowConditionDto(String field, String op, String value) {
        this.field = field; this.op = op; this.value = value;
    }
}
