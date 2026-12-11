package com.attendance.workflow;

import lombok.Data;
import lombok.experimental.Accessors;

import java.util.List;

/** 消息通知节点配置 —— 宜搭“消息通知”节点：流程到达该节点时发送站内通知并记录。 */
@Data
@Accessors(chain = true)
public class FlowMessageDto {
    /** 收件人类型：USER 指定成员 / ROLE 指定角色 / FIELD 表单内成员字段 */
    private String recipientsType;
    private List<Long> userIds;
    private String role;
    private String field;
    /** 通知内容（支持 ${applicantName}、${typeName}、${durationHours} 等占位符） */
    private String content;
    /** 触发时机：NODE 到达节点时（默认）/ START 流程开始 / END 流程结束 */
    private String triggerStage;
}
