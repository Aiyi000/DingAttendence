package com.attendance.service;

import cn.dev33.satoken.stp.StpUtil;
import com.attendance.mapper.EmployeeMapper;
import com.attendance.mapper.UserMapper;
import com.attendance.model.Employee;
import com.attendance.model.Role;
import com.attendance.model.User;
import com.attendance.security.UnauthorizedException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.Map;
import java.util.UUID;

/**
 * 钉钉免登登录（小程序 / H5 微应用内）。
 *
 * 流程（钉钉官方 SSO 链路，企业内部应用）：
 *   1. 前端调 dd.getAuthCode 拿 code（5 分钟有效、一次性使用）；
 *   2. 后端用应用凭证换 access_token（新版 POST /v1.0/oauth2/accessToken，有效期 7200 秒，后端缓存约 7000 秒）；
 *   3. 用 token 调 POST /topapi/v2/user/getuserinfo 换 userid + unionid；
 *   4. 按 Employee.userid（钉钉 userid）匹配员工，再按 User.employeeId 找登录账号，
 *      签发 Sa-Token 会话（与账号密码登录同一套 token 机制，前端继续用 satoken 请求头）。
 *   5. 首次登录成功时把 unionid 写回员工档案（跨端锚点：OAuth2 扫码登录拿到的也是 unionId，
 *      两条链路靠 unionid 对上同一个人）。
 *
 * 注意：
 * - code 只在后端使用，绝不把 AppSecret / access_token 返回前端；
 * - code 与本企业应用绑定：用本应用 token 换取时，非本组织用户的 code 会失败，
 *   因此组织归属由钉钉侧保证，这里不再另行校验 corpId；
 * - 不要用 /sns/getuserinfo_bycode，那是开放应用/扫码场景的接口，不是企业内部应用免登链路。
 *
 * 演示模式（mock-mode=true 或 AppKey 仍是占位值）下不调用真实钉钉接口：
 * code 为 "mock:<钉钉userid>"（或传 mockUserid 参数）时直接按该 userid 走第 4 步，
 * 演示数据里 techmgr->zhangsan、hrmgr->zhaoliu、finmgr->zhouba、hr->sunqi 已关联，
 * 因此 mock:zhangsan 可以完整走通登录 -> 提交请假全流程。
 */
@Service
public class DingTalkAuthService {
    private final RestTemplate restTemplate;
    private final EmployeeMapper employeeMapper;
    private final UserMapper userMapper;
    private final DingTalkService dingTalkService;
    private final ObjectMapper mapper = new ObjectMapper();

    @Value("${dingtalk.api-base-url:https://api.dingtalk.com}") private String apiBaseUrl;
    @Value("${dingtalk.base-url:https://oapi.dingtalk.com}") private String baseUrl;
    @Value("${dingtalk.app-key:YOUR_APP_KEY}") private String appKey;
    @Value("${dingtalk.app-secret:YOUR_APP_SECRET}") private String appSecret;

    /** 应用 access_token 缓存（有效期 7200 秒，7000 秒时刷新，避免每个请求都重新取）。 */
    private volatile String cachedToken;
    private volatile long cachedTokenExpireAt = 0;

    DingTalkAuthService(RestTemplate restTemplate, EmployeeMapper employeeMapper,
                        UserMapper userMapper, DingTalkService dingTalkService) {
        this.restTemplate = restTemplate; this.employeeMapper = employeeMapper;
        this.userMapper = userMapper; this.dingTalkService = dingTalkService;
    }

    /** 新版取应用 token：POST /v1.0/oauth2/accessToken（旧版 GET /gettoken 已标注为遗留接口）。 */
    public synchronized String getAppAccessToken() {
        long now = System.currentTimeMillis();
        if (cachedToken != null && now < cachedTokenExpireAt) return cachedToken;
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        Map<String, String> body = Map.of("appKey", appKey, "appSecret", appSecret);
        JsonNode node;
        try {
            node = restTemplate.exchange(apiBaseUrl + "/v1.0/oauth2/accessToken",
                    HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class).getBody();
        } catch (Exception e) {
            // 不把异常原样外抛：RestTemplate 的异常 message 里可能含带密钥的请求体。
            throw new IllegalStateException("获取钉钉 access_token 失败：无法访问钉钉接口，"
                    + "请检查接口地址与网络是否正常");
        }
        if (node == null || node.path("accessToken").asText("").isBlank()) {
            throw new IllegalStateException("获取钉钉 access_token 失败："
                    + (node == null ? "无响应" : node.toString()));
        }
        cachedToken = node.path("accessToken").asText();
        // 接口返回 expireIn（秒）；留 200 秒余量刷新。
        long expireIn = node.path("expireIn").asLong(7200);
        cachedTokenExpireAt = now + Math.max(60, expireIn - 200) * 1000;
        return cachedToken;
    }

    /** 免登 code 换身份：POST /topapi/v2/user/getuserinfo，只返回 userid + unionid + 姓名。 */
    public DingTalkIdentity getIdentityByCode(String code) {
        String token = getAppAccessToken();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        JsonNode node;
        try {
            node = restTemplate.exchange(baseUrl + "/topapi/v2/user/getuserinfo?access_token=" + token,
                    HttpMethod.POST, new HttpEntity<>(Map.of("code", code), headers), JsonNode.class).getBody();
        } catch (Exception e) {
            throw new IllegalStateException("钉钉免登校验失败：无法访问钉钉接口，请检查网络是否正常");
        }
        if (node == null || node.path("errcode").asInt(-1) != 0) {
            // code 过期（5 分钟）或已被使用过都会走到这里：前端应重新调 dd.getAuthCode 取新码，不要重试旧码。
            throw new UnauthorizedException("钉钉免登校验失败（"
                    + (node == null ? "无响应" : node.path("errmsg").asText("授权码无效或已过期"))
                    + "），请重新打开小程序");
        }
        JsonNode result = node.path("result");
        String userid = result.path("userid").asText("");
        if (userid.isBlank()) throw new UnauthorizedException("钉钉免登校验失败：未取到用户标识");
        return new DingTalkIdentity(userid, result.path("unionid").asText(null),
                result.path("name").asText(null));
    }

    /**
     * 按钉钉 userid 查 unionid：POST /topapi/v2/user/get（需 qyapi_get_member 权限）。
     * 用途：审批钩子给审批人建待办时，员工档案里还没有 unionid 就现查现补。
     * 演示模式下直接返回 "mock-union-" + userid，不调用真实接口。
     */
    public String getUnionidByUserid(String userid) {
        if (userid == null || userid.isBlank()) return null;
        if (dingTalkService.isMockMode()) return "mock-union-" + userid;
        String token = getAppAccessToken();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        JsonNode node;
        try {
            node = restTemplate.exchange(baseUrl + "/topapi/v2/user/get?access_token=" + token,
                    HttpMethod.POST, new HttpEntity<>(Map.of("userid", userid), headers), JsonNode.class).getBody();
        } catch (Exception e) {
            throw new IllegalStateException("查询钉钉用户信息失败：无法访问钉钉接口，请检查网络是否正常");
        }
        if (node == null || node.path("errcode").asInt(-1) != 0) return null;
        String unionid = node.path("result").path("unionid").asText("");
        return unionid.isBlank() ? null : unionid;
    }

    /** 免登登录：code -> 员工 -> 登录账号 -> Sa-Token 会话（返回体与账号密码登录一致：{token, user}）。 */
    public Map<String, Object> loginByCode(String code, String mockUserid) {
        String userid;
        String unionid = null;
        if (dingTalkService.isMockMode()) {
            userid = resolveMockUserid(code, mockUserid);
            unionid = "mock-union-" + userid;
        } else {
            if (code == null || code.isBlank()) throw new UnauthorizedException("缺少钉钉授权码");
            DingTalkIdentity identity = getIdentityByCode(code);
            userid = identity.userid();
            unionid = identity.unionid();
        }
        Employee employee = employeeMapper.findByUserid(userid)
                .orElseThrow(() -> new UnauthorizedException("该钉钉账号尚未绑定员工档案，请联系管理员"));
        return loginByUserid(employee, unionid);
    }

    /**
     * 钉钉身份 -> 本系统登录（免登与 OAuth2 扫码共用）：员工档案 -> 关联账号 -> Sa-Token 会话。
     * unionid 为空时不回填；非本企业用户在上游换 userid 时就已被拒绝（getbyunionid 报 60121），
     * 走到这里还没有员工档案的同样拒绝（尚未绑定员工档案）。
     * 返回体与账号密码登录一致：{token, user}。
     */
    public Map<String, Object> loginByUserid(String userid, String unionid) {
        Employee employee = employeeMapper.findByUserid(userid)
                .orElseThrow(() -> new UnauthorizedException("该钉钉账号尚未绑定员工档案，请联系管理员"));
        return loginByUserid(employee, unionid);
    }

    private Map<String, Object> loginByUserid(Employee employee, String unionid) {
        if (unionid != null && (employee.getDingtalkUnionid() == null || employee.getDingtalkUnionid().isBlank())) {
            employee.setDingtalkUnionid(unionid);
            Db.save(employeeMapper, employee);
        }
        User user = userMapper.findByEmployeeId(employee.getId())
                .orElseGet(() -> createEmployeeAccount(employee));
        if (!user.isEnabled()) throw new UnauthorizedException("该账号已被停用");
        StpUtil.login(user.getId());
        return Map.of("token", StpUtil.getTokenValue(), "user", AuthService.publicUser(user));
    }

    /**
     * 钉钉免登/扫码首次登录自动建号：员工档案存在但还没关联账号时，
     * 自动建一个普通员工（EMPLOYEE）账号并关联档案，全员开箱可用，管理员零操作。
     * 用户名优先用钉钉 userid（已被占用时加员工 id 后缀）；密码为随机值，
     * 不支持账号密码登录（需要时管理员在账号管理页重置）。被停用的账号不会走到这里
     *（findByEmployeeId 能找到停用账号，随后按停用拒绝），不会借自动建号绕过停用。
     */
    private User createEmployeeAccount(Employee employee) {
        String username = employee.getUserid();
        if (username == null || username.isBlank()
                || userMapper.findByUsername(username).isPresent()) {
            username = "emp-" + employee.getId();
        }
        PasswordEncoder encoder = new BCryptPasswordEncoder();
        User user = new User(username, encoder.encode(UUID.randomUUID().toString()),
                employee.getName(), Role.EMPLOYEE, employee.getDeptName());
        user.setEmployeeId(employee.getId());
        user.setEnabled(true);
        Db.save(userMapper, user);
        return user;
    }

    /**
     * 演示模式解析 userid：优先 mockUserid 参数；其次 code 为 "mock:&lt;userid&gt;"；
     * 再其次 code 本身就是一个已存在的员工 userid（方便 H5 调试时直接传 userid）。
     */
    private String resolveMockUserid(String code, String mockUserid) {
        if (mockUserid != null && !mockUserid.isBlank()) return mockUserid;
        if (code != null && code.startsWith("mock:")) return code.substring("mock:".length());
        if (code != null && !code.isBlank() && employeeMapper.findByUserid(code).isPresent()) return code;
        throw new UnauthorizedException("演示模式：请用 mock:<钉钉userid> 作为 code，或传 mockUserid 参数");
    }

    /** 免登换到的钉钉身份（只含 getuserinfo 返回的字段，不含手机号/部门，需另调 user/get）。 */
    public record DingTalkIdentity(String userid, String unionid, String name) {}
}
