package com.attendance.controller;

import com.attendance.service.AuthService;
import com.attendance.service.PermissionService;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 登录 / 登出 / 当前登录用户（Sa-Token）。
 * 登录接口本身不拦截（见 SaTokenConfig）；登出与 /me 需要登录。
 * 操作日志：登录/登出由 @OperationLog 切面记录（见 log 包）。
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService authService;
    private final PermissionService permission;

    AuthController(AuthService authService, PermissionService permission) {
        this.authService = authService; this.permission = permission;
    }

    @PostMapping("/login")
    @com.attendance.log.OperationLog(module = "登录", action = "登录")
    public Map<String, Object> login(@RequestBody Map<String, String> body) {
        return authService.login(body.get("username"), body.get("password"));
    }

    @PostMapping("/logout")
    @com.attendance.log.OperationLog(module = "登录", action = "登出")
    public Map<String, Object> logout() {
        authService.logout();
        return Map.of("ok", true);
    }

    @GetMapping("/me")
    public Map<String, Object> me() {
        return AuthService.publicUser(permission.meUser());
    }
}
