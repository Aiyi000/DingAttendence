package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.time.LocalDateTime;

/**
 * 审批申请单（请假 / 加班 / 出差 / 补卡 共用）。
 * 流程：员工提交 -> 部门负责人审批（第 1 步）-> 人事审批（第 2 步）-> 已批准；
 * 任一步驳回即结束为已拒绝；申请人可在待审批时撤销。
 * status：PENDING_DEPT 待部门审批 / PENDING_HR 待人事审批 /
 *         APPROVED 已批准 / REJECTED 已拒绝 / CANCELLED 已撤销。
 * 审批流由 WarmFlow 引擎驱动（见 workflow 包）：提交即启动流程实例，
 * 步骤历史以 WarmFlow 的 flow_his_task 为准，不再另建本地审批记录表。
 * type：LEAVE 请假 / OVERTIME 加班 / TRIP 出差 / MAKEUP 补卡。
 * 请假单（LEAVE）最终批准时才生成/更新 LeaveRecord 并扣假期余额。
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("approvals")
public class Approval implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long applicantId;       // 申请人 employeeId
    private String applicantName;   // 申请人姓名（冗余，便于列表展示）
    private String deptName;        // 申请人所在部门
    private String type;            // LEAVE / OVERTIME / TRIP / MAKEUP
    private String subType;         // 请假子类型：年假/病假/事假/其他；加班/出差/补卡可填具体事由分类
    private LocalDateTime startTime;
    private LocalDateTime endTime;
    private double durationHours;   // 时长（小时）
    private String reason;          // 申请事由
    private String status = "PENDING_DEPT";
    private String currentStep = "DEPT"; // DEPT 部门审批中 / HR 人事审批中 / DONE 已完结
    private Long leaveId;           // 关联的 LeaveRecord（请假最终批准时生成）
    private Long flowInstanceId;    // 关联的 WarmFlow 流程实例 id
    private String flowCode;        // 流程编码：leave-approval / overtime-approval / trip-approval / makeup-approval
    private java.time.LocalDate makeupDate; // 补卡日期（仅 MAKEUP）
    private java.time.LocalTime punchTime;  // 补卡时间（仅 MAKEUP）

    /** 当前待办的 WarmFlow 任务 id（非表字段，列表/详情接口填充）。 */
    @TableField(exist = false)
    private Long taskId;

    /** 当前环节的展示名（如“部门负责人审批”，非表字段，接口填充）。 */
    @TableField(exist = false)
    private String currentStepName;

    /**
     * 发起人自选节点的选人结果：节点编码 → 用户 id（非表字段，仅提交时接收）。
     * 节点编码来自已发布流程定义里的自选节点（见 /api/flows/{flowCode}/self-select-nodes）。
     */
    @TableField(exist = false)
    private java.util.Map<String, Long> selectedApprovers;
    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime updatedAt = LocalDateTime.now();

    
    
    
    
    
    
    
    
    
    
    
    
    
    
}
