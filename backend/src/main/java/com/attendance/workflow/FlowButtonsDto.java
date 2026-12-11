package com.attendance.workflow;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 操作按钮配置 —— 宜搭审批节点“操作按钮”：审批人在审批页能点的按钮及意见必填要求。
 * approveOpinionRequired：点“同意”时意见必填（默认 true）；rejectOpinionRequired：点“拒绝”时意见必填（默认 true）。
 * allowDraft：允许保存草稿；allowTransfer：允许转交；allowAddSign：允许加签；addSignCap：加签人数上限。
 */
@Data
@Accessors(chain = true)
public class FlowButtonsDto {
    private Boolean approveOpinionRequired;
    private Boolean rejectOpinionRequired;
    private Boolean allowDraft;
    private Boolean allowTransfer;
    private Boolean allowAddSign;
    private Integer addSignCap;
}
