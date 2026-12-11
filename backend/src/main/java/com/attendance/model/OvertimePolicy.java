package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 考勤组级加班策略：convertMode AUTO_COMP_OFF 自动转调休 / AUTO_WORK_HOURS 自动转工时 /
 * MANUAL 人工选择（默认）；三个比例按加班子类型（工作日/周末/节假日）可配，默认 1:1。
 */
@Data
@NoArgsConstructor
@TableName("attendance_group_overtime_policies")
public class OvertimePolicy implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String groupId;
    private String convertMode = "MANUAL";
    private double ratioWeekday = 1;
    private double ratioWeekend = 1;
    private double ratioHoliday = 1;
    private Long updatedBy;
    private LocalDateTime updatedAt = LocalDateTime.now();
}
