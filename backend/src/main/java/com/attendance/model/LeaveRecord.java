package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 请假单（已批准的请假事实，供每日核对与假期扣减使用）。
 * 经审批流提交的请假会先以 PENDING 状态建一条并关联 approvalId，
 * 只有最终批准后才变为 APPROVED；钉钉同步与演示种子直接建 APPROVED 的单（approvalId 为空）。
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("leave_records")
public class LeaveRecord implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long employeeId;
    private LocalDate startDate;
    private LocalDate endDate;
    private String type;            // ANNUAL 年假 / SICK 病假 / PERSONAL 事假 / OTHER
    private double hours;
    private String status = "PENDING"; // PENDING 待审批 / APPROVED 已批准 / REJECTED 已拒绝 / CANCELLED 已撤销
    private String reason;
    private Long approvalId;        // 关联的审批单（经审批流提交时填；钉钉同步/演示种子为空）
    private LocalDateTime createdAt = LocalDateTime.now();

    
    
    
    
    
    
    
    
    
}
