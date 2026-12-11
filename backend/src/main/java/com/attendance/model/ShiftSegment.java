package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.time.LocalTime;

/**
 * 班次的一段工作时间，如普工班的上午段 08:00-12:00、下午段 13:00-18:00。
 * 一段内只有一次上班打卡和一次下班打卡；多段班次一天要打 2×段数次卡。
 * 某段 endTime <= startTime 表示该段跨夜（次日下班），一般只出现在最后一段。
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("shift_segments")
public class ShiftSegment implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long shiftId;
    private int seq; // 段序号，从 0 开始，按时间先后排
    private LocalTime startTime;
    private LocalTime endTime;

    public ShiftSegment(int seq, LocalTime startTime, LocalTime endTime) {
        this.seq = seq; this.startTime = startTime; this.endTime = endTime;
    }

    
    
    
    
}
