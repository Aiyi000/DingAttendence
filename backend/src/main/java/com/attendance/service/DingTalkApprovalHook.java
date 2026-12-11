package com.attendance.service;

import com.attendance.mapper.EmployeeMapper;
import com.attendance.mapper.UserMapper;
import com.attendance.mapper.WarmFlowQueryMapper;
import com.attendance.model.Approval;
import com.attendance.model.Employee;
import com.attendance.model.User;
import com.attendance.workflow.AttendanceFlowListener;
import com.attendance.workflow.FlowDefinitionService;
import com.attendance.workflow.FlowStepDto;
import com.attendance.workflow.FlowTimeoutDto;
import org.dromara.warm.flow.orm.entity.FlowTask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 审批流程的钉钉通知钩子（待办 + 工作通知），挂在 ApprovalService 的三个收口处：
 * afterStart（流程启动）-> 给当前环节审批人建待办；
 * afterTaskDone（批准/办理/驳回完成）-> 完成旧环节待办，流程继续时给新环节建待办，
 * 流程完结时给申请人发 OA 工作通知；
 * reject 的回退分支与 cancel（撤销）-> 同样经 notifyOnTaskDone / notifyOnCancelled 处理。
 *
 * 重要：通知失败绝不能影响审批本身。因此所有入口都捕获全部异常，只记日志不外抛；
 * 通知开关 dingtalk.notify-enabled=false 时直接跳过。
 * 演示模式下待办与通知只写 dingtalk_todo / dingtalk_message_log，不调用真实钉钉接口。
 *
 * 已知局限（v1）：会签多办理人共用一条待办，环节完成时整条置完成，
 * 不逐人跟踪每个办理人的 executorStatus；转交/加签后新增的办理人不会补建待办，
 * 新办理人仍需在自家待审批列表里看到任务（站内通知不受影响）。
 */
@Service
public class DingTalkApprovalHook {
    private static final Logger log = LoggerFactory.getLogger(DingTalkApprovalHook.class);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MM-dd");

    private final DingTalkNotifyService notifyService;
    private final DingTalkAuthService authService;
    private final WarmFlowQueryMapper flowQueryMapper;
    private final UserMapper userMapper;
    private final EmployeeMapper employeeMapper;
    private final FlowDefinitionService flowService;

    /** 节点没配超时处理时，待办的默认截止时长（小时），钉钉侧据此显示红点/截止提醒。 */
    @Value("${dingtalk.todo.due-hours:72}")
    private long todoDueHours;

    DingTalkApprovalHook(DingTalkNotifyService notifyService, DingTalkAuthService authService,
                         WarmFlowQueryMapper flowQueryMapper, UserMapper userMapper,
                         EmployeeMapper employeeMapper, FlowDefinitionService flowService) {
        this.notifyService = notifyService; this.authService = authService;
        this.flowQueryMapper = flowQueryMapper; this.userMapper = userMapper;
        this.employeeMapper = employeeMapper; this.flowService = flowService;
    }

    /** 流程启动：给当前待办环节的审批人建待办。 */
    public void notifyOnFlowStarted(Approval approval) {
        try {
            createTodosForCurrentTasks(approval);
        } catch (Exception e) {
            log.warn("钉钉待办创建失败（流程启动，申请单 {}）：{}", approval.getId(), e.getMessage());
        }
    }

    /**
     * 环节完成：完成该环节的待办；流程继续时给新环节建待办；
     * 流程完结（APPROVED/REJECTED/CANCELLED）时给申请人发 OA 工作通知。
     */
    public void notifyOnTaskDone(Approval approval, String completedNodeCode) {
        try {
            notifyService.completeApprovalTodo(approval.getId(), completedNodeCode);
            String status = approval.getStatus();
            if ("APPROVED".equals(status) || "REJECTED".equals(status) || "CANCELLED".equals(status)) {
                sendResultToApplicant(approval, status);
            } else {
                createTodosForCurrentTasks(approval);
            }
        } catch (Exception e) {
            log.warn("钉钉通知失败（环节完成，申请单 {}）：{}", approval.getId(), e.getMessage());
        }
    }

    /** 申请人撤销：把该申请单名下所有未完成的待办置完成。 */
    public void notifyOnCancelled(Approval approval) {
        try {
            notifyService.completeAllTodos(approval.getId());
        } catch (Exception e) {
            log.warn("钉钉待办清理失败（撤销，申请单 {}）：{}", approval.getId(), e.getMessage());
        }
    }

    /** 给当前所有待办任务的办理人建待办（并行分支下可能多个任务）。 */
    private void createTodosForCurrentTasks(Approval approval) {
        if (approval.getFlowInstanceId() == null) return;
        String creatorUnionid = unionidOfEmployee(approval.getApplicantId());
        if (creatorUnionid == null) {
            log.warn("钉钉待办跳过（申请单 {}）：申请人 unionid 取不到", approval.getId());
            return;
        }
        for (FlowTask task : flowQueryMapper.findTasksByInstanceId(approval.getFlowInstanceId())) {
            List<String> executorUnionIds = new ArrayList<>();
            for (String handlerId : flowQueryMapper.findHandlersByTaskId(task.getId())) {
                String unionid = unionidOfUser(parseUserId(handlerId));
                if (unionid != null) executorUnionIds.add(unionid);
            }
            if (executorUnionIds.isEmpty()) continue;
            notifyService.createApprovalTodo(approval.getId(), task.getNodeCode(), executorUnionIds,
                    creatorUnionid, todoSubject(approval), todoDescription(approval),
                    dueTimeMillisFor(approval, task.getNodeCode()));
        }
    }

    /**
     * 待办截止时间：优先用该节点在流程自定义里配的超时时长（与 FlowTimeoutChecker 同口径），
     * 没配超时则用 dingtalk.todo.due-hours（默认 72 小时）。钉钉侧据此显示截止提醒/红点。
     */
    private Long dueTimeMillisFor(Approval approval, String nodeCode) {
        long minutes = todoDueHours * 60;
        try {
            FlowStepDto step = flowService.findAnyStepByNodeCode(approval, nodeCode);
            FlowTimeoutDto timeout = step == null || step.getAdvanced() == null ? null : step.getAdvanced().getTimeout();
            if (timeout != null && timeout.isEnabled()) {
                long m = toMinutes(timeout.getUnit(), timeout.getDuration());
                if (m > 0) minutes = m;
            }
        } catch (Exception e) {
            log.warn("钉钉待办截止时间取节点超时配置失败（申请单 {}）：{}，改用默认 {} 小时",
                    approval.getId(), e.getMessage(), todoDueHours);
        }
        return LocalDateTime.now().plusMinutes(minutes).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    /** 与 FlowTimeoutChecker.toMinutes 同口径：工作日按自然日计。 */
    private static long toMinutes(String unit, double duration) {
        return switch (unit == null ? "" : unit) {
            case "WORKDAY", "NATURAL_DAY" -> (long) (duration * 1440);
            case "HOUR" -> (long) (duration * 60);
            case "MINUTE" -> (long) duration;
            default -> 0;
        };
    }

    /** 流程完结时给申请人发 OA 工作通知（status_bar 显示结果）。 */
    private void sendResultToApplicant(Approval approval, String status) {
        Employee applicant = employeeMapper.selectById(approval.getApplicantId());
        if (applicant == null || applicant.getUserid() == null || applicant.getUserid().isBlank()) return;
        String statusValue = switch (status) {
            case "APPROVED" -> "已通过";
            case "REJECTED" -> "已驳回";
            default -> "已撤销";
        };
        String title = "你的" + AttendanceFlowListener.typeName(approval.getType()) + "申请" + statusValue;
        List<Map<String, String>> form = List.of(
                Map.of("key", "申请人：", "value", approval.getApplicantName()),
                Map.of("key", "类型：", "value", AttendanceFlowListener.typeName(approval.getType())),
                Map.of("key", "时间：", "value", timeText(approval)));
        notifyService.sendApprovalResult(approval.getId(), applicant.getUserid(), title, form, statusValue);
    }

    private String todoSubject(Approval approval) {
        return AttendanceFlowListener.typeName(approval.getType()) + "审批："
                + approval.getApplicantName() + " " + timeText(approval);
    }

    private String todoDescription(Approval approval) {
        String reason = approval.getReason() == null ? "" : approval.getReason();
        // 补卡没有“时长”，起止时间也是由补卡时间填充的，写时长 0 小时会让人困惑，改写补卡信息
        String timePart = "MAKEUP".equals(approval.getType())
                ? "补卡：" + timeText(approval)
                : "时长：" + approval.getDurationHours() + " 小时";
        return "申请人：" + approval.getApplicantName() + "（" + approval.getDeptName() + "）"
                + "；" + timePart + "；事由：" + reason;
    }

    /** 待办/通知里的时间写法：补卡显示“日期 上班卡/下班卡 时间”，其余显示“起 至 止”。 */
    private String timeText(Approval approval) {
        if ("MAKEUP".equals(approval.getType())) {
            String date = approval.getMakeupDate() == null ? "" : approval.getMakeupDate().toString();
            String time = approval.getPunchTime() == null ? "" : approval.getPunchTime().toString();
            if (time.length() > 5) time = time.substring(0, 5);
            return (date + " " + makeupSubTypeLabel(approval.getSubType()) + " " + time).trim();
        }
        return DATE.format(approval.getStartTime()) + " 至 " + DATE.format(approval.getEndTime());
    }

    private String makeupSubTypeLabel(String subType) {
        return switch (subType == null ? "" : subType) {
            case "IN" -> "上班卡";
            case "OUT" -> "下班卡";
            default -> subType == null ? "" : subType;
        };
    }

    /** 账号 -> 员工 -> unionid（档案里没有就现查现补；查不到返回 null，调用方跳过建待办）。 */
    private String unionidOfUser(Long userId) {
        if (userId == null) return null;
        User user = userMapper.selectById(userId);
        if (user == null || user.getEmployeeId() == null) return null;
        return unionidOfEmployee(user.getEmployeeId());
    }

    private String unionidOfEmployee(Long employeeId) {
        if (employeeId == null) return null;
        Employee employee = employeeMapper.selectById(employeeId);
        if (employee == null) return null;
        if (employee.getDingtalkUnionid() != null && !employee.getDingtalkUnionid().isBlank()) {
            return employee.getDingtalkUnionid();
        }
        String unionid = authService.getUnionidByUserid(employee.getUserid());
        if (unionid != null) {
            employee.setDingtalkUnionid(unionid);
            Db.save(employeeMapper, employee);
        }
        return unionid;
    }

    private Long parseUserId(String handlerId) {
        try {
            return Long.parseLong(handlerId);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
