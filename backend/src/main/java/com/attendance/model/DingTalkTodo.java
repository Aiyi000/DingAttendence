package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 审批单与钉钉待办的映射（审批单 id ↔ 钉钉 taskId ↔ sourceId）。
 * sourceId 用 "approval-" + 审批单 id，保证唯一；钉钉侧重复创建会报 task existed，
 * 因此提交钩子先按 sourceId 查本地映射，已有 taskId 时直接复用，不重复创建。
 * status：TODO（待办）/ DONE（已完成）。
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("dingtalk_todo")
public class DingTalkTodo implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long approvalId;
    private String sourceId;
    private String taskId;
    private String executorUnionid;
    private String status;
    /** 钉钉待办的截止时间（节点超时配置或 dingtalk.todo.due-hours 默认值算出），便于排查提醒。 */
    private LocalDateTime dueTime;
    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime updatedAt = LocalDateTime.now();
}
