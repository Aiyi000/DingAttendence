package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * 班次—部门关联（表 shift_departments）：一个班次可分配给多个部门。
 * 班次本身不存部门列表时视为全部部门可用（shifts.all_departments=true），
 * 此时本表无该班次的行；仅 all_departments=false 时本表才有行。
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("shift_departments")
public class ShiftDepartment {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long shiftId;
    private String deptName;

    public ShiftDepartment(Long shiftId, String deptName) {
        this.shiftId = shiftId;
        this.deptName = deptName;
    }
}
