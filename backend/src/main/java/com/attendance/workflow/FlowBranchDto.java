package com.attendance.workflow;

import lombok.Data;
import lombok.experimental.Accessors;

import java.util.List;

/**
 * 分支 DTO —— 设计器里一个分支节点下并排展示的一个分支。
 *
 * CONDITION（条件分支，互斥）：
 *   - 一个分支有多个条件组，组与组之间是 OR（任一组满足即进入该分支）；
 *   - 一个组内的多个条件是 AND（须全部满足）。
 *   - 分支按顺序执行优先级：引擎按顺序取第一个满足条件的分支；
 *     没有任何条件（groups 为空）的分支为"其他情况"默认分支，总是命中。
 *   - 每个分支内是一串步骤（审批人 / 办理人 / 抄送人），分支执行完后汇合到条件节点之后的步骤。
 *
 * PARALLEL（并行分支）：
 *   - 全部分支同时执行，全部完成后才继续；分支没有条件（groups 忽略）。
 *
 * INCLUSIVE（包容分支）：
 *   - 每个分支有条件组；条件满足的分支都执行（可多个同时执行），全部完成后才继续；
 *   - 没有条件的分支总是执行；至少要有一个无条件分支（否则条件全不满足时流程会卡住），
 *     没有时后端自动补一条指向汇合点的空分支。
 *
 * ROUTE（路由分支）：
 *   - 命中分支直接跳转到目标步骤（targetStepId / targetNodeCode），跳过中间步骤；
 *   - 没有命中时走默认分支（继续正常流程）；分支没有节点列表（nodes 为空）。
 */
@Data
@Accessors(chain = true)
public class FlowBranchDto {

    /** 分支本地 id（前端用） */
    private String id;

    /** 分支名称，如 "请假天数 > 3 天"、"其他情况" */
    private String name;

    /** 条件组列表（OR）。空列表表示默认分支（CONDITION / ROUTE）或总是执行（INCLUSIVE） */
    private List<FlowConditionGroupDto> groups;

    /** 分支内的步骤（仅 APPROVER / HANDLER / CC，不支持嵌套分支节点） */
    private List<FlowStepDto> nodes;

    /** 路由分支的目标步骤 id（前端步骤 id，保存时后端据此解析目标节点编码） */
    private String targetStepId;

    /** 路由分支的目标节点编码（解析已发布定义时填充，前端据此找到目标步骤展示） */
    private String targetNodeCode;
}
