package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.time.LocalDateTime;

/**
 * 登录账号（本地账号，与钉钉账号无关）。
 * 密码只存 BCrypt 哈希，绝不存明文。
 * department：DEPT_MANAGER 管辖的部门名（与 Employee.deptName 对应）；
 * HR 的 department 固定为其所在部门（人事部），仅用于展示；
 * ADMIN 的 department 可空。
 *
 * 注意：HR 角色除班次管理外严格只读——即使某 HR 账号被登记为某部门负责人，
 * 也不能获得该部门排班的编辑权；部门负责人编辑权只属于角色为 DEPT_MANAGER 的账号。
 * 例外：HR 可以新建/编辑/删除班次定义（Shift），其余写操作一律禁止。
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("users")
public class User implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String username;
    private String passwordHash;
    private String displayName;
    private Role role;
    private String department;
    private Long employeeId;   // 可选：关联的 Employee
    private boolean enabled = true;
    private LocalDateTime createdAt = LocalDateTime.now();

    public User(String username, String passwordHash, String displayName, Role role, String department) {
        this.username = username; this.passwordHash = passwordHash;
        this.displayName = displayName; this.role = role; this.department = department;
    }

    
    
    
    
    
    
    
    
}
