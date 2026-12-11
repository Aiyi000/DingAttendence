package com.attendance.config;

import cn.dev33.satoken.stp.StpInterface;
import com.attendance.mapper.UserMapper;
import com.attendance.model.Role;
import com.attendance.model.User;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Sa-Token 角色/权限数据源：按登录账号的 role 返回。
 * 角色名与 Role 枚举一致：ADMIN / HR / DEPT_MANAGER。
 * 权限字符串目前只做分层标识，接口级判定仍由 PermissionService + 拦截器执行。
 */
@Component
public class StpInterfaceImpl implements StpInterface {
    private final UserMapper userMapper;

    StpInterfaceImpl(UserMapper userMapper) { this.userMapper = userMapper; }

    @Override
    public List<String> getRoleList(Object loginId, String loginType) {
        User u = userMapper.selectById(Long.valueOf(loginId.toString()));
        if (u == null || !u.isEnabled()) return List.of();
        return List.of(u.getRole().name());
    }

    @Override
    public List<String> getPermissionList(Object loginId, String loginType) {
        User u = userMapper.selectById(Long.valueOf(loginId.toString()));
        if (u == null || !u.isEnabled()) return List.of();
        return switch (u.getRole()) {
            case ADMIN -> List.of("*");
            // HR：全部可看 + 审批决定 + 班次管理（HR 只读规则的唯一例外）；其余写操作由拦截器拦
            case HR -> List.of("data:read", "approval:decide", "shift:write");
            case DEPT_MANAGER -> List.of("data:read", "data:write:dept", "approval:decide:dept");
            default -> List.of("data:read");
        };
    }
}
