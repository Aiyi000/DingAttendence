package com.attendance.controller;

import com.attendance.service.DingTalkOAuth2Service;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.util.Map;

/**
 * Web OAuth2 扫码登录（PC 端 Vue 站用）。
 *
 * 流程：前端 GET /authorize-url 拿授权地址（含 state）-> 跳 login.dingtalk.com 扫码
 * -> 钉钉回调 GET /callback?code&state（302 到前端 /login?oauth_code=...&state=...）
 * -> 前端 POST /token {code} 换 {token, user}。
 * 回调与换码都不需要先登录（SaTokenConfig 里已排除 /api/dingtalk/oauth2/**）。
 */
@RestController
@RequestMapping("/api/dingtalk/oauth2")
public class DingTalkOAuth2Controller {
    private final DingTalkOAuth2Service service;

    DingTalkOAuth2Controller(DingTalkOAuth2Service service) { this.service = service; }

    /** 扫码授权地址：{url, state}，前端把 state 存 sessionStorage，跳 url。 */
    @GetMapping("/authorize-url")
    public Map<String, String> authorizeUrl() {
        return service.authorizeUrl();
    }

    /** 钉钉回调：code + state -> 302 到前端登录页（成功带 oauth_code，失败带 oauth_error）。 */
    @GetMapping("/callback")
    public void callback(@RequestParam(value = "code", required = false) String code,
                         @RequestParam(value = "state", required = false) String state,
                         HttpServletResponse response) throws IOException {
        response.sendRedirect(service.handleCallback(code, state));
    }

    /** 前端用一次性登录码换 {token, user}（与账号密码登录返回体一致）。 */
    @PostMapping("/token")
    public Map<String, Object> token(@RequestBody Map<String, String> body) {
        return service.exchangeLoginCode(body == null ? null : body.get("code"));
    }
}
