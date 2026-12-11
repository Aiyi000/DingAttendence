package com.attendance.config;

import com.attendance.service.AuthService;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

/** 启动时补齐演示账号（已存在的账号不动，不会覆盖已改的密码）。 */
@Component
public class AuthSeedRunner implements CommandLineRunner {
    private final AuthService authService;

    AuthSeedRunner(AuthService authService) { this.authService = authService; }

    @Override
    public void run(String... args) {
        authService.ensureSeedUsers();
    }
}
