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
@TableName("attendance_groups")
public class AttendanceGroup implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String groupId;
    private String name;
    private String deptName;
    private LocalDateTime createdAt = LocalDateTime.now();

    public AttendanceGroup(String groupId, String name) { this.groupId = groupId; this.name = name; }
    
    
    
    
}
