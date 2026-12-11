package com.attendance.workflow;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 卡片节点配置 —— 宜搭“卡片节点”：向一个群组发送一张流程卡片（简化实现：卡片记录展示在审批详情里，并发一条通知）。
 * action：SEND 发送卡片 / UPDATE 更新已发送卡片的状态或内容（update 时用 cardId 定位）。
 */
@Data
@Accessors(chain = true)
public class FlowCardDto {
    private String group;
    private String title;
    private String content;
    private String action;
    private Long cardId;
}
