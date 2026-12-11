package com.attendance.service;

import com.attendance.security.UnauthorizedException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Web OAuth2 扫码登录（PC 端 Vue 站用，小程序免登不走这里）。
 *
 * 新版 v1.0 链路（钉钉官方推荐；JustAuth 内置的 AuthDingTalkRequest 走的是
 * 旧版 tmp_auth_code + /sns/getuserinfo_bycode，本项目不采用）：
 * 1. 前端拿 authorize-url 跳到 login.dingtalk.com/oauth2/auth，用户扫码/确认授权
 *    （scope=openid，prompt=consent；authCode 5 分钟有效，只能用一次）；
 * 2. 钉钉回调 GET /api/dingtalk/oauth2/callback?code&state；
 * 3. 后端用 code 换 userAccessToken：
 *    POST https://api.dingtalk.com/v1.0/oauth2/userAccessToken
 *    {clientId, clientSecret, code, grantType: "authorization_code"}；
 * 4. GET https://api.dingtalk.com/v1.0/contact/users/me
 *    （头 x-acs-dingtalk-access-token，需应用具备 Contact.User.Read 权限）
 *    拿到 unionId（个人维度身份，不直接给企业内 userid）；
 * 5. 企业 token 调 POST /topapi/user/getbyunionid {unionid} 换企业内 userid；
 *    非本企业用户这里报 60121，登录终止；
 * 6. userid -> 员工档案 -> 关联账号 -> Sa-Token 会话（与免登共用
 *    DingTalkAuthService.loginByUserid）。
 *
 * 安全设计：token 不经过 URL。回调完成后后端只发一个一次性登录码（5 分钟有效，
 * 用一次即删），重定向到前端 /login?oauth_code=...&state=...，前端再用
 * POST /api/dingtalk/oauth2/token 换 {token, user}。
 * state 防 CSRF：authorize-url 时后端生成并记下来（10 分钟有效），回调时校验并删除；
 * 前端也把 state 存 sessionStorage，回调回来时比对 URL 里的 state，不一致就拒绝。
 *
 * 演示模式（mock-mode=true 或 AppKey 仍是占位值）：不调真实钉钉接口。
 * authorize-url 直接返回指向回调的 URL（code=mock:zhangsan），回调按演示规则
 * 解析 userid（mock:<userid> 或已存在的员工 userid），其余流程与真实一致，
 * 便于在没有真实配置时走通整个扫码登录链路。
 */
@Service
public class DingTalkOAuth2Service {
    private static final String AUTHORIZE_URL = "https://login.dingtalk.com/oauth2/auth";
    private static final long STATE_TTL_MILLIS = 10 * 60 * 1000L;
    private static final long LOGIN_CODE_TTL_MILLIS = 5 * 60 * 1000L;

    private final RestTemplate restTemplate;
    private final DingTalkService dingTalkService;
    private final DingTalkAuthService authService;

    @Value("${dingtalk.app-key:YOUR_APP_KEY}")
    private String appKey;
    @Value("${dingtalk.app-secret:}")
    private String appSecret;
    @Value("${dingtalk.api-base-url:https://api.dingtalk.com}")
    private String apiBaseUrl;
    @Value("${dingtalk.base-url:https://oapi.dingtalk.com}")
    private String baseUrl;
    @Value("${dingtalk.oauth2.redirect-uri:http://localhost:8080/api/dingtalk/oauth2/callback}")
    private String redirectUri;
    @Value("${dingtalk.oauth2.frontend-base-url:http://localhost:5173}")
    private String frontendBaseUrl;

    private final ObjectMapper mapper = new ObjectMapper();
    /** state -> 生成时间（毫秒），回调时校验并删除。 */
    private final ConcurrentHashMap<String, Long> states = new ConcurrentHashMap<>();
    /** 一次性登录码 -> {token, user}，换一次即删。 */
    private final ConcurrentHashMap<String, IssuedLogin> loginCodes = new ConcurrentHashMap<>();

    private record IssuedLogin(String token, Object user, long expiresAt) {}

    DingTalkOAuth2Service(RestTemplate restTemplate, DingTalkService dingTalkService,
                          DingTalkAuthService authService) {
        this.restTemplate = restTemplate;
        this.dingTalkService = dingTalkService;
        this.authService = authService;
    }

    /** 前端“钉钉扫码登录”按钮点开的授权地址 + state（前端把 state 存 sessionStorage 待回调比对）。 */
    public Map<String, String> authorizeUrl() {
        purgeExpired();
        String state = newState();
        String url;
        if (dingTalkService.isMockMode()) {
            url = redirectUri + "?code=" + urlEncode("mock:zhangsan") + "&state=" + urlEncode(state);
        } else {
            url = AUTHORIZE_URL
                    + "?redirect_uri=" + urlEncode(redirectUri)
                    + "&response_type=code"
                    + "&client_id=" + urlEncode(appKey)
                    + "&scope=openid"
                    + "&state=" + urlEncode(state)
                    + "&prompt=consent";
        }
        return Map.of("url", url, "state", state);
    }

    /**
     * 钉钉回调：校验 state，换 userid，完成登录，返回前端重定向地址
     *（{frontendBaseUrl}/login?oauth_code=...&state=...，失败时带 oauth_error）。
     */
    public String handleCallback(String code, String state) {
        try {
            validateState(state);
            if (code == null || code.isBlank()) throw new UnauthorizedException("缺少钉钉授权码");
            Map<String, Object> login;
            if (dingTalkService.isMockMode()) {
                String userid = resolveMockUserid(code);
                login = authService.loginByUserid(userid, "mock-union-" + userid);
            } else {
                String userAccessToken = exchangeUserAccessToken(code);
                String unionid = getUnionidByUserToken(userAccessToken);
                String userid = getUseridByUnionid(unionid);
                login = authService.loginByUserid(userid, unionid);
            }
            String loginCode = UUID.randomUUID().toString().replace("-", "");
            loginCodes.put(loginCode, new IssuedLogin(
                    String.valueOf(login.get("token")), login.get("user"),
                    System.currentTimeMillis() + LOGIN_CODE_TTL_MILLIS));
            return frontendBaseUrl + "/login?oauth_code=" + loginCode + "&state=" + urlEncode(state);
        } catch (UnauthorizedException e) {
            return frontendBaseUrl + "/login?oauth_error=" + urlEncode(e.getMessage()) + "&state=" + urlEncode(state == null ? "" : state);
        }
    }

    /** 前端用回调给的一次性登录码换 {token, user}（用一次即删，过期或用过都拒绝）。 */
    public Map<String, Object> exchangeLoginCode(String code) {
        purgeExpired();
        if (code == null || code.isBlank()) throw new UnauthorizedException("缺少登录码，请重新扫码");
        IssuedLogin issued = loginCodes.remove(code);
        if (issued == null) throw new UnauthorizedException("登录码无效或已使用，请重新扫码");
        if (System.currentTimeMillis() > issued.expiresAt()) throw new UnauthorizedException("登录已过期，请重新扫码");
        return Map.of("token", issued.token(), "user", issued.user());
    }

    private String newState() {
        String state = UUID.randomUUID().toString().replace("-", "");
        states.put(state, System.currentTimeMillis());
        return state;
    }

    /** 顺手清掉过期的 state 与一次性登录码（内存表，不设定时任务）。 */
    private void purgeExpired() {
        long now = System.currentTimeMillis();
        states.entrySet().removeIf(e -> now - e.getValue() > STATE_TTL_MILLIS);
        loginCodes.entrySet().removeIf(e -> now > e.getValue().expiresAt());
    }

    private void validateState(String state) {
        if (state == null || state.isBlank()) throw new UnauthorizedException("缺少 state 参数，请重新扫码");
        Long createdAt = states.remove(state);
        if (createdAt == null) throw new UnauthorizedException("state 已过期或无效，请重新扫码");
        if (System.currentTimeMillis() - createdAt > STATE_TTL_MILLIS) {
            throw new UnauthorizedException("扫码已超时，请重新扫码");
        }
    }

    /** authCode -> userAccessToken（code 只能用一次，5 分钟有效）。 */
    private String exchangeUserAccessToken(String code) {
        JsonNode node;
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            Map<String, String> body = Map.of(
                    "clientId", appKey,
                    "clientSecret", appSecret,
                    "code", code,
                    "grantType", "authorization_code");
            node = restTemplate.exchange(apiBaseUrl + "/v1.0/oauth2/userAccessToken",
                    HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class).getBody();
        } catch (Exception e) {
            throw new UnauthorizedException("钉钉扫码登录失败：无法访问钉钉接口，请检查网络是否正常");
        }
        String token = node == null ? "" : node.path("accessToken").asText("");
        if (token.isBlank()) {
            throw new UnauthorizedException("钉钉扫码登录失败（授权码无效或已过期），请重新扫码");
        }
        return token;
    }

    /** userAccessToken -> unionId（需 Contact.User.Read 权限，否则这里会失败）。 */
    private String getUnionidByUserToken(String userAccessToken) {
        JsonNode node;
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.set("x-acs-dingtalk-access-token", userAccessToken);
            node = restTemplate.exchange(apiBaseUrl + "/v1.0/contact/users/me",
                    HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class).getBody();
        } catch (Exception e) {
            throw new UnauthorizedException("钉钉扫码登录失败：无法访问钉钉接口，请检查网络是否正常");
        }
        String unionid = node == null ? "" : node.path("unionId").asText("");
        if (unionid.isBlank()) {
            throw new UnauthorizedException("钉钉扫码登录失败：未取到用户标识，请确认应用已申请 Contact.User.Read 权限并获管理员授权");
        }
        return unionid;
    }

    /** unionId -> 企业内 userid（需 qyapi_get_member 权限；非本企业用户报 60121，登录终止）。 */
    private String getUseridByUnionid(String unionid) {
        JsonNode node;
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            node = restTemplate.exchange(baseUrl + "/topapi/user/getbyunionid?access_token=" + authService.getAppAccessToken(),
                    HttpMethod.POST, new HttpEntity<>(Map.of("unionid", unionid), headers), JsonNode.class).getBody();
        } catch (Exception e) {
            throw new UnauthorizedException("钉钉扫码登录失败：无法访问钉钉接口，请检查网络是否正常");
        }
        if (node == null || node.path("errcode").asInt(-1) != 0) {
            throw new UnauthorizedException("该钉钉账号不属于本企业或尚未绑定员工档案，请联系管理员");
        }
        String userid = node.path("result").path("userid").asText("");
        if (userid.isBlank()) throw new UnauthorizedException("该钉钉账号不属于本企业或尚未绑定员工档案，请联系管理员");
        return userid;
    }

    /** 演示模式解析 userid：code 为 "mock:<userid>"，或 code 本身就是已存在的员工 userid。 */
    private String resolveMockUserid(String code) {
        if (code != null && code.startsWith("mock:")) return code.substring("mock:".length());
        if (code != null && !code.isBlank()) return code;
        throw new UnauthorizedException("演示模式：请用 mock:<钉钉userid> 作为 code");
    }

    private String urlEncode(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }
}
