package com.attendance.config;

import com.attendance.service.AuthService;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

/** 启动时补齐演示账号：仅全新安装（users 表为空）时种，已删的演示账号重启后不再复活。 */
@Component
public class AuthSeedRunner implements CommandLineRunner {
    private final AuthService authService;

    AuthSeedRunner(AuthService authService) { this.authService = authService; }

    @Override
    public void run(String... args) {
        authService.ensureSeedUsers();
    }
}
