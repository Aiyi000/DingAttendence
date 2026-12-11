package com.attendance.workflow;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;

/**
 * 流程定义（编辑模型）：一个申请类型对应一个 flowCode。
 * steps 是钉钉设计器画布自上而下的步骤序列（审批人 / 抄送人 / 条件分支）；
 * 发起人是固定开始节点，不在列表中；开始/结束节点与条件网关由后端按
 * WarmFlow 模型自动生成，前端只画设计器画布。
 */
@Getter
@Setter
@NoArgsConstructor
public class FlowDefinitionDto {
    private String flowCode;   // leave-approval 等
    private String flowName;   // 请假审批
    private String type;       // LEAVE / OVERTIME / TRIP / MAKEUP
    private Long definitionId; // WarmFlow 定义 id（当前版本：已发布优先，否则最新草稿）
    private String version;    // 版本号字符串
    private Integer isPublish; // 0 未发布（草稿）/ 1 已发布 / 9 已失效
    private boolean hasDraft;  // 是否存在未发布的草稿版本
    private Long draftDefinitionId;
    private String draftVersion;
    private int nodeCount;     // 审批节点数（不含开始/结束/网关/抄送）
    private String updatedAt;  // yyyy-MM-dd HH:mm:ss
    private List<FlowStepDto> steps;

    /** 发起节点配置（发起权限 + 发起人字段权限，见 FlowInitiatorDto；存在开始节点的 ext 里） */
    private FlowInitiatorDto initiatorConfig;

    /** 自动审批规则（流程级，见 FlowAutoApprovalDto；存在开始节点的 ext 里） */
    private FlowAutoApprovalDto autoApproval;

    /**
     * 加班转换方式（流程级覆盖，仅加班流用；存在开始节点的 ext 里）：
     * AUTO_COMP_OFF 自动转调休 / AUTO_WORK_HOURS 自动转工时 / MANUAL 人工选择 /
     * FOLLOW 跟随考勤组策略；空 = 跟随考勤组策略。
     */
    private String overtimeConvertMode;

    /** WarmFlow 活动状态：1 激活 / 0 挂起（已停用）。挂起的已发布流程不能再发起新申请，运行中实例不受影响。 */
    private Integer activityStatus;

    /** 版本状态（前端展示用）：DESIGN 设计中 / ENABLED 启用中 / DISABLED 已停用 / HISTORY 历史版本 */
    private String versionState;
}
