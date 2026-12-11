package com.attendance.service;

import com.attendance.mapper.DingTalkTodoMapper;
import com.attendance.mapper.DingTalkMessageLogMapper;
import com.attendance.model.DingTalkMessageLog;
import com.attendance.model.DingTalkTodo;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 钉钉通知服务：待办（主）+ 工作通知（辅）。
 *
 * 审批场景必须用“待办 + 工作通知”组合，不能只发工作通知：
 * 钉钉官方明确定性，工作通知“适用于通知类消息，不包括审批任务；
 * 需要发送任务类通知提醒（如审批任务）时，请改用创建待办 API”。
 *
 * - 待办：POST /v1.0/todo/users/{unionId}/tasks，执行人=审批人（unionId），
 *   detailUrl 指回审批页（自 2024-02-01 起必填），sourceId 用审批单号保证唯一，
 *   notifyConfigs.dingNotify=1 再推 DING 提醒。审批人在页内操作后，后端调
 *   UpdateTodoTaskExecutorStatus 把钉钉待办置为已完成（自闭环场景下待办不能
 *   在钉钉列表直接点完成）。
 * - 工作通知：POST /topapi/message/corpconversation/asyncsend_v2 发 OA 消息，
 *   审批完成后通知申请人结果（status_bar 显示“已通过/已驳回”）。
 *
 * 跳转格式：小程序方案下 message_url / detailUrl 填 eapp://pages/approval/detail?id=xxx
 * （发消息方须是小程序本身，且小程序已发布生产版）；H5 方案下填 H5 审批页的公网 HTTPS 地址。
 *
 * 演示模式（mock-mode=true 或 AppKey 仍是占位值）下不调用真实钉钉接口：
 * 调用只写 dingtalk_message_log（便于排查“为什么没收到”），并返回模拟的 taskId。
 */
@Service
public class DingTalkNotifyService {
    private final RestTemplate restTemplate;
    private final DingTalkService dingTalkService;
    private final DingTalkAuthService authService;
    private final DingTalkTodoMapper todoMapper;
    private final DingTalkMessageLogMapper logMapper;
    private final ObjectMapper mapper = new ObjectMapper();

    @Value("${dingtalk.api-base-url:https://api.dingtalk.com}") private String apiBaseUrl;
    @Value("${dingtalk.base-url:https://oapi.dingtalk.com}") private String baseUrl;
    @Value("${dingtalk.agent-id:}") private String agentId;
    @Value("${dingtalk.notify-enabled:true}") private boolean notifyEnabled;

    DingTalkNotifyService(RestTemplate restTemplate, DingTalkService dingTalkService,
                          DingTalkAuthService authService, DingTalkTodoMapper todoMapper,
                          DingTalkMessageLogMapper logMapper) {
        this.restTemplate = restTemplate; this.dingTalkService = dingTalkService;
        this.authService = authService; this.todoMapper = todoMapper; this.logMapper = logMapper;
    }

    /** 小程序审批详情页链接：eapp://pages/detail/index?id=xxx（发自小程序的消息才能用 eapp:// 直达）。 */
    public String approvalMiniappUrl(Long approvalId) {
        return "eapp://pages/detail/index?id=" + approvalId;
    }

    /**
     * 提交 / 流转到新环节后，给当前环节的审批人创建待办。
     *
     * @param approvalId 审批单 id
     * @param stepKey 环节编码（流程节点 code）：sourceId 用 "approval-" + id + "-" + stepKey，
     *                同一申请单在不同环节各有一条待办；重复创建会报 task existed，因此先按 sourceId 查本地映射
     * @param executorUnionIds 审批人的 unionId 列表（待办接口的执行人参数必须用 unionId，不用 userid；
     *                         会签时多个执行人共用一条待办，环节完成时整条置完成）
     * @param creatorUnionId 申请人的 unionId
     * @param subject 待办标题，如“请假审批：张三 12-11 至 12-12”
     * @param description 待办描述
     * @param dueTimeMillis 截止时间毫秒时间戳（可空）
     * @return 钉钉侧 taskId（演示模式返回 "mock-task-" + approvalId + "-" + stepKey）
     */
    public String createApprovalTodo(Long approvalId, String stepKey, List<String> executorUnionIds,
                                     String creatorUnionId, String subject, String description, Long dueTimeMillis) {
        if (!notifyEnabled) return null;
        if (executorUnionIds == null || executorUnionIds.isEmpty()) return null;
        String sourceId = "approval-" + approvalId + "-" + stepKey;
        DingTalkTodo existing = todoMapper.findBySourceId(sourceId);
        if (existing != null && existing.getTaskId() != null) return existing.getTaskId();
        String detailUrl = approvalMiniappUrl(approvalId);
        if (dingTalkService.isMockMode()) {
            String taskId = "mock-task-" + approvalId + "-" + stepKey;
            saveTodo(approvalId, sourceId, taskId, executorUnionIds.get(0), "TODO", dueTimeMillis);
            log("TODO", String.join(",", executorUnionIds), subject, "MOCK", taskId, null);
            return taskId;
        }
        Map<String, Object> body = new HashMap<>();
        body.put("sourceId", sourceId);
        body.put("subject", subject);
        body.put("creatorId", creatorUnionId);
        body.put("description", description == null ? "" : description);
        if (dueTimeMillis != null) body.put("dueTime", dueTimeMillis);
        body.put("executorIds", executorUnionIds);
        body.put("participantIds", List.of(creatorUnionId));
        body.put("detailUrl", Map.of("appUrl", detailUrl, "pcUrl", detailUrl));
        body.put("isOnlyShowExecutor", true);
        body.put("notifyConfigs", Map.of("dingNotify", "1"));
        JsonNode node = postTodoApi("/v1.0/todo/users/" + executorUnionIds.get(0) + "/tasks?operatorId=" + creatorUnionId, body);
        String taskId = node.path("id").asText(null);
        if (taskId == null || taskId.isBlank()) {
            log("TODO", String.join(",", executorUnionIds), subject, "FAILED", null, node.toString());
            throw new IllegalStateException("创建钉钉待办失败：" + node.toString());
        }
        saveTodo(approvalId, sourceId, taskId, executorUnionIds.get(0), "TODO", dueTimeMillis);
        log("TODO", String.join(",", executorUnionIds), subject, "OK", taskId, null);
        return taskId;
    }

    /** 环节完成后把该环节的待办置为已完成（钉钉侧状态与自家审批单状态同步）。已完成过的直接跳过。 */
    public void completeApprovalTodo(Long approvalId, String stepKey) {
        if (!notifyEnabled) return;
        DingTalkTodo todo = todoMapper.findBySourceId("approval-" + approvalId + "-" + stepKey);
        if (todo == null || todo.getTaskId() == null || "DONE".equals(todo.getStatus())) return;
        if (dingTalkService.isMockMode()) {
            todo.setStatus("DONE");
            Db.save(todoMapper, todo);
            log("TODO_DONE", todo.getExecutorUnionid(), "审批单 " + approvalId + " 环节 " + stepKey + " 待办置完成", "MOCK", todo.getTaskId(), null);
            return;
        }
        // 官方接口“更新钉钉待办执行者状态”（UpdateTodoTaskExecutorStatus，2026-12-10 已对官方文档核实）：
        // PUT /v1.0/todo/users/{unionId}/tasks/{taskId}/executorStatus，
        // body { executorStatusList: [{ id: 执行者 unionId, isDone: true }] }，成功返回 {"result": true}。
        // 注意：不是 POST，也不是 {"executorStatus": "done"}；之前写错的版本在真实联调时会失败。
        Map<String, Object> body = Map.of("executorStatusList",
                List.of(Map.of("id", todo.getExecutorUnionid(), "isDone", true)));
        JsonNode node = putTodoApi("/v1.0/todo/users/" + todo.getExecutorUnionid() + "/tasks/" + todo.getTaskId() + "/executorStatus", body);
        if (!node.path("result").asBoolean(false)) {
            log("TODO_DONE", todo.getExecutorUnionid(), "审批单 " + approvalId + " 环节 " + stepKey + " 待办置完成", "FAILED", todo.getTaskId(), node.toString());
            throw new IllegalStateException("钉钉待办置完成失败：" + node.toString());
        }
        todo.setStatus("DONE");
        Db.save(todoMapper, todo);
        log("TODO_DONE", todo.getExecutorUnionid(), "审批单 " + approvalId + " 环节 " + stepKey + " 待办置完成", "OK", todo.getTaskId(), null);
    }

    /** 申请人撤销申请：把该申请单名下所有未完成的待办置完成（不再需要任何人审批）。 */
    public void completeAllTodos(Long approvalId) {
        if (!notifyEnabled) return;
        for (DingTalkTodo todo : todoMapper.findByApprovalId(approvalId)) {
            if ("DONE".equals(todo.getStatus()) || todo.getTaskId() == null) continue;
            if (dingTalkService.isMockMode()) {
                todo.setStatus("DONE");
                Db.save(todoMapper, todo);
                continue;
            }
            Map<String, Object> body = Map.of("executorStatusList",
                    List.of(Map.of("id", todo.getExecutorUnionid(), "isDone", true)));
            JsonNode node = putTodoApi("/v1.0/todo/users/" + todo.getExecutorUnionid() + "/tasks/" + todo.getTaskId() + "/executorStatus", body);
            if (!node.path("result").asBoolean(false)) {
                log("TODO_DONE", todo.getExecutorUnionid(), "审批单 " + approvalId + " 撤销，待办置完成", "FAILED", todo.getTaskId(), node.toString());
                continue;
            }
            todo.setStatus("DONE");
            Db.save(todoMapper, todo);
        }
        log("TODO_DONE", "", "审批单 " + approvalId + " 撤销，名下待办全部置完成",
                dingTalkService.isMockMode() ? "MOCK" : "OK", null, null);
    }

    /**
     * 给申请人发 OA 工作通知（审批结果）。
     *
     * @param userId 接收人的钉钉 userid（工作通知用 userid，不用 unionId）
     * @param approvalId 审批单 id（拼跳转链接用）
     * @param title 正文标题，如“你的请假申请已通过”
     * @param form 键值对，最多显示 6 条，如 申请人/类型/时间
     * @param statusValue 状态栏文字，如“已通过”/“已驳回”
     */
    public void sendApprovalResult(Long approvalId, String userId, String title,
                                   List<Map<String, String>> form, String statusValue) {
        if (!notifyEnabled) return;
        String messageUrl = approvalMiniappUrl(approvalId);
        if (dingTalkService.isMockMode()) {
            log("OA", userId, title, "MOCK", null, messageUrl);
            return;
        }
        Map<String, Object> oa = new HashMap<>();
        oa.put("message_url", messageUrl);
        oa.put("head", Map.of("bgcolor", "FF0F766E", "text", "考勤审批"));
        Map<String, Object> body = new HashMap<>();
        body.put("title", title);
        if (form != null && !form.isEmpty()) body.put("form", form);
        oa.put("body", body);
        if (statusValue != null) {
            oa.put("status_bar", Map.of("status_value", statusValue, "status_bg", "0xFF0F766E"));
        }
        Map<String, Object> msg = Map.of(
                "agent_id", Long.parseLong(agentId),
                "userid_list", userId,
                "msg", Map.of("msgtype", "oa", "oa", oa));
        JsonNode node = postTopapi("/topapi/message/corpconversation/asyncsend_v2", msg);
        if (node.path("errcode").asInt(-1) != 0) {
            log("OA", userId, title, "FAILED", null, node.toString());
            throw new IllegalStateException("发送钉钉工作通知失败：" + node.toString());
        }
        log("OA", userId, title, "OK", String.valueOf(node.path("task_id").asLong(0)), null);
    }

    /** 新版待办接口：api.dingtalk.com/v1.0/...，token 放请求头 x-acs-dingtalk-access-token。 */
    private JsonNode postTodoApi(String path, Map<String, Object> body) {
        return todoApi(HttpMethod.POST, path, body);
    }

    /** 同上，PUT 方法（更新待办执行者状态用）。 */
    private JsonNode putTodoApi(String path, Map<String, Object> body) {
        return todoApi(HttpMethod.PUT, path, body);
    }

    private JsonNode todoApi(HttpMethod method, String path, Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("x-acs-dingtalk-access-token", authService.getAppAccessToken());
        try {
            return restTemplate.exchange(apiBaseUrl + path, method,
                    new HttpEntity<>(body, headers), JsonNode.class).getBody();
        } catch (Exception e) {
            throw new IllegalStateException("调用钉钉待办接口失败：无法访问钉钉接口，请检查网络是否正常");
        }
    }

    /** 旧版 topapi 接口：oapi.dingtalk.com/...，token 放查询参数 access_token。 */
    private JsonNode postTopapi(String path, Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        try {
            return restTemplate.exchange(baseUrl + path + "?access_token=" + authService.getAppAccessToken(),
                    HttpMethod.POST, new HttpEntity<>(body, headers), JsonNode.class).getBody();
        } catch (Exception e) {
            throw new IllegalStateException("调用钉钉工作通知接口失败：无法访问钉钉接口，请检查网络是否正常");
        }
    }

    private void saveTodo(Long approvalId, String sourceId, String taskId, String executorUnionId,
                          String status, Long dueTimeMillis) {
        DingTalkTodo todo = new DingTalkTodo();
        todo.setApprovalId(approvalId);
        todo.setSourceId(sourceId);
        todo.setTaskId(taskId);
        todo.setExecutorUnionid(executorUnionId);
        todo.setStatus(status);
        if (dueTimeMillis != null) {
            todo.setDueTime(LocalDateTime.ofInstant(
                    java.time.Instant.ofEpochMilli(dueTimeMillis), java.time.ZoneId.systemDefault()));
        }
        Db.save(todoMapper, todo);
    }

    private void log(String type, String receiver, String title, String status, String taskId, String detail) {
        DingTalkMessageLog record = new DingTalkMessageLog();
        record.setType(type);
        record.setReceiver(receiver);
        record.setTitle(title);
        record.setStatus(status);
        record.setTaskId(taskId);
        record.setDetail(detail);
        logMapper.insert(record);
    }
}
