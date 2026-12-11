package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

@Getter
@Setter
@NoArgsConstructor
@TableName("schedules")
public class Schedule implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long employeeId;
    private LocalDate workDate;
    private Long shiftId;           // 关联班次（shifts 表）；为空时为旧数据/手工排班
    private String shiftName;       // 班次名（冗余保存，方便报表直接读；与班次表保持一致）
    private LocalTime startTime;
    private LocalTime endTime;
    private double scheduledHours;  // 排班小时数
    private LocalDateTime createdAt = LocalDateTime.now();


    
    
    
    
    
    
    
    
}
