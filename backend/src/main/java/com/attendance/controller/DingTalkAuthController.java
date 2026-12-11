package com.attendance.controller;

import com.attendance.log.OperationLog;
import com.attendance.service.DingTalkAuthService;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 钉钉免登登录（小程序 / H5 微应用内调用）。
 * 本接口本身不拦截（见 SaTokenConfig：/api/dingtalk/login 免登录），
 * code 只在后端使用，前端只传 code，不传任何密钥。
 *
 * 入参：{code}，演示模式下可用 {code: "mock:<钉钉userid>"} 或 {mockUserid: "<钉钉userid>"}。
 * 返回：{token, user}，与账号密码登录一致；前端拿到 token 后按老规矩以 satoken 请求头携带。
 */
@RestController
@RequestMapping("/api/dingtalk")
public class DingTalkAuthController {
    private final DingTalkAuthService authService;

    DingTalkAuthController(DingTalkAuthService authService) { this.authService = authService; }

    @PostMapping("/login")
    @OperationLog(module = "登录", action = "钉钉免登登录")
    public Map<String, Object> login(@RequestBody Map<String, String> body) {
        return authService.loginByCode(body.get("code"), body.get("mockUserid"));
    }
}
