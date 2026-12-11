package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 加班转换记录：一单只转一次（approvalId 唯一）。
 * mode：PENDING 待选择 / COMP_OFF 转调休 / WORK_HOURS 转工时 / SPLIT 拆分；
 * status：PENDING 待处理 / DECIDED 已处理。
 * compOffHours 为已按折算比例折算后的调休小时；workHours 为转工时的小时。
 */
@Data
@NoArgsConstructor
@TableName("overtime_conversions")
public class OvertimeConversion implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long approvalId;
    private Long employeeId;
    private String deptName;
    private LocalDate overtimeDate;
    private double overtimeHours;
    private String subType;         // WEEKDAY 工作日 / WEEKEND 周末 / HOLIDAY 节假日
    private String mode = "PENDING";
    private String status = "PENDING";
    private double compOffHours;
    private double workHours;
    private Double ratioApplied;    // 决策时用的折算比例
    private Long decidedBy;
    private LocalDateTime decidedAt;
    private LocalDateTime expiresAt; // 转调休部分的到期时间（与 grant 一致）
    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime updatedAt = LocalDateTime.now();
}
