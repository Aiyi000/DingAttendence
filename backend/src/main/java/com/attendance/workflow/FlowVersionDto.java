package com.attendance.workflow;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 流程定义的一个版本（版本历史用）。 */
@Getter
@Setter
@NoArgsConstructor
public class FlowVersionDto {
    private Long definitionId;
    private String version;
    private Integer isPublish; // 0 未发布 / 1 已发布 / 9 已失效
    private Integer activityStatus; // 0 挂起 / 1 激活
    private String versionState; // DESIGN 设计中 / ENABLED 启用中 / DISABLED 已停用 / HISTORY 历史版本
    private String createdAt;
    private String updatedAt;
}
