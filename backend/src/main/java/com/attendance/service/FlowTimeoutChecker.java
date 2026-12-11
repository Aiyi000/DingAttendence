package com.attendance.service;

import cn.hutool.core.util.StrUtil;
import com.attendance.log.OperationLogService;
import com.attendance.mapper.ApprovalMapper;
import com.attendance.mapper.UserMapper;
import com.attendance.mapper.WarmFlowQueryMapper;
import com.attendance.model.Approval;
import com.attendance.model.Role;
import com.attendance.model.User;
import com.attendance.workflow.FlowAdvancedDto;
import com.attendance.workflow.FlowDefinitionService;
import com.attendance.workflow.FlowStepDto;
import com.attendance.workflow.FlowTimeoutDto;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.dromara.warm.flow.core.dto.FlowParams;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.enums.FlowStatus;
import org.dromara.warm.flow.core.service.InsService;
import org.dromara.warm.flow.core.service.TaskService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
* 超时检查（宜搭审批节点“高级设置 → 超时处理”）：每 5 分钟扫一次全部待办任务，
* 按任务节点配置的超时时长与动作处理：
* - REMIND：提醒办理人（最多 remindCount 次，每次扫到且未达上限就提醒一次；
* 提醒间隔 remindIntervalMinutes 以 5 分钟扫表粒度近似执行）。
* - AUTO_PASS：自动通过该节点；AUTO_REJECT：自动驳回（结束流程）。
* - AUTO_TRANSFER：转交给第一个启用的管理员。
* - JUMP：跳转到指定节点（jumpNodeCode，保存时已由前端步骤 id 归一化为 nodeCode）。
* 时长单位：WORKDAY 工作日（本系统无节假日历，按自然日计）、NATURAL_DAY 自然日、
* HOUR 小时、MINUTE 分钟。自动节点（消息/数据/脚本/子流程等）不参与超时处理；
* 子流程等待任务挂起中，同样跳过。
*/
@Service
public class FlowTimeoutChecker {
private final WarmFlowQueryMapper flowQueryMapper;
private final ApprovalMapper approvalMapper;
private final UserMapper userMapper;
private final FlowDefinitionService flowService;
private final ApprovalService approvalService;
private final NotificationService notificationService;
private final OperationLogService logService;
private final TaskService taskService;
private final InsService insService;

public FlowTimeoutChecker(WarmFlowQueryMapper flowQueryMapper, ApprovalMapper approvalMapper,
UserMapper userMapper, FlowDefinitionService flowService,
ApprovalService approvalService, NotificationService notificationService,
OperationLogService logService, TaskService taskService, InsService insService) {
this.flowQueryMapper = flowQueryMapper;
this.approvalMapper = approvalMapper;
this.userMapper = userMapper;
this.flowService = flowService;
this.approvalService = approvalService;
this.notificationService = notificationService;
this.logService = logService;
this.taskService = taskService;
this.insService = insService;
}

@Scheduled(fixedDelay = 300000)
public void checkTimeouts() {
List<Map<String, Object>> tasks;
try {
tasks = flowQueryMapper.findPendingTasks();
} catch (Exception e) {
return;
}
for (Map<String, Object> row: tasks) {
try {
checkOne(row);
} catch (Exception ignored) {
// 单个任务失败不影响其他任务
}
}
}

private void checkOne(Map<String, Object> row) {
Long taskId = toLong(row.get("id"));
Long instanceId = toLong(row.get("instance_id"));
String nodeCode = row.get("node_code") == null? null: String.valueOf(row.get("node_code"));
LocalDateTime createTime = toLocalDateTime(row.get("create_time"));
if (taskId == null || instanceId == null || StrUtil.isBlank(nodeCode) || createTime == null) return;
Approval approval = approvalMapper.selectOne(new LambdaQueryWrapper<Approval>()
.eq(Approval::getFlowInstanceId, instanceId));
if (approval == null) return;
if ("APPROVED".equals(approval.getStatus()) || "REJECTED".equals(approval.getStatus())
|| "CANCELLED".equals(approval.getStatus()) || "DRAFT".equals(approval.getStatus())) return;
FlowStepDto step = flowService.findAnyStepByNodeCode(approval, nodeCode);
if (step == null) return;
// 自动节点不参与超时处理（由 autoAdvance 即时执行；子流程等待挂起中）
if (FlowDefinitionService.isAutoKind(step.getKind())) return;
FlowAdvancedDto adv = step.getAdvanced();
if (adv == null) return;
FlowTimeoutDto timeout = adv.getTimeout();
if (timeout == null ||!timeout.isEnabled()) return;
long limitMinutes = toMinutes(timeout.getUnit(), timeout.getDuration());
if (limitMinutes <= 0) return;
long elapsed = Duration.between(createTime, LocalDateTime.now()).toMinutes();
if (elapsed < limitMinutes) return;
switch (timeout.getAction() == null? "": timeout.getAction()) {
case "REMIND" -> doRemind(approval, taskId, step, timeout, elapsed);
case "AUTO_PASS" -> {
taskService.skip(taskId, FlowParams.build()
.skipType("PASS").ignore(true).handler("system").message("超时自动通过"));
logTimeout(approval, step, "超时自动通过（超时 " + elapsed + " 分钟）");
afterAction(approval);
}
case "AUTO_REJECT" -> {
taskService.termination(taskId, FlowParams.build()
.ignore(true).handler("system").message("超时自动驳回")
.flowStatus(FlowStatus.REJECT.getKey()));
logTimeout(approval, step, "超时自动驳回（超时 " + elapsed + " 分钟）");
syncApproval(approval);
}
case "AUTO_TRANSFER" -> {
List<User> admins = userMapper.findByRole(Role.ADMIN);
User admin = admins.stream().filter(User::isEnabled).findFirst().orElse(null);
if (admin == null) return;
List<String> handlers = flowQueryMapper.findHandlersByTaskId(taskId);
boolean ok = taskService.transfer(taskId, FlowParams.build()
.handler(handlers.isEmpty()? "system": handlers.get(0))
.addHandlers(List.of(String.valueOf(admin.getId())))
.message("超时自动转交管理员"));
if (ok) {
notificationService.notifyUsers(List.of(admin.getId()), "TIMEOUT_TRANSFER",
"超时转交", "申请单 #" + approval.getId() + " 在节点超时，已转交给你处理", approval.getId());
logTimeout(approval, step, "超时自动转交管理员：" + admin.getUsername());
}
}
case "JUMP" -> {
if (StrUtil.isBlank(timeout.getJumpNodeCode())) return;
String target = flowService.resolveNodeCode(approval, timeout.getJumpNodeCode());
taskService.passAtWill(taskId, target, "超时跳转", Map.of());
logTimeout(approval, step, "超时跳转到节点：" + target);
afterAction(approval);
}
default -> {
}
}
}

private void doRemind(Approval approval, Long taskId, FlowStepDto step, FlowTimeoutDto timeout, long elapsed) {
int maxCount = timeout.getRemindCount() == null? 1: Math.min(10, Math.max(1, timeout.getRemindCount()));
long sent = notificationService.countByTypeAndApproval("TIMEOUT_REMIND", approval.getId(), "超时提醒");
if (sent >= maxCount) return;
List<String> handlers = flowQueryMapper.findHandlersByTaskId(taskId);
if (handlers.isEmpty()) return;
List<Long> handlerIds = handlers.stream().map(h -> {
try {
return Long.valueOf(h);
} catch (NumberFormatException e) {
return null;
}
}).filter(h -> h!= null).toList();
if (handlerIds.isEmpty()) return;
notificationService.notifyUsers(handlerIds, "TIMEOUT_REMIND", "超时提醒",
"申请单 #" + approval.getId() + "（" + approval.getApplicantName() + "）在节点已超时 " + elapsed + " 分钟，请尽快处理",
approval.getId());
logTimeout(approval, step, "超时提醒（第 " + (sent + 1) + " 次，共 " + maxCount + " 次）");
}

/** 超时动作后的收尾：自动推进后续自动节点并同步申请单状态。 */
private void afterAction(Approval approval) {
approvalService.autoAdvance(approval);
syncApproval(approval);
}

private void syncApproval(Approval approval) {
try {
Instance fresh = insService.getById(approval.getFlowInstanceId());
if (fresh!= null) approvalService.syncFromInstance(approval, fresh);
} catch (Exception ignored) {
}
}

private void logTimeout(Approval approval, FlowStepDto step, String detail) {
logService.log("系统", "超时处理", "APPROVAL", String.valueOf(approval.getId()),
"节点" + detail, approval.getDeptName());
}

private static long toMinutes(String unit, double duration) {
return switch (unit == null? "": unit) {
case "WORKDAY", "NATURAL_DAY" -> (long) (duration * 1440);
case "HOUR" -> (long) (duration * 60);
case "MINUTE" -> (long) duration;
default -> 0;
};
}

private static Long toLong(Object v) {
if (v == null) return null;
try {
return Long.valueOf(String.valueOf(v));
} catch (NumberFormatException e) {
return null;
}
}

private static LocalDateTime toLocalDateTime(Object v) {
if (v == null) return null;
if (v instanceof LocalDateTime ldt) return ldt;
if (v instanceof Date d) return d.toInstant().atZone(java.time.ZoneId.systemDefault()).toLocalDateTime();
try {
return LocalDateTime.parse(String.valueOf(v));
} catch (Exception e) {
return null;
}
}
}
