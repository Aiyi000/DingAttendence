package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 审批评论 —— 宜搭审批节点“高级设置”里允许评论时，办理人/申请人留下的意见。
 * 评论不影响流程走向，只在申请单详情里按时间展示；驳回意见仍以任务的 message 为准。
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("flow_comments")
public class FlowComment implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long approvalId;
    private Long userId;
    private String userName;
    private String content;
    private LocalDateTime createdAt = LocalDateTime.now();
}
