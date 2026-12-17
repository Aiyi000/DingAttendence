package com.attendance.service;

import com.attendance.model.Employee;
import com.attendance.mapper.EmployeeMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.util.*;

/**
 * 钉钉考勤组员接口同步服务。
 * 接口来源：https://open.dingtalk.com/document/development/attendance-group-member-operations
 * 页面标题：考勤人员分配：成员批量加入与精准管理（更新于 2026-09-23）
 *
 * 【重要说明】该页的 8 个接口只是“考勤组成员操作”，它们返回的是人员名单，
 * 不返回打卡记录。因此本服务用它们做人员同步；打卡记录另见
 * AttendanceRecordProvider（Mock 实现 + 真实接口占位方法）。
 * 调用前置：企业内部应用 access_token + 权限
 * qyapi_attendance_group_manage / qyapi_attendance_group_read。
 *
 * 配置：AppKey/AppSecret/考勤组/base-url/演示模式全部来自 application.properties
 * （dingtalk.*），改后需重启后端生效。
 */
@Service
public class DingTalkService {
    private final RestTemplate restTemplate;
    private final EmployeeMapper employeeMapper;
    private final ObjectMapper mapper = new ObjectMapper();

    @Value("${dingtalk.app-key:YOUR_APP_KEY}") private String appKey;
    @Value("${dingtalk.app-secret:YOUR_APP_SECRET}") private String appSecret;
    @Value("${dingtalk.group-id:YOUR_GROUP_ID}") private String groupId;
    @Value("${dingtalk.base-url:https://oapi.dingtalk.com}") private String baseUrl;
    @Value("${dingtalk.mock-mode:true}") private boolean mockMode;

    public DingTalkService(RestTemplate restTemplate, EmployeeMapper employeeMapper) {
        this.restTemplate = restTemplate; this.employeeMapper = employeeMapper;
    }

    /** 是否处于演示模式：mock-mode=true 或 AppKey 仍是占位值时，不调用真实钉钉接口。 */
    public boolean isMockMode() {
        return mockMode || isPlaceholderAppKey(appKey);
    }

    /** AppKey 仍是占位值/未填时算演示模式（只关开关、不填真实 AppKey 时仍走演示数据）。 */
    public static boolean isPlaceholderAppKey(String key) {
        return key == null || key.isBlank() || key.equals("YOUR_APP_KEY");
    }

    /** 前置步骤：GET /gettoken?appkey&appsecret，有效期 2 小时。 */
    public String getAccessToken() {
        String url = baseUrl + "/gettoken?appkey=" + appKey
                + "&appsecret=" + appSecret;
        JsonNode node;
        try {
            node = restTemplate.getForObject(url, JsonNode.class);
        } catch (Exception e) {
            // 不把异常原样外抛：RestTemplate 的异常 message 里可能含带密钥的请求 URL。
            throw new IllegalStateException("获取钉钉 access_token 失败：无法访问钉钉接口，"
                    + "请检查接口地址（base-url）与网络是否正常");
        }
        if (node == null || node.path("errcode").asInt(-1) != 0) {
            throw new IllegalStateException("获取钉钉 access_token 失败（errcode="
                    + (node == null ? -1 : node.path("errcode").asInt(-1)) + "）："
                    + (node == null ? "无响应" : node.path("errmsg").asText("")));
        }
        return node.path("access_token").asText();
    }

    private JsonNode post(String path, String token, Map<String, Object> body) {
        String url = baseUrl + path + "?access_token=" + token;
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<Map<String, Object>> req = new HttpEntity<>(body, headers);
        ResponseEntity<JsonNode> resp = restTemplate.exchange(url, HttpMethod.POST, req, JsonNode.class);
        return resp.getBody();
    }

    // 1. 批量新增参与考勤人员 POST /topapi/attendance/group/users/add
    public JsonNode addGroupUsers(String token, String groupId, List<String> userIds) {
        return post("/topapi/attendance/group/users/add", token, Map.of("group_id", groupId, "user_ids", userIds));
    }
    // 2. 获取用户考勤组 POST /topapi/attendance/getusergroup
    public JsonNode getUserGroup(String token, String userid) {
        return post("/topapi/attendance/getusergroup", token, Map.of("userid", userid));
    }
    // 3. 获取参与考勤人员的 userid POST /topapi/attendance/group/memberusers/list
    public JsonNode listGroupMemberUserIds(String token, String groupId) {
        return post("/topapi/attendance/group/memberusers/list", token, Map.of("group_id", groupId));
    }
    // 4. 获取参与考勤人员（详情） POST /topapi/attendance/group/member/list
    public JsonNode listGroupMembers(String token, String groupId) {
        return post("/topapi/attendance/group/member/list", token, Map.of("group_id", groupId));
    }
    // 5. 查询参与考勤人员列表（分页） POST /topapi/attendance/group/users/query
    public JsonNode queryGroupUsers(String token, String groupId, int offset, int size) {
        return post("/topapi/attendance/group/users/query", token,
                Map.of("group_id", groupId, "offset", offset, "size", size));
    }
    // 6. 校验用户是否在当前考勤组 POST /topapi/attendance/group/member/listbyids
    public JsonNode listGroupMembersByIds(String token, String groupId, List<String> userIds) {
        return post("/topapi/attendance/group/member/listbyids", token, Map.of("group_id", groupId, "user_ids", userIds));
    }
    // 7. 更新参与考勤人员 POST /topapi/attendance/group/member/update
    public JsonNode updateGroupMembers(String token, String groupId, List<String> userIds, List<String> deptIds) {
        Map<String, Object> body = new HashMap<>();
        body.put("group_id", groupId);
        if (userIds != null) body.put("user_ids", userIds);
        if (deptIds != null) body.put("dept_ids", deptIds);
        return post("/topapi/attendance/group/member/update", token, body);
    }
    // 8. 批量删除参与考勤人员 POST /topapi/attendance/group/users/remove
    public JsonNode removeGroupUsers(String token, String groupId, List<String> userIds) {
        return post("/topapi/attendance/group/users/remove", token, Map.of("group_id", groupId, "user_ids", userIds));
    }

    /**
     * 同步考勤组成员到本地 employees 表。
     * mock 模式（默认）下使用内置示例人员，不调用钉钉接口；
     * 真实模式下先取 token，再调接口 4（成员详情）逐条入库。
     */
    public List<Employee> syncEmployees(String gid) {
        String targetGroup = (gid == null || gid.isBlank()) ? groupId : gid;
        if (isMockMode()) {
            return syncMockEmployees(targetGroup);
        }
        String token = getAccessToken();
        JsonNode result = listGroupMembers(token, targetGroup);
        List<Employee> saved = new ArrayList<>();
        JsonNode members = result.path("result");
        if (members.isArray()) {
            for (JsonNode m : members) {
                String userid = m.path("userid").asText("");
                if (userid.isBlank()) continue;
                Employee e = employeeMapper.findByUserid(userid).orElseGet(() -> new Employee());
                e.setUserid(userid);
                e.setName(m.path("name").asText(userid));
                e.setDeptName(m.path("dept_name").asText(""));
                // 只给新员工/未分组员工设考勤组，不覆盖本地自定义分组
                if (e.getGroupId() == null || e.getGroupId().isBlank()) e.setGroupId(targetGroup);
                if (e.getHireDate() == null) e.setHireDate(LocalDate.now().minusYears(2));
                if (e.getSortOrder() == null) e.setSortOrder(employeeMapper.findMaxSortOrderByDeptName(e.getDeptName()) + 1);
                Db.save(employeeMapper, e); saved.add(e);
            }
        }
        return saved;
    }

    /** 演示数据：8 名示例员工，分属技术部 / 人事部 / 财务部。 */
    public List<Employee> syncMockEmployees(String gid) {
        String[][] demo = {
            {"zhangsan", "张三", "技术部", "2019-03-01"},
            {"lisi", "李四", "技术部", "2021-06-15"},
            {"wangwu", "王五", "技术部", "2023-01-10"},
            {"zhaoliu", "赵六", "人事部", "2015-08-20"},
            {"sunqi", "孙七", "人事部", "2022-04-01"},
            {"zhouba", "周八", "财务部", "2012-11-05"},
            {"wujiu", "吴九", "财务部", "2020-09-01"},
            {"zhengshi", "郑十", "技术部", "2024-07-01"},
        };
        List<Employee> saved = new ArrayList<>();
        for (String[] d : demo) {
            Employee e = employeeMapper.findByUserid(d[0]).orElseGet(() -> new Employee());
            e.setUserid(d[0]); e.setName(d[1]); e.setDeptName(d[2]);
            // 只给新员工/未分组员工设考勤组，不覆盖本地自定义分组
            if (e.getGroupId() == null || e.getGroupId().isBlank()) e.setGroupId(gid);
            e.setHireDate(LocalDate.parse(d[3]));
            if (e.getSortOrder() == null) e.setSortOrder(employeeMapper.findMaxSortOrderByDeptName(e.getDeptName()) + 1);
            Db.save(employeeMapper, e); saved.add(e);
        }
        return saved;
    }
}
