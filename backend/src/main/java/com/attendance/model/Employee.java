package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@TableName("employees")
public class Employee implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String userid;          // 钉钉 userid
    private String dingtalkUnionid; // 钉钉 unionid（同一开发者账号下跨应用不变，免登与 OAuth2 扫码登录的交汇点）
    private String name;
    private String deptId;
    private String deptName;
    private Integer sortOrder;      // 本部门内的排班表行顺序（越小越靠前）；默认 0，同值时按 id 兜底
    private String groupId;         // 所属考勤组
    private String mobile;
    private LocalDate hireDate;     // 入职日期，用于年假计算
    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime updatedAt = LocalDateTime.now();

    public Employee(String userid, String name, String deptName, String groupId, LocalDate hireDate) {
        this.userid = userid; this.name = name; this.deptName = deptName;
        this.groupId = groupId; this.hireDate = hireDate;
    }
    
    
    
    
    
    
    
    
    
}
