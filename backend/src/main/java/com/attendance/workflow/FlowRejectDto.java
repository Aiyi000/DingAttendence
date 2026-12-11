package com.attendance.workflow;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 驳回配置 —— 宜搭审批节点“跳转配置”里的驳回设置。
 * allowResubmit：驳回后允许发起人重新提交（重新发起一个新流程实例；否则驳回即终结）。
 * rollbackNodeCode：驳回时回退到的指定节点编码（为空表示驳回即终结流程；指定后驳回跳回该节点重新审批）。
 */
@Data
@Accessors(chain = true)
public class FlowRejectDto {
    private Boolean allowResubmit;
    private String rollbackNodeCode;
}
