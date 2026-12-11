package com.attendance.workflow;

import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.core.util.StrUtil;
import com.attendance.mapper.EmployeeMapper;
import com.attendance.mapper.UserMapper;
import com.attendance.model.Role;
import com.attendance.model.User;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.dromara.warm.flow.core.handler.PermissionHandler;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * WarmFlow 办理人权限处理器（Spring Bean）。
 *
 * 关键约定：
 * - getHandler()：当前登录用户的 userId（字符串）。WarmFlow 用它记录流程创建人/办理人。
 * - permissions()：当前用户的权限标识，必须包含纯 userId 字符串——
 *   WarmFlow 审批时校验“调用者标识 ∩ 待办任务办理人（flow_user.processed_by）”
 *   是否有交集，交集为空会报无权限；同时返回 role:/dept:/user: 形式的标识备用。
 * - convertPermissions()：把流程定义节点上的 permissionFlag 转成具体办理人 userId：
 *   role:HR -> 全部在用 HR 账号；dept:技术部 -> 该部门全部在用账号；
 *   user:5 -> 5；纯数字（如 ${deptManager} 解析出的值）原样通过。
 *
 * 注意：本类故意不写无参构造器——WarmFlow 的 FlowEngine.initBean 会先尝试
 * newInstance()，无参构造不存在时才回退到 Spring Bean；只有走 Spring Bean，
 * 构造注入的 UserMapper/EmployeeMapper 才可用。
 */
@Component
public class AttendancePermissionHandler implements PermissionHandler {
    private final UserMapper userMapper;
    private final EmployeeMapper employeeMapper;

    public AttendancePermissionHandler(UserMapper userMapper, EmployeeMapper employeeMapper) {
        this.userMapper = userMapper; this.employeeMapper = employeeMapper;
    }

    @Override
    public String getHandler() {
        if (!StpUtil.isLogin()) return null;
        return String.valueOf(StpUtil.getLoginIdAsLong());
    }

    @Override
    public List<String> permissions() {
        if (!StpUtil.isLogin()) return List.of();
        User u = userMapper.selectById(StpUtil.getLoginIdAsLong());
        if (u == null || !u.isEnabled()) return List.of();
        List<String> flags = new ArrayList<>();
        flags.add(String.valueOf(u.getId())); // 纯 userId：审批校验与 flow_user.processed_by 求交集用
        flags.add("user:" + u.getId());
        flags.add("role:" + u.getRole().name());
        if (StrUtil.isNotBlank(u.getDepartment())) flags.add("dept:" + u.getDepartment());
        return flags;
    }

    @Override
    public List<String> convertPermissions(List<String> permissions) {
        List<String> out = new ArrayList<>();
        for (String p : permissions) {
            if (StrUtil.isBlank(p)) continue;
            if (p.startsWith("role:")) {
                Role role;
                try {
                    role = Role.valueOf(p.substring("role:".length()));
                } catch (IllegalArgumentException e) {
                    continue;
                }
                for (User u : userMapper.findByRole(role)) {
                    if (u.isEnabled()) out.add(String.valueOf(u.getId()));
                }
            } else if (p.startsWith("dept:")) {
                String dept = p.substring("dept:".length());
                List<User> users = userMapper.selectList(
                        new LambdaQueryWrapper<User>().eq(User::getDepartment, dept));
                for (User u : users) {
                    if (u.isEnabled()) out.add(String.valueOf(u.getId()));
                }
            } else if (p.startsWith("user:")) {
                out.add(p.substring("user:".length()));
            } else {
                out.add(p); // 纯 userId（如 ${deptManager} 解析出的值）原样通过
            }
        }
        return out;
    }

    /** 某部门的负责人 userId（角色为 DEPT_MANAGER 且 department 等于该部门）；没有返回 null。 */
    public Long deptManagerUserId(String deptName) {
        if (StrUtil.isBlank(deptName)) return null;
        return userMapper.findByRoleAndDepartment(Role.DEPT_MANAGER, deptName).stream()
                .filter(User::isEnabled)
                .map(User::getId)
                .findFirst()
                .orElse(null);
    }

    /** 全部在用的 HR 账号 userId。 */
    public List<Long> hrUserIds() {
        return userMapper.findByRole(Role.HR).stream()
                .filter(User::isEnabled)
                .map(User::getId)
                .toList();
    }
}
