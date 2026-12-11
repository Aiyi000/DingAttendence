package com.attendance.workflow;

import lombok.Data;
import lombok.experimental.Accessors;

import java.util.List;

/**
 * 发送邮件节点配置 —— 宜搭“邮件通知”节点。
 * 本系统未配置邮件发件服务时，节点执行时不真实发信，只把“应发邮件”写入操作日志和通知记录（见 README）。
 */
@Data
@Accessors(chain = true)
public class FlowEmailDto {
    /** 收件人类型：USER 指定成员 / ROLE 指定角色 / FIELD 表单内成员字段 */
    private String recipientsType;
    private List<Long> userIds;
    private String role;
    private String field;
    private String subject;
    private String content;
}
