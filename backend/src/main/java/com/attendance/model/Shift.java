package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 班次：可自由配置的上班时间段，如白班 09:00-18:00、夜班 20:00-08:00（跨夜）、半天班 09:00-12:00。
 * workHours 与 overnight 由服务端按 startTime/endTime/restMinutes 自动算出，不由前端传入为准。
 * 多段班次（如普工班 08:00-12:00 + 13:00-18:00）的段存在 shift_segments 表，
 * 由 ShiftService 显式读写（MyBatis-Plus 不做 JPA 式的级联）。
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("shifts")
public class Shift implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String name;            // 如：白班
    private String code;            // 如：DAY / NIGHT / HALF，全局唯一
    private LocalTime startTime;    // 上班时间
    private LocalTime endTime;      // 下班时间；小于等于 startTime 时表示跨夜（次日下班）
    private double workHours;       // 工作小时数 = 各段时长之和 - 休息分钟（段间间隔不计入）
    private boolean overnight;      // 是否跨夜（endTime <= startTime）
    private int restMinutes;        // 班内休息分钟数（如午休 60 分钟）；多段班次的段间间隔（午休）不计入工时，restMinutes 是段内另扣的休息
    private String color = "#2563eb"; // 排班表里的单元格配色
    private boolean enabled = true; // 停用后排班时不再可选，已有排班不受影响
    private boolean allDepartments = true; // true=全部部门可用；false=仅 departments 里的部门可用
    private String remark;
    private LocalDateTime createdAt = LocalDateTime.now();

    /** 适用部门名列表（allDepartments=false 时有效）。非表字段，存 shift_departments 表，由 ShiftService 填充。 */
    @TableField(exist = false)
    private List<String> departments = new ArrayList<>();

    /** 工作时段列表（多段班次，如普工班 08:00-12:00 + 13:00-18:00）。非表字段，由 ShiftService 填充。 */
    @TableField(exist = false)
    private List<ShiftSegment> segments = new ArrayList<>();

    /**
     * 生效的段列表：配置了多段用多段，否则用 startTime/endTime 拼成一段
     * （兼容旧的单段时间班次）。
     */
    public List<ShiftSegment> effectiveSegments() {
        if (segments != null && !segments.isEmpty()) return segments;
        ShiftSegment s = new ShiftSegment();
        s.setSeq(0); s.setStartTime(startTime); s.setEndTime(endTime);
        return List.of(s);
    }

    public Shift(String name, String code, LocalTime startTime, LocalTime endTime, int restMinutes, String color) {
        this.name = name; this.code = code; this.startTime = startTime; this.endTime = endTime;
        this.restMinutes = restMinutes; this.color = color;
    }


    
    
    
    
    
    
    
    
    
    
    
    public void setSegments(List<ShiftSegment> v) { this.segments = v == null ? new ArrayList<>() : v; }
}
