package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** 通用假期余额：按员工 + 假期类型 + 年份。旧 holiday_balances 表保留双写过渡。 */
@Data
@NoArgsConstructor
@TableName("leave_balances")
public class LeaveBalance implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long employeeId;
    private String leaveTypeCode;
    private int balanceYear;
    private double totalHours;
    private double usedHours;
    private double remainingHours;
    private LocalDateTime updatedAt = LocalDateTime.now();
}
