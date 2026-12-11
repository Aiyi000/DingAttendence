package com.attendance.workflow;

import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 超时处理 DTO —— 宜搭审批节点“高级设置”里的超时处理。
 * duration + unit：超时时长（unit：WORKDAY 工作日 / NATURAL_DAY 自然日 / HOUR 小时 / MINUTE 分钟；
 * 本系统按自然时间计算，WORKDAY 按日历日换算，不扣节假日——见 README）。
 * action：REMIND 提醒 / AUTO_PASS 自动通过 / AUTO_REJECT 自动驳回 / AUTO_TRANSFER 自动转交管理员 / JUMP 跳转到指定节点。
 * remindCount：最多提醒次数（≤10）；remindIntervalMinutes：两次提醒间隔（分钟），仅 REMIND 时有效。
 * jumpNodeCode：action=JUMP 时的目标节点编码（设计器里选节点，前端传 nodeCode）。
 */
@Data
@Accessors(chain = true)
public class FlowTimeoutDto {
    private boolean enabled;
    private double duration;
    private String unit;
    private String action;
    private Integer remindCount;
    private Integer remindIntervalMinutes;
    private String jumpNodeCode;
}
