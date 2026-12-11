package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 每次发钉钉待办 / 工作通知的发送记录（便于排查“为什么没收到”）。
 * status：OK（钉钉返回成功）/ FAILED（钉钉返回错误，detail 存返回体）/
 * MOCK（演示模式，未真的发出去）。
 * 注意：工作通知有限流（同内容每天 1 条、每人每天 500 条），超限时接口仍返回成功
 * 但用户收不到——因此“OK”只代表接口调用成功，不代表用户一定收到。
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("dingtalk_message_log")
public class DingTalkMessageLog implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String type;        // TODO / TODO_DONE / OA
    private String receiver;    // 接收人：待办用 unionId，工作通知用 userid
    private String title;
    private String status;      // OK / FAILED / MOCK
    private String taskId;      // 钉钉侧 taskId（待办 id 或工作通知 task_id）
    private String detail;      // 失败时的返回体，或演示模式下的跳转链接
    private LocalDateTime createdAt = LocalDateTime.now();
}
