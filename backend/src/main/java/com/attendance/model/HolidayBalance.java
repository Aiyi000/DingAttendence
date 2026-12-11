package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@TableName("holiday_balances")
public class HolidayBalance implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long employeeId;
    private int balanceYear;
    private double annualTotal;     // 年假总额（小时）
    private double annualUsed;      // 年假已用（小时）
    private double annualRemaining; // 年假剩余（小时）
    private double sickUsed;        // 病假已用（小时）
    private double personalUsed;    // 事假已用（小时）
    private LocalDateTime updatedAt = LocalDateTime.now();

    
    
    
    
    
    
    
    
}
