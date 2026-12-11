package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 站内通知 —— 宜搭消息通知节点 / 抄送 / 超时提醒 / 卡片通知的落地点。
 * type：MESSAGE 消息通知节点 / CC 抄送 / TIMEOUT_REMIND 超时提醒 / EMAIL 邮件（未发信的记录）
 *       / CARD 卡片节点 / SYSTEM 系统（如转交、加签、子流程）。
 * approvalId：关联的申请单（可空，如流程级通知）。
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("notifications")
public class Notification implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String type;
    private String title;
    private String content;
    private Long approvalId;
    private Boolean readFlag = false;
    private LocalDateTime createdAt = LocalDateTime.now();
}
