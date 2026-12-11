package com.attendance.workflow;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 高级设置 —— 宜搭审批/办理节点“高级设置”。
 * allowTransfer：允许转交（转交后可选择是否通知原审批人——转交接口用 notifyOriginal 参数）；
 * allowAddSign：允许加签；addSignCap：加签人数上限；
 * allowReturn：允许退回（退回目标在“跳转配置”里选节点）；
 * allowComment：允许评论（评论对审批人/办理人/抄送人可见）；
 * allowRecall：发起人提交后允许收回；
 * timeout：超时处理（见 FlowTimeoutDto）。
 */
@Data
@Accessors(chain = true)
public class FlowAdvancedDto {
    private Boolean allowTransfer;
    private Boolean allowAddSign;
    private Integer addSignCap;
    private Boolean allowReturn;
    private Boolean allowComment;
    private Boolean allowRecall;
    private FlowTimeoutDto timeout;
}
