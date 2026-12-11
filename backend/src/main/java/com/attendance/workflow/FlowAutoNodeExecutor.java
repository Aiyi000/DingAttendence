package com.attendance.workflow;

import cn.hutool.core.util.StrUtil;
import com.attendance.log.OperationLogService;
import com.attendance.mapper.ApprovalMapper;
import com.attendance.mapper.EmployeeMapper;
import com.attendance.mapper.FlowDataRecordMapper;
import com.attendance.mapper.UserMapper;
import com.attendance.model.Approval;
import com.attendance.model.Employee;
import com.attendance.model.FlowDataRecord;
import com.attendance.model.User;
import com.attendance.service.ApprovalService;
import com.attendance.service.Jsons;
import com.attendance.service.NotificationService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.entity.Instance;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
* 自动节点执行器：审批流里不需要人工办理的节点由本服务在任务到达时执行。
*
* 节点 → 执行动作：
* - MESSAGE（消息通知）：按接收人配置发站内通知 + 操作日志。
* - EMAIL（发送邮件）：未配置发件服务，记录一条“应发送邮件”操作日志并在站内通知收件人；
* 邮件配置接入后由本类对接真实发件。
* - CARD（卡片节点）：按卡片分组（部门或全部）发站内通知 + 操作日志；更新卡片为新的通知。
* - DATA（数据节点）：新增/更新/获取单条/获取多条/删除数据记录（FlowDataRecord），
* 获取到的记录可写入流程变量供后续节点使用；更新数据还能写回流程变量。
* - SCRIPT（脚本节点）：用 FlowScriptEvaluator（安全子集解释器）执行脚本，
* output 写入的变量合并进流程实例变量，供后续节点（条件、流程变量审批人）使用。
* - SUBFLOW（子流程）：按字段映射新建子申请单；autoSubmit=true 时立即提交子流程，
* waitForChild=true 时父任务挂起，等子流程办结（AttendanceFlowListener 恢复）后再继续。
* - CONNECTOR（连接器）：未接入任何第三方连接器，记录调用日志后跳过。
*
* 执行后返回 "EXECUTED"（父任务可继续）或 "WAITING"（子流程等待，父任务挂起）。
*/
@Service
public class FlowAutoNodeExecutor {
private final FlowDefinitionService flowService;
private final NotificationService notificationService;
private final OperationLogService logService;
private final FlowDataRecordMapper dataRecordMapper;
private final UserMapper userMapper;
private final ApprovalMapper approvalMapper;
private final EmployeeMapper employeeMapper;
private final ObjectProvider<ApprovalService> approvalServiceProvider;

public FlowAutoNodeExecutor(FlowDefinitionService flowService, NotificationService notificationService,
OperationLogService logService, FlowDataRecordMapper dataRecordMapper,
UserMapper userMapper, ApprovalMapper approvalMapper,
EmployeeMapper employeeMapper,
ObjectProvider<ApprovalService> approvalServiceProvider) {
this.flowService = flowService;
this.notificationService = notificationService;
this.logService = logService;
this.dataRecordMapper = dataRecordMapper;
this.userMapper = userMapper;
this.approvalMapper = approvalMapper;
this.employeeMapper = employeeMapper;
this.approvalServiceProvider = approvalServiceProvider;
}

/** 执行自动节点。taskId 是当前任务 id（子流程等待时用于恢复）。 */
public String execute(Approval approval, FlowStepDto step, Long taskId) {
if (approval == null || step == null) return "EXECUTED";
return switch (step.getKind()) {
case "MESSAGE" -> executeMessage(approval, step);
case "EMAIL" -> executeEmail(approval, step);
case "CARD" -> executeCard(approval, step);
case "DATA" -> executeData(approval, step);
case "SCRIPT" -> executeScript(approval, step);
case "SUBFLOW" -> executeSubflow(approval, step, taskId);
case "CONNECTOR" -> executeConnector(approval, step);
default -> "EXECUTED";
};
}

/** 父任务是否在等某个子流程办结（autoAdvance 遇到时要跳过该任务）。 */
public boolean isWaitingSubflow(Long parentInstanceId, Long taskId) {
if (parentInstanceId == null || taskId == null) return false;
List<FlowDataRecord> recs = dataRecordMapper.selectList(new LambdaQueryWrapper<FlowDataRecord>()
.eq(FlowDataRecord::getInstanceId, parentInstanceId)
.likeRight(FlowDataRecord::getRecordKey, "subflow-wait:"));
for (FlowDataRecord r: recs) {
try {
Map<String, Object> data = Jsons.read(r.getDataJson(),
new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
});
Object pt = data == null? null: data.get("parentTaskId");
if (pt!= null && String.valueOf(pt).equals(String.valueOf(taskId))) return true;
} catch (Exception ignored) {
}
}
return false;
}

// ================= 消息 / 邮件 / 卡片 =================

private String executeMessage(Approval approval, FlowStepDto step) {
FlowMessageDto m = step.getMessage();
if (m == null) return "EXECUTED";
List<Long> recipients = resolveRecipients(approval, m.getRecipientsType(), m.getUserIds(), m.getRole());
String content = resolvePlaceholders(m.getContent(), approval, step);
String title = "流程消息：" + approval.getApplicantName() + " " + typeName(approval.getType());
notificationService.notifyUsers(recipients, "FLOW_MESSAGE", title, content, approval.getId());
logService.log("系统", "消息节点", "APPROVAL", String.valueOf(approval.getId()),
"消息节点「" + step.getName() + "」发送给 " + recipients.size() + " 人：" + content,
approval.getDeptName());
return "EXECUTED";
}

private String executeEmail(Approval approval, FlowStepDto step) {
FlowEmailDto e = step.getEmail();
if (e == null) return "EXECUTED";
List<Long> recipients = resolveRecipients(approval, e.getRecipientsType(), e.getUserIds(), e.getRole());
String subject = StrUtil.isBlank(e.getSubject())? "流程邮件通知": resolvePlaceholders(e.getSubject(), approval, step);
String content = resolvePlaceholders(e.getContent(), approval, step);
List<User> users = usersByIds(recipients);
String to = users.stream().map(User::getUsername).toList().toString();
// 未配置发件服务：只记日志并在站内通知收件人，不发真实邮件
logService.log("系统", "邮件节点", "APPROVAL", String.valueOf(approval.getId()),
"邮件节点「" + step.getName() + "」应发邮件至 " + to + "，主题《" + subject + "》：" + content
+ "（未配置发件服务，仅记录，未真实发送）", approval.getDeptName());
notificationService.notifyUsers(recipients, "FLOW_MESSAGE",
"" + subject, content + "（邮件服务未配置，已记录）", approval.getId());
return "EXECUTED";
}

private String executeCard(Approval approval, FlowStepDto step) {
FlowCardDto c = step.getCard();
if (c == null) return "EXECUTED";
List<Long> recipients;
String group = c.getGroup();
if (StrUtil.isBlank(group) || "ALL".equals(group)) {
recipients = userMapper.selectList(new LambdaQueryWrapper<User>().eq(User::isEnabled, true))
.stream().map(User::getId).toList();
} else {
recipients = userMapper.selectList(new LambdaQueryWrapper<User>()
.eq(User::getDepartment, group).eq(User::isEnabled, true))
.stream().map(User::getId).toList();
}
String title = StrUtil.isBlank(c.getTitle())? "流程卡片": resolvePlaceholders(c.getTitle(), approval, step);
String content = resolvePlaceholders(c.getContent(), approval, step);
notificationService.notifyUsers(recipients, "CARD", title, content, approval.getId());
if ("UPDATE".equals(c.getAction())) {
logService.log("系统", "卡片节点", "APPROVAL", String.valueOf(approval.getId()),
"卡片节点「" + step.getName() + "」更新卡片《" + title + "》", approval.getDeptName());
} else {
logService.log("系统", "卡片节点", "APPROVAL", String.valueOf(approval.getId()),
"卡片节点「" + step.getName() + "」发送卡片《" + title + "》给 "
+ (StrUtil.isBlank(group)? "全部用户": group), approval.getDeptName());
}
return "EXECUTED";
}

/** 接收人：USER 指定成员 / ROLE 指定角色 / DEPT 本部门 / APPLICANT 申请人 / FIELD 表单成员字段（无字段时回落申请人）。 */
private List<Long> resolveRecipients(Approval approval, String type, List<Long> userIds, String role) {
if ("ROLE".equals(type) && StrUtil.isNotBlank(role)) {
try {
com.attendance.model.Role r = com.attendance.model.Role.valueOf(role);
return userMapper.findByRole(r).stream().filter(User::isEnabled).map(User::getId).toList();
} catch (IllegalArgumentException e) {
return List.of();
}
}
if ("DEPT".equals(type)) {
return userMapper.selectList(new LambdaQueryWrapper<User>()
.eq(User::getDepartment, approval.getDeptName()).eq(User::isEnabled, true))
.stream().map(User::getId).toList();
}
if ("APPLICANT".equals(type) || "FIELD".equals(type)) {
User u = userMapper.selectOne(new LambdaQueryWrapper<User>()
.eq(User::getEmployeeId, approval.getApplicantId()));
return u == null? List.of(): List.of(u.getId());
}
// USER：指定成员
List<Long> out = new ArrayList<>();
if (userIds!= null) {
for (Long id: userIds) {
User u = userMapper.selectById(id);
if (u!= null && u.isEnabled()) out.add(u.getId());
}
}
return out;
}

private List<User> usersByIds(List<Long> ids) {
List<User> out = new ArrayList<>();
if (ids == null) return out;
for (Long id: ids) {
User u = userMapper.selectById(id);
if (u!= null) out.add(u);
}
return out;
}

// ================= 数据节点 =================

private String executeData(Approval approval, FlowStepDto step) {
FlowDataDto data = step.getData();
if (data == null || StrUtil.isBlank(data.getOperation())) {
logService.log("系统", "数据节点", "APPROVAL", String.valueOf(approval.getId()),
"数据节点「" + step.getName() + "」未配置操作，跳过", approval.getDeptName());
return "EXECUTED";
}
Map<String, Object> vars = readInstanceVariables(approval);
Map<String, String> fields = new LinkedHashMap<>();
if (data.getFields()!= null) {
for (Map.Entry<String, String> e: data.getFields().entrySet()) {
fields.put(e.getKey(), resolvePlaceholders(e.getValue(), approval, step, vars));
}
}
switch (data.getOperation()) {
case "CREATE" -> {
FlowDataRecord rec = new FlowDataRecord();
rec.setFlowCode(approval.getFlowCode());
rec.setInstanceId(approval.getFlowInstanceId());
rec.setRecordKey(fields.getOrDefault("key", "data-" + System.currentTimeMillis()));
Map<String, String> body = new LinkedHashMap<>(fields);
body.remove("key");
rec.setDataJson(Jsons.write(body));
dataRecordMapper.insert(rec);
logService.log("系统", "数据节点", "APPROVAL", String.valueOf(approval.getId()),
"数据节点「" + step.getName() + "」新增记录：" + rec.getRecordKey(), approval.getDeptName());
}
case "UPDATE" -> {
if (data.getRecordId()!= null) {
FlowDataRecord rec = dataRecordMapper.selectById(data.getRecordId());
if (rec!= null) {
Map<String, Object> merged = new LinkedHashMap<>(Jsons.read(rec.getDataJson(),
new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
}));
merged.putAll(fields);
rec.setDataJson(Jsons.write(merged));
dataRecordMapper.updateById(rec);
}
} else if (StrUtil.isNotBlank(data.getTargetField())) {
// 无记录 id 时写回流程变量
mergeVariables(approval, Map.of(data.getTargetField(), Jsons.write(fields)));
} else {
mergeVariables(approval, fields);
}
logService.log("系统", "数据节点", "APPROVAL", String.valueOf(approval.getId()),
"数据节点「" + step.getName() + "」更新数据：" + fields, approval.getDeptName());
}
case "GET_ONE" -> {
if (data.getRecordId()!= null) {
FlowDataRecord rec = dataRecordMapper.selectById(data.getRecordId());
if (rec!= null && StrUtil.isNotBlank(rec.getDataJson())) {
Map<String, Object> values = Jsons.read(rec.getDataJson(),
new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
});
if (values!= null &&!values.isEmpty()) {
mergeVariables(approval, values);
}
}
}
}
case "GET_MANY" -> {
List<FlowDataRecord> recs = dataRecordMapper.selectList(new LambdaQueryWrapper<FlowDataRecord>()
.eq(FlowDataRecord::getFlowCode, approval.getFlowCode())
.last("LIMIT 100"));
List<Map<String, Object>> rows = new ArrayList<>();
for (FlowDataRecord r: recs) {
Map<String, Object> row = Jsons.read(r.getDataJson(),
new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
});
if (row == null) row = new LinkedHashMap<>();
row.put("_recordId", r.getId());
rows.add(row);
}
String field = StrUtil.isBlank(data.getTargetField())? "records": data.getTargetField();
mergeVariables(approval, Map.of(field, Jsons.write(rows)));
}
case "DELETE" -> {
if (data.getRecordId()!= null) dataRecordMapper.deleteById(data.getRecordId());
}
default -> {
}
}
return "EXECUTED";
}

// ================= 脚本节点 =================

private String executeScript(Approval approval, FlowStepDto step) {
FlowScriptDto s = step.getScript();
if (s == null || StrUtil.isBlank(s.getScript())) return "EXECUTED";
Map<String, Object> vars = readInstanceVariables(approval);
try {
Map<String, Object> outputs = FlowScriptEvaluator.eval(s.getScript(), vars);
if (outputs!= null &&!outputs.isEmpty()) {
mergeVariables(approval, outputs);
}
logService.log("系统", "脚本节点", "APPROVAL", String.valueOf(approval.getId()),
"脚本节点「" + step.getName() + "」执行完成，输出变量：" + outputs, approval.getDeptName());
} catch (Exception e) {
logService.log("系统", "脚本节点", "APPROVAL", String.valueOf(approval.getId()),
"脚本节点「" + step.getName() + "」执行失败：" + e.getMessage() + "（流程继续）",
approval.getDeptName());
}
return "EXECUTED";
}

// ================= 子流程 =================

private String executeSubflow(Approval approval, FlowStepDto step, Long taskId) {
if (step.getSubflow() == null || StrUtil.isBlank(step.getSubflow().getTargetFlowCode())) {
logService.log("系统", "子流程", "APPROVAL", String.valueOf(approval.getId()),
"子流程节点「" + step.getName() + "」未配置目标流程，跳过", approval.getDeptName());
return "EXECUTED";
}
Employee employee = employeeMapper.selectById(approval.getApplicantId());
if (employee == null) {
logService.log("系统", "子流程", "APPROVAL", String.valueOf(approval.getId()),
"子流程节点「" + step.getName() + "」找不到申请人员工，跳过", approval.getDeptName());
return "EXECUTED";
}
String targetFlowCode = step.getSubflow().getTargetFlowCode();
String targetType = FlowDefinitionService.typeOf(targetFlowCode);
Map<String, Object> parentVars = readInstanceVariables(approval);
Approval input = new Approval();
input.setType(targetType);
input.setFlowCode(targetFlowCode);
input.setSubType(approval.getSubType());
input.setDurationHours(approval.getDurationHours());
input.setStartTime(approval.getStartTime());
input.setEndTime(approval.getEndTime());
input.setReason(approval.getReason());
input.setDeptName(approval.getDeptName());
// 字段映射：父变量名 → 子字段名（hours/days/subType/reason/start/end）
if (step.getSubflow().getFieldMapping()!= null) {
for (Map.Entry<String, String> e: step.getSubflow().getFieldMapping().entrySet()) {
Object v = parentVars.get(e.getKey());
if (v == null) continue;
String childField = e.getValue();
try {
switch (childField) {
case "hours" -> input.setDurationHours(Double.parseDouble(String.valueOf(v)));
case "days" -> {
double days = Double.parseDouble(String.valueOf(v));
input.setDurationHours(days * 8);
input.setStartTime(LocalDateTime.now());
input.setEndTime(LocalDateTime.now().plusDays((long) days));
}
case "subType" -> input.setSubType(String.valueOf(v));
case "reason" -> input.setReason(String.valueOf(v));
case "start" -> input.setStartTime(LocalDateTime.parse(String.valueOf(v)));
case "end" -> input.setEndTime(LocalDateTime.parse(String.valueOf(v)));
default -> {
}
}
} catch (Exception ignored) {
}
}
}
if (!step.getSubflow().isAutoSubmit()) {
// 不自动提交：只建草稿子单据，父流程继续
Approval draft = new Approval();
draft.setType(input.getType());
draft.setSubType(input.getSubType());
draft.setApplicantId(employee.getId());
draft.setApplicantName(employee.getName());
draft.setDeptName(input.getDeptName());
draft.setDurationHours(input.getDurationHours());
draft.setStartTime(input.getStartTime());
draft.setEndTime(input.getEndTime());
draft.setReason(input.getReason());
draft.setFlowCode(targetFlowCode);
draft.setStatus("DRAFT");
draft.setCreatedAt(LocalDateTime.now());
draft.setUpdatedAt(LocalDateTime.now());
approvalMapper.insert(draft);
logService.log("系统", "子流程", "APPROVAL", String.valueOf(approval.getId()),
"子流程节点「" + step.getName() + "」创建草稿子申请单 #" + draft.getId()
+ "（未提交，父流程继续）", approval.getDeptName());
return "EXECUTED";
}
Approval child;
try {
child = approvalServiceProvider.getObject().submitForEmployee(input, employee);
} catch (Exception e) {
logService.log("系统", "子流程", "APPROVAL", String.valueOf(approval.getId()),
"子流程节点「" + step.getName() + "」提交子流程失败：" + e.getMessage() + "（父流程继续）",
approval.getDeptName());
return "EXECUTED";
}
logService.log("系统", "子流程", "APPROVAL", String.valueOf(approval.getId()),
"子流程节点「" + step.getName() + "」触发子流程 " + targetFlowCode
+ "，子申请单 #" + child.getId()
+ (step.getSubflow().isWaitForChild()? "（等待子流程办结）": "（不等待）"),
approval.getDeptName());
if (step.getSubflow().isWaitForChild()) {
FlowDataRecord wait = new FlowDataRecord();
wait.setFlowCode(approval.getFlowCode());
wait.setInstanceId(approval.getFlowInstanceId());
wait.setRecordKey("subflow-wait:" + child.getFlowInstanceId());
wait.setDataJson(Jsons.write(Map.of(
"parentTaskId", taskId == null? 0: taskId,
"parentInstanceId", approval.getFlowInstanceId(),
"childInstanceId", child.getFlowInstanceId(),
"childApprovalId", child.getId())));
dataRecordMapper.insert(wait);
return "WAITING";
}
return "EXECUTED";
}

// ================= 连接器 =================

private String executeConnector(Approval approval, FlowStepDto step) {
logService.log("系统", "连接器节点", "APPROVAL", String.valueOf(approval.getId()),
"连接器节点「" + step.getName() + "」调用第三方服务 "
+ (step.getConnector() == null? "": step.getConnector().getService())
+ "（未接入任何连接器，跳过）", approval.getDeptName());
return "EXECUTED";
}

// ================= 工具 =================

/**
* 把变量合并进流程实例（WarmFlow 1.8.9 没有 mergeVariable：读出现有变量 JSON → 合并 → 写回）。
* 失败只记日志，不阻塞流程继续。
*/
private void mergeVariables(Approval approval, Map<String, ?> patch) {
if (approval.getFlowInstanceId() == null || patch == null || patch.isEmpty()) return;
try {
Instance inst = FlowEngine.insService().getById(approval.getFlowInstanceId());
if (inst == null) return;
Map<String, Object> vars = readInstanceVariables(approval);
vars.putAll(patch);
inst.setVariable(Jsons.write(vars));
FlowEngine.insService().updateById(inst);
} catch (Exception e) {
logService.log("系统", "流程变量", "APPROVAL", String.valueOf(approval.getId()),
"写入流程变量失败：" + e.getMessage(), approval.getDeptName());
}
}

/** 读取流程实例变量（JSON → Map）。 */
private Map<String, Object> readInstanceVariables(Approval approval) {
if (approval.getFlowInstanceId() == null) return new LinkedHashMap<>();
try {
Instance inst = FlowEngine.insService().getById(approval.getFlowInstanceId());
if (inst == null || StrUtil.isBlank(inst.getVariable())) return new LinkedHashMap<>();
Map<String, Object> vars = Jsons.read(inst.getVariable(),
new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {
});
return vars == null? new LinkedHashMap<>(): vars;
} catch (Exception e) {
return new LinkedHashMap<>();
}
}

/** 占位符替换：${applicantName}/${typeName}/${subType}/${durationHours}/${days}/${hours}/${deptName}/${id} + 流程变量。 */
private String resolvePlaceholders(String template, Approval approval, FlowStepDto step) {
return resolvePlaceholders(template, approval, step, readInstanceVariables(approval));
}

private String resolvePlaceholders(String template, Approval approval, FlowStepDto step,
Map<String, Object> vars) {
if (template == null) return "";
String out = template;
out = out.replace("${applicantName}", approval.getApplicantName() == null? "": approval.getApplicantName());
out = out.replace("${typeName}", typeName(approval.getType()));
out = out.replace("${subType}", approval.getSubType() == null? "": approval.getSubType());
out = out.replace("${durationHours}", String.valueOf(approval.getDurationHours()));
out = out.replace("${deptName}", approval.getDeptName() == null? "": approval.getDeptName());
out = out.replace("${id}", String.valueOf(approval.getId()));
out = out.replace("${nodeName}", step.getName() == null? "": step.getName());
if (vars!= null) {
for (Map.Entry<String, Object> e: vars.entrySet()) {
out = out.replace("${" + e.getKey() + "}", e.getValue() == null? "": String.valueOf(e.getValue()));
}
}
return out;
}

private static String typeName(String type) {
return switch (type == null? "": type) {
case "LEAVE" -> "请假";
case "OVERTIME" -> "加班";
case "TRIP" -> "出差";
case "MAKEUP" -> "补卡";
default -> type;
};
}
}
