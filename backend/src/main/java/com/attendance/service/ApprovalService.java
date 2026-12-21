package com.attendance.service;

import cn.hutool.core.util.StrUtil;
import com.attendance.log.OperationLogService;
import com.attendance.mapper.ApprovalMapper;
import com.attendance.mapper.EmployeeMapper;
import com.attendance.mapper.FlowCommentMapper;
import com.attendance.mapper.LeaveMapper;
import com.attendance.mapper.UserMapper;
import com.attendance.mapper.WarmFlowQueryMapper;
import com.attendance.model.Approval;
import com.attendance.model.Employee;
import com.attendance.model.FlowComment;
import com.attendance.model.LeaveRecord;
import com.attendance.model.Role;
import com.attendance.model.User;
import com.attendance.security.CurrentUser;
import com.attendance.security.ForbiddenException;
import com.attendance.workflow.AttendanceFlowListener;
import com.attendance.workflow.FlowAdvancedDto;
import com.attendance.workflow.FlowAutoApprovalDto;
import com.attendance.workflow.FlowAutoNodeExecutor;
import com.attendance.workflow.FlowButtonsDto;
import com.attendance.workflow.FlowDefinitionService;
import com.attendance.workflow.FlowInitiatorDto;
import com.attendance.workflow.FlowStepDto;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.dromara.warm.flow.core.entity.Instance;
import org.dromara.warm.flow.core.enums.FlowStatus;
import org.dromara.warm.flow.core.dto.FlowParams;
import org.dromara.warm.flow.core.service.InsService;
import org.dromara.warm.flow.core.service.TaskService;
import org.dromara.warm.flow.orm.entity.FlowHisTask;
import org.dromara.warm.flow.orm.entity.FlowTask;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 审批申请服务（WarmFlow 引擎驱动）。
 *
 * 流程：员工提交 -> 按已发布流程定义启动 WarmFlow 实例（不传 nextHandler，
 * 引擎按各首任务节点自己的 permissionFlag + 流程变量解析办理人；并行/包容分支在开始处
 * 会同时产生多个首任务）-> 自动推进处理自动通过/自动驳回/空办理人节点 -> 最后一步通过
 * 即流程完成；驳回/撤销用 termination 结束流程
 *（WarmFlow 的 reject 是“退回重走”，不符合“驳回即结束”的要求，
 * 因此驳回/撤销都用 termination 并显式指定终态：REJECT 9 / CANCEL 6）。
 * 业务副作用（请假扣余额、补卡写回）在 AttendanceFlowListener.finish() 里执行，
 * 本服务只负责：提交建单、调引擎、按引擎返回的实例状态同步 Approval。
 *
 * 申请人解析：当前登录账号 -> employeeId 关联 -> 用户名等于钉钉 userid ->
 * 本部门第一个员工；都找不到则报错（该账号未关联员工档案）。
 * 第 1 步审批人：由 FlowDefinitionService 按已发布定义解析（审批人规则见流程自定义），
 * 同时把 deptManager / superior / 自选人等写进流程变量，供后续节点 ${...} 解析。
 * 审批人校验：以指定待办任务的办理人（flow_user）为准；ADMIN 仅可代行 HR 角色节点。
 * 办理人节点（HANDLER）：办理人提交业务动作即继续，无通过/驳回；审批/驳回接口会拒绝办理节点。
 * 第 1 步审批人：由 FlowDefinitionService 按已发布定义解析（审批人规则见流程自定义），
 * 同时把 deptManager / superior / 自选人等写进流程变量，供后续节点 ${...} 解析。
 * 审批人校验：当前待办任务的办理人（flow_user）为准；ADMIN 仅可代行 HR 角色节点。
 */
@Service
public class ApprovalService {
    private final ApprovalMapper approvalMapper;
    private final EmployeeMapper employeeMapper;
    private final UserMapper userMapper;
    private final LeaveMapper leaveMapper;
    private final WarmFlowQueryMapper flowQueryMapper;
    private final HolidayService holidayService;
    private final PermissionService permission;
    private final FlowDefinitionService flowService;
    private final OperationLogService logService;
    private final InsService insService;
    private final TaskService taskService;
    private final FlowCommentMapper commentMapper;
    private final FlowAutoNodeExecutor autoNodeExecutor;
    private final DingTalkApprovalHook dingTalkHook;
    private final LeaveTypeService leaveTypeService;
    private final WorkCalendarService workCalendar;

    ApprovalService(ApprovalMapper approvalMapper, EmployeeMapper employeeMapper,
                    UserMapper userMapper, LeaveMapper leaveMapper,
                    WarmFlowQueryMapper flowQueryMapper, HolidayService holidayService,
                    PermissionService permission, FlowDefinitionService flowService,
                    OperationLogService logService, InsService insService, TaskService taskService,
                    FlowCommentMapper commentMapper, FlowAutoNodeExecutor autoNodeExecutor,
                    DingTalkApprovalHook dingTalkHook, LeaveTypeService leaveTypeService,
                    WorkCalendarService workCalendar) {
        this.approvalMapper = approvalMapper; this.employeeMapper = employeeMapper;
        this.userMapper = userMapper; this.leaveMapper = leaveMapper;
        this.flowQueryMapper = flowQueryMapper; this.holidayService = holidayService;
        this.permission = permission; this.flowService = flowService;
        this.logService = logService; this.insService = insService; this.taskService = taskService;
        this.commentMapper = commentMapper; this.autoNodeExecutor = autoNodeExecutor;
        this.dingTalkHook = dingTalkHook; this.leaveTypeService = leaveTypeService;
        this.workCalendar = workCalendar;
    }

    /** 流程编码：申请类型 -> WarmFlow flowCode。 */
    public static String flowCodeOf(String type) {
        return switch (type == null ? "" : type) {
            case "LEAVE" -> "leave-approval";
            case "OVERTIME" -> "overtime-approval";
            case "TRIP" -> "trip-approval";
            case "MAKEUP" -> "makeup-approval";
            default -> throw new IllegalStateException("未知的申请类型：" + type);
        };
    }

    /**
     * 流程编码（按假期子类型分流）：LEAVE 且 subType 非空时，先查 leave_types 里该子类型
     * 配的 flowCode，配了就用它，没配回落 leave-approval；其他类型与旧版一致。
     */
    public String flowCodeOf(String type, String subType) {
        if ("LEAVE".equals(type) && subType != null && !subType.isBlank()) {
            com.attendance.model.LeaveType leaveType = leaveTypeService.findByCode(subType);
            if (leaveType != null && leaveType.getFlowCode() != null && !leaveType.getFlowCode().isBlank()) {
                return leaveType.getFlowCode();
            }
        }
        return flowCodeOf(type);
    }

    /** 校验请假子类型：LEAVE 申请的 subType 必须存在且启用。 */
    private void checkLeaveSubType(String subType) {
        com.attendance.model.LeaveType leaveType = leaveTypeService.findByCode(subType);
        if (leaveType == null) throw new IllegalStateException("假期类型不存在：" + subType);
        if (!leaveType.isEnabled()) throw new IllegalStateException("假期类型已停用：" + subType);
    }

    /**
     * 加班子类型不采信客户端：按开始日期查工作日历自动判定
     * （法定节假日本日 HOLIDAY / 休息日 WEEKEND / 工作日含调休上班日 WEEKDAY）。
     * 比例是钱和调休额度，不能靠员工自己选；跨天加班按开始日判定。
     */
    private String resolveSubType(Approval input) {
        if ("OVERTIME".equals(input.getType()) && input.getStartTime() != null) {
            return workCalendar.overtimeSubType(input.getStartTime().toLocalDate());
        }
        return input.getSubType();
    }

    /** 提交申请：建 Approval（+ 请假先建 PENDING 的 LeaveRecord），启动 WarmFlow 实例。 */
    @Transactional
    public Approval submit(Approval input) {
        CurrentUser me = permission.me();
        if (StrUtil.isBlank(input.getType())) throw new IllegalStateException("申请类型不能为空");
        if ("LEAVE".equals(input.getType())) checkLeaveSubType(input.getSubType());
        String flowCode = flowCodeOf(input.getType(), input.getSubType());
        if (input.getStartTime() == null || input.getEndTime() == null) {
            throw new IllegalStateException("起止时间不能为空");
        }
        if (input.getEndTime().isBefore(input.getStartTime())) {
            throw new IllegalStateException("结束时间不能早于开始时间");
        }
        Employee applicant = resolveApplicant(me);
        // 发起权限：按已发布流程的发起节点配置校验（ALL 全部人 / ROLE 指定角色 / USER 指定成员）
        checkInitiatorScope(flowCode, me, applicant);

        Approval approval = new Approval();
        approval.setApplicantId(applicant.getId());
        approval.setApplicantName(applicant.getName());
        approval.setDeptName(applicant.getDeptName());
        approval.setType(input.getType());
        approval.setSubType(resolveSubType(input));
        approval.setStartTime(input.getStartTime());
        approval.setEndTime(input.getEndTime());
        approval.setDurationHours(input.getDurationHours());
        approval.setReason(input.getReason());
        approval.setMakeupDate(input.getMakeupDate());
        approval.setPunchTime(input.getPunchTime());
        approval.setSelectedApprovers(input.getSelectedApprovers());
        approval.setStatus("PENDING");
        approval.setCurrentStep("");
        approval.setFlowCode(flowCode);
        approval.setCreatedAt(LocalDateTime.now());
        approval.setUpdatedAt(LocalDateTime.now());
        Db.save(approvalMapper, approval);

        // 请假先建一条 PENDING 的 LeaveRecord（关联审批单）；最终批准时监听器再变 APPROVED 并扣余额
        if ("LEAVE".equals(input.getType())) {
            LeaveRecord leave = new LeaveRecord();
            leave.setEmployeeId(applicant.getId());
            leave.setStartDate(input.getStartTime().toLocalDate());
            leave.setEndDate(input.getEndTime().toLocalDate());
            leave.setType(AttendanceFlowListener.mapSubTypeToLeaveType(input.getSubType()));
            leave.setHours(input.getDurationHours());
            leave.setStatus("PENDING");
            leave.setReason(input.getReason());
            leave.setApprovalId(approval.getId());
            Db.save(leaveMapper, leave);
            approval.setLeaveId(leave.getId());
            Db.save(approvalMapper, approval);
        }

        // 启动 WarmFlow 实例：businessId = 申请单 id。
        // 不传 nextHandler：引擎按各首任务节点自己的 permissionFlag + 流程变量解析办理人
        // （nextHandler 会被应用到全部首任务上，并行分支下会错）。
        // 首任务可能多个（并行/包容分支在开始处同时产生）；自动推进处理自动通过/自动驳回/空办理人节点。
        flowService.validateSelfSelect(flowCode, input.getSelectedApprovers());
        Map<String, Object> variables = flowService.buildStartVariables(
                approval, input.getSelectedApprovers(), me.userId());
        Instance instance = insService.start(String.valueOf(approval.getId()),
                FlowParams.build()
                        .flowCode(flowCode)
                        .handler(String.valueOf(me.userId()))
                        .variable(variables));
        approval.setFlowInstanceId(instance.getId());
        Db.save(approvalMapper, approval);
        Approval synced = afterStart(approval, instance);
        flowService.notifyCcOnSubmit(synced);
        logService.log("审批", "提交申请", "APPROVAL", String.valueOf(approval.getId()),
                "提交" + AttendanceFlowListener.typeName(input.getType()) + "申请："
                        + applicant.getName() + "（" + applicant.getDeptName() + "）",
                applicant.getDeptName());
        return synced;
    }

    /** 旧版 POST /api/leaves 的迁移入口：把一条 LeaveRecord 转成 LEAVE 审批单提交。 */
    @Transactional
    public Approval submitLeaveRecord(LeaveRecord leave) {
        if (leave.getEmployeeId() == null) throw new IllegalStateException("请假员工不能为空");
        Employee e = employeeMapper.selectById(leave.getEmployeeId());
        if (e == null) throw new IllegalStateException("员工不存在：id=" + leave.getEmployeeId());
        Approval input = new Approval();
        input.setType("LEAVE");
        input.setSubType(switch (leave.getType() == null ? "" : leave.getType()) {
            case "ANNUAL" -> "ANNUAL";
            case "SICK" -> "SICK";
            case "PERSONAL" -> "PERSONAL";
            default -> "OTHER";
        });
        input.setStartTime(leave.getStartDate().atStartOfDay());
        input.setEndTime(leave.getEndDate().atTime(23, 59));
        input.setDurationHours(leave.getHours());
        input.setReason(leave.getReason());
        // 旧接口的提交人就是当前登录账号；申请人解析仍按登录账号的员工档案走，
        // 但请假员工必须是本部门员工（调用方已校验 scope）
        return submitForEmployee(input, e);
    }

    /** 与 submit 相同，但申请人指定为某员工（旧接口迁移用；当前登录人须是其本部门的人）。 */
    @Transactional
    public Approval submitForEmployee(Approval input, Employee applicant) {
        CurrentUser me = permission.me();
        Approval approval = new Approval();
        approval.setApplicantId(applicant.getId());
        approval.setApplicantName(applicant.getName());
        approval.setDeptName(applicant.getDeptName());
        approval.setType(input.getType());
        approval.setSubType(resolveSubType(input));
        approval.setStartTime(input.getStartTime());
        approval.setEndTime(input.getEndTime());
        approval.setDurationHours(input.getDurationHours());
        approval.setReason(input.getReason());
        approval.setMakeupDate(input.getMakeupDate());
        approval.setPunchTime(input.getPunchTime());
        approval.setSelectedApprovers(input.getSelectedApprovers());
        approval.setStatus("PENDING");
        approval.setCurrentStep("");
        // 子流程可指定目标流程编码；未指定时按类型（请假按子类型分流）取已发布流程
        approval.setFlowCode(StrUtil.isNotBlank(input.getFlowCode())
                ? input.getFlowCode() : flowCodeOf(input.getType(), input.getSubType()));
        approval.setCreatedAt(LocalDateTime.now());
        approval.setUpdatedAt(LocalDateTime.now());
        Db.save(approvalMapper, approval);

        // 只有请假才建 LeaveRecord（加班/出差/补卡不建请假单）
        if ("LEAVE".equals(input.getType())) {
            LeaveRecord leave = new LeaveRecord();
            leave.setEmployeeId(applicant.getId());
            leave.setStartDate(input.getStartTime().toLocalDate());
            leave.setEndDate(input.getEndTime().toLocalDate());
            leave.setType(AttendanceFlowListener.mapSubTypeToLeaveType(input.getSubType()));
            leave.setHours(input.getDurationHours());
            leave.setStatus("PENDING");
            leave.setReason(input.getReason());
            leave.setApprovalId(approval.getId());
            Db.save(leaveMapper, leave);
            approval.setLeaveId(leave.getId());
            Db.save(approvalMapper, approval);
        }

        String flowCode = approval.getFlowCode();
        flowService.validateSelfSelect(flowCode, input.getSelectedApprovers());
        Map<String, Object> variables = flowService.buildStartVariables(
                approval, input.getSelectedApprovers(), me.userId());
        Instance instance = insService.start(String.valueOf(approval.getId()),
                FlowParams.build()
                        .flowCode(flowCode)
                        .handler(String.valueOf(me.userId()))
                        .variable(variables));
        approval.setFlowInstanceId(instance.getId());
        Db.save(approvalMapper, approval);
        Approval synced = afterStart(approval, instance);
        flowService.notifyCcOnSubmit(synced);
        return synced;
    }

    /** 批准：按当前待办任务校验审批人身份，再调引擎通过；之后自动推进自动/空办理人节点。 */
    @Transactional
    public Approval approve(Long approvalId, String comment) {
        return approve(approvalId, comment, null);
    }

    /** 批准（指定任务）：并行分支下同一申请单可能有多个待办，taskId 选定其中一个。 */
    @Transactional
    public Approval approve(Long approvalId, String comment, Long taskId) {
        Approval approval = getOrThrow(approvalId);
        CurrentUser me = permission.me();
        FlowTask task = currentTaskForUser(approval, me, taskId);
        FlowStepDto step = flowService.findStepByNodeCode(approval, task.getNodeCode());
        if (step != null && "HANDLER".equals(step.getKind())) {
            throw new IllegalStateException("当前环节是办理节点（" + step.getName() + "），请使用办理操作");
        }
        checkStepApprover(approval, task, me);
        // 审批意见必填：按钮配置 approveOpinionRequired=true 时必须填意见（默认不强制）
        FlowButtonsDto buttons = step != null ? step.getButtons() : null;
        if (buttons != null && Boolean.TRUE.equals(buttons.getApproveOpinionRequired())
                && StrUtil.isBlank(comment)) {
            throw new IllegalStateException("该节点要求填写审批意见");
        }
        // 最后一步审批节点且是请假：先校验年假余额，不足则拒绝批准（流程不推进）
        if ("LEAVE".equals(approval.getType()) && flowService.isLastApproverNode(approval, task.getNodeCode())) {
            checkLeaveBalance(approval);
        }
        String completedNodeCode = task.getNodeCode();
        Instance instance = taskService.pass(task.getId(), comment == null ? "通过" : comment, Map.of());
        return afterTaskDone(approval, completedNodeCode, instance);
    }

    /** 驳回：任一步驳回即结束流程（termination + 终态 REJECT）。 */
    @Transactional
    public Approval reject(Long approvalId, String comment) {
        return reject(approvalId, comment, null);
    }

    /** 驳回（指定任务）：并行分支下同一申请单可能有多个待办，taskId 选定其中一个。 */
    @Transactional
    public Approval reject(Long approvalId, String comment, Long taskId) {
        Approval approval = getOrThrow(approvalId);
        CurrentUser me = permission.me();
        FlowTask task = currentTaskForUser(approval, me, taskId);
        FlowStepDto step = flowService.findStepByNodeCode(approval, task.getNodeCode());
        if (step != null && "HANDLER".equals(step.getKind())) {
            throw new IllegalStateException("办理节点不能驳回（" + step.getName() + "），请使用办理操作");
        }
        checkStepApprover(approval, task, me);
        String completedNodeCode = task.getNodeCode();
        // 驳回意见必填：按钮配置 rejectOpinionRequired=true 或未配置时都要求填意见
        FlowButtonsDto buttons = step != null ? step.getButtons() : null;
        boolean requireComment = buttons == null || buttons.getRejectOpinionRequired() == null
                || Boolean.TRUE.equals(buttons.getRejectOpinionRequired());
        if (requireComment && StrUtil.isBlank(comment)) throw new IllegalStateException("驳回请填写驳回意见");
        // 驳回配置了回退节点：退回指定节点重走（WarmFlow reject），流程不结束；
        // allowResubmit=true 时驳回即结束，申请人可重新提交（与原有行为一致）
        if (step != null && step.getRejectConfig() != null
                && StrUtil.isNotBlank(step.getRejectConfig().getRollbackNodeCode())) {
            String target = flowService.resolveNodeCode(approval,
                    step.getRejectConfig().getRollbackNodeCode());
            Instance instance = taskService.rejectAtWill(task.getId(), target,
                    comment == null ? "驳回退回" : comment, Map.of());
            Approval updated = syncFromInstance(approval, instance);
            autoAdvance(updated);
            Instance fresh = insService.getById(updated.getFlowInstanceId());
            if (fresh != null) updated = syncFromInstance(updated, fresh);
            logService.log("审批", "驳回退回", "APPROVAL", String.valueOf(approval.getId()),
                    "驳回并退回节点：" + (step.getName() == null ? task.getNodeCode() : step.getName())
                            + " → " + target + "（" + comment + "）", approval.getDeptName());
            dingTalkHook.notifyOnTaskDone(updated, completedNodeCode);
            return updated;
        }
        Instance instance = taskService.termination(task.getId(),
                FlowParams.build()
                        .handler(String.valueOf(me.userId()))
                        .message(comment)
                        .flowStatus(FlowStatus.REJECT.getKey()));
        Approval rejected = syncFromInstance(approval, instance);
        dingTalkHook.notifyOnTaskDone(rejected, completedNodeCode);
        return rejected;
    }

    /** 办理：办理人节点由办理人提交业务动作，流程继续（无通过/驳回）。 */
    @Transactional
    public Approval handle(Long approvalId, String comment, Long taskId) {
        Approval approval = getOrThrow(approvalId);
        CurrentUser me = permission.me();
        FlowTask task = currentTaskForUser(approval, me, taskId);
        FlowStepDto step = flowService.findStepByNodeCode(approval, task.getNodeCode());
        if (step == null || !"HANDLER".equals(step.getKind())) {
            throw new IllegalStateException("当前环节不是办理节点，无法办理");
        }
        checkStepApprover(approval, task, me);
        String completedNodeCode = task.getNodeCode();
        Instance instance = taskService.pass(task.getId(), comment == null ? "已办理" : comment, Map.of());
        return afterTaskDone(approval, completedNodeCode, instance);
    }

    /** 转交：当前办理人把待办转给另一人（高级设置 allowTransfer=false 时禁止）。 */
    @Transactional
    public Map<String, Object> transfer(Long approvalId, Long taskId, Long toUserId, String comment) {
        Approval approval = getOrThrow(approvalId);
        CurrentUser me = permission.me();
        FlowTask task = currentTaskForUser(approval, me, taskId);
        FlowStepDto step = flowService.findStepByNodeCode(approval, task.getNodeCode());
        if (step != null && step.getAdvanced() != null
                && Boolean.FALSE.equals(step.getAdvanced().getAllowTransfer())) {
            throw new IllegalStateException("该节点不允许转交");
        }
        checkStepApprover(approval, task, me);
        if (toUserId == null || userMapper.selectById(toUserId) == null) {
            throw new IllegalStateException("转交目标用户不存在");
        }
        boolean ok = taskService.transfer(task.getId(), FlowParams.build()
                .handler(String.valueOf(me.userId()))
                .addHandlers(List.of(String.valueOf(toUserId)))
                .message(comment == null ? "转交" : comment));
        if (!ok) throw new IllegalStateException("转交失败");
        logService.log("审批", "转交", "APPROVAL", String.valueOf(approval.getId()),
                "转交：" + displayNameOf(me.userId()) + " → " + displayNameOf(toUserId)
                        + "（" + (comment == null ? "" : comment) + "）", approval.getDeptName());
        return detail(approvalId);
    }

    /** 加签：当前办理人增加办理人（高级设置 allowAddSign=false 时禁止；超过 addSignCap 时拒绝）。 */
    @Transactional
    public Map<String, Object> addSign(Long approvalId, Long taskId, List<Long> userIds, String comment) {
        Approval approval = getOrThrow(approvalId);
        CurrentUser me = permission.me();
        FlowTask task = currentTaskForUser(approval, me, taskId);
        FlowStepDto step = flowService.findStepByNodeCode(approval, task.getNodeCode());
        FlowAdvancedDto adv = step == null ? null : step.getAdvanced();
        if (adv != null && Boolean.FALSE.equals(adv.getAllowAddSign())) {
            throw new IllegalStateException("该节点不允许加签");
        }
        if (userIds == null || userIds.isEmpty()) throw new IllegalStateException("请选择加签人员");
        if (adv != null && adv.getAddSignCap() != null && userIds.size() > adv.getAddSignCap()) {
            throw new IllegalStateException("加签人数超过上限（" + adv.getAddSignCap() + " 人）");
        }
        for (Long uid : userIds) {
            if (userMapper.selectById(uid) == null) throw new IllegalStateException("加签用户不存在：id=" + uid);
        }
        checkStepApprover(approval, task, me);
        boolean ok = taskService.addSignature(task.getId(), FlowParams.build()
                .handler(String.valueOf(me.userId()))
                .addHandlers(userIds.stream().map(String::valueOf).toList())
                .message(comment == null ? "加签" : comment));
        if (!ok) throw new IllegalStateException("加签失败");
        logService.log("审批", "加签", "APPROVAL", String.valueOf(approval.getId()),
                "加签：" + displayNameOf(me.userId()) + " 增加 "
                        + userIds.stream().map(this::displayNameOf).toList(),
                approval.getDeptName());
        return detail(approvalId);
    }

    /** 退回：当前办理人把申请退回指定节点重走（未指定则退回上一环节；高级设置 allowReturn=false 时禁止）。 */
    @Transactional
    public Map<String, Object> returnToNode(Long approvalId, Long taskId, String targetNodeCode, String comment) {
        Approval approval = getOrThrow(approvalId);
        CurrentUser me = permission.me();
        FlowTask task = currentTaskForUser(approval, me, taskId);
        FlowStepDto step = flowService.findStepByNodeCode(approval, task.getNodeCode());
        if (step != null && step.getAdvanced() != null
                && Boolean.FALSE.equals(step.getAdvanced().getAllowReturn())) {
            throw new IllegalStateException("该节点不允许退回");
        }
        checkStepApprover(approval, task, me);
        if (StrUtil.isBlank(comment)) throw new IllegalStateException("退回请填写意见");
        String target = StrUtil.isBlank(targetNodeCode)
                ? previousNodeCode(approval, task.getNodeCode())
                : flowService.resolveNodeCode(approval, targetNodeCode);
        if (target == null) throw new IllegalStateException("没有可退回的上一环节");
        Instance instance = taskService.rejectAtWill(task.getId(), target, comment, Map.of());
        Approval updated = syncFromInstance(approval, instance);
        autoAdvance(updated);
        Instance fresh = insService.getById(updated.getFlowInstanceId());
        if (fresh != null) updated = syncFromInstance(updated, fresh);
        logService.log("审批", "退回", "APPROVAL", String.valueOf(approval.getId()),
                "退回节点：" + (step == null ? task.getNodeCode() : step.getName()) + " → " + target
                        + "（" + comment + "）", approval.getDeptName());
        return detail(approvalId);
    }

    /** 评论：申请人/办理人在申请单上留言（当前节点高级设置 allowComment=false 时禁止）。 */
    @Transactional
    public Map<String, Object> addComment(Long approvalId, String comment) {
        Approval approval = getOrThrow(approvalId);
        CurrentUser me = permission.me();
        assertVisible(approval, me);
        FlowTask cur = currentTask(approval);
        if (cur != null) {
            FlowStepDto step = flowService.findStepByNodeCode(approval, cur.getNodeCode());
            if (step != null && step.getAdvanced() != null
                    && Boolean.FALSE.equals(step.getAdvanced().getAllowComment())) {
                throw new IllegalStateException("该节点不允许评论");
            }
        }
        if (StrUtil.isBlank(comment)) throw new IllegalStateException("评论内容不能为空");
        FlowComment c = new FlowComment();
        c.setApprovalId(approval.getId());
        c.setUserId(me.userId());
        c.setUserName(StrUtil.isBlank(me.displayName()) ? me.username() : me.displayName());
        c.setContent(comment.trim());
        commentMapper.insert(c);
        return detail(approvalId);
    }

    /** 存草稿：只建申请单（+ 请假建 PENDING 请假单），不启动流程实例。 */
    @Transactional
    public Approval saveDraft(Approval input) {
        CurrentUser me = permission.me();
        if (StrUtil.isBlank(input.getType())) throw new IllegalStateException("申请类型不能为空");
        Employee applicant = resolveApplicant(me);
        Approval approval = new Approval();
        approval.setApplicantId(applicant.getId());
        approval.setApplicantName(applicant.getName());
        approval.setDeptName(applicant.getDeptName());
        approval.setType(input.getType());
        approval.setSubType(resolveSubType(input));
        approval.setStartTime(input.getStartTime());
        approval.setEndTime(input.getEndTime());
        approval.setDurationHours(input.getDurationHours());
        approval.setReason(input.getReason());
        approval.setMakeupDate(input.getMakeupDate());
        approval.setPunchTime(input.getPunchTime());
        approval.setSelectedApprovers(input.getSelectedApprovers());
        approval.setStatus("DRAFT");
        approval.setCurrentStep("");
        approval.setFlowCode(flowCodeOf(input.getType(), input.getSubType()));
        approval.setCreatedAt(LocalDateTime.now());
        approval.setUpdatedAt(LocalDateTime.now());
        Db.save(approvalMapper, approval);
        if ("LEAVE".equals(input.getType()) && input.getStartTime() != null && input.getEndTime() != null) {
            LeaveRecord leave = new LeaveRecord();
            leave.setEmployeeId(applicant.getId());
            leave.setStartDate(input.getStartTime().toLocalDate());
            leave.setEndDate(input.getEndTime().toLocalDate());
            leave.setType(AttendanceFlowListener.mapSubTypeToLeaveType(input.getSubType()));
            leave.setHours(input.getDurationHours());
            leave.setStatus("PENDING");
            leave.setReason(input.getReason());
            leave.setApprovalId(approval.getId());
            Db.save(leaveMapper, leave);
            approval.setLeaveId(leave.getId());
            Db.save(approvalMapper, approval);
        }
        return approval;
    }

    /** 提交草稿：按草稿内容启动流程实例（与 submit 相同的校验与变量构建）。 */
    @Transactional
    public Approval submitDraft(Long approvalId) {
        Approval approval = getOrThrow(approvalId);
        CurrentUser me = permission.me();
        Employee applicant = resolveApplicant(me);
        if (!applicant.getId().equals(approval.getApplicantId())) {
            throw new ForbiddenException("只有申请人本人可以提交草稿");
        }
        if (!"DRAFT".equals(approval.getStatus())) throw new IllegalStateException("该申请单不是草稿");
        // 草稿提交时按当前日历重判加班子类型（存草稿后日历可能改过）
        if ("OVERTIME".equals(approval.getType()) && approval.getStartTime() != null) {
            approval.setSubType(workCalendar.overtimeSubType(approval.getStartTime().toLocalDate()));
        }
        String flowCode = approval.getFlowCode();
        checkInitiatorScope(flowCode, me, applicant);
        flowService.validateSelfSelect(flowCode, approval.getSelectedApprovers());
        Map<String, Object> variables = flowService.buildStartVariables(
                approval, approval.getSelectedApprovers(), me.userId());
        Instance instance = insService.start(String.valueOf(approval.getId()),
                FlowParams.build()
                        .flowCode(flowCode)
                        .handler(String.valueOf(me.userId()))
                        .variable(variables));
        approval.setFlowInstanceId(instance.getId());
        approval.setStatus("PENDING");
        Db.save(approvalMapper, approval);
        Approval synced = afterStart(approval, instance);
        flowService.notifyCcOnSubmit(synced);
        logService.log("审批", "提交申请", "APPROVAL", String.valueOf(approval.getId()),
                "提交" + AttendanceFlowListener.typeName(approval.getType()) + "申请（草稿提交）："
                        + applicant.getName() + "（" + applicant.getDeptName() + "）",
                applicant.getDeptName());
        return synced;
    }

    /** 最近一个已完成的不同节点的编码（退回未指定目标时用）。 */
    private String previousNodeCode(Approval approval, String currentNodeCode) {
        if (approval.getFlowInstanceId() == null) return null;
        List<FlowHisTask> history = flowQueryMapper.findHistoryByInstanceId(approval.getFlowInstanceId());
        for (int i = history.size() - 1; i >= 0; i--) {
            FlowHisTask h = history.get(i);
            if (h.getNodeCode() != null && !h.getNodeCode().equals(currentNodeCode)) return h.getNodeCode();
        }
        return null;
    }

    private String displayNameOf(Long userId) {
        if (userId == null) return "";
        User u = userMapper.selectById(userId);
        if (u == null) return String.valueOf(userId);
        return StrUtil.isBlank(u.getDisplayName()) ? u.getUsername() : u.getDisplayName();
    }

    /** 发起权限校验：ALL 全部人 / ROLE 指定角色 / USER 指定成员（未配置时不限）。 */
    private void checkInitiatorScope(String flowCode, CurrentUser me, Employee applicant) {
        FlowInitiatorDto cfg = flowService.initiatorConfigOf(flowCode);
        if (cfg == null || StrUtil.isBlank(cfg.getSubmitScope()) || "ALL".equals(cfg.getSubmitScope())) return;
        if ("ROLE".equals(cfg.getSubmitScope())) {
            if (cfg.getSubmitRoles() == null || cfg.getSubmitRoles().isEmpty()) return;
            if (me.role() == null || !cfg.getSubmitRoles().contains(me.role().name())) {
                throw new ForbiddenException("该流程仅限指定角色发起");
            }
            return;
        }
        if ("USER".equals(cfg.getSubmitScope())) {
            if (cfg.getSubmitUserIds() == null || cfg.getSubmitUserIds().isEmpty()) return;
            if (!cfg.getSubmitUserIds().contains(me.userId())) {
                throw new ForbiddenException("该流程仅限指定成员发起");
            }
        }
    }

    /** 撤销：仅申请人本人在待审批时可撤销（termination + 终态 CANCEL，跳过办理人校验）。 */
    @Transactional
    public Approval cancel(Long approvalId) {
        Approval approval = getOrThrow(approvalId);
        CurrentUser me = permission.me();
        Employee applicant = resolveApplicant(me);
        if (!applicant.getId().equals(approval.getApplicantId())) {
            throw new ForbiddenException("只有申请人本人可以撤销");
        }
        // 收回配置：当前待办节点的高级设置 allowRecall=false 时不允许撤回（默认允许）
        FlowTask cur = currentTask(approval);
        if (cur != null) {
            FlowStepDto curStep = flowService.findStepByNodeCode(approval, cur.getNodeCode());
            if (curStep != null && curStep.getAdvanced() != null
                    && Boolean.FALSE.equals(curStep.getAdvanced().getAllowRecall())) {
                throw new IllegalStateException("该流程不允许撤回申请");
            }
        }
        if ("APPROVED".equals(approval.getStatus()) || "REJECTED".equals(approval.getStatus())
                || "CANCELLED".equals(approval.getStatus())) {
            throw new IllegalStateException("该申请单已完结，无法撤销");
        }
        if (approval.getFlowInstanceId() == null) throw new IllegalStateException("该申请单没有关联的流程实例");
        Instance instance = taskService.terminationByInsId(approval.getFlowInstanceId(),
                FlowParams.build()
                        .handler(String.valueOf(me.userId()))
                        .message("申请人撤销")
                        .flowStatus(FlowStatus.CANCEL.getKey())
                        .ignore(true));
        Approval cancelled = syncFromInstance(approval, instance);
        // 钉钉通知：撤销后把该申请单名下未完成的待办全部置完成。
        dingTalkHook.notifyOnCancelled(cancelled);
        return cancelled;
    }

    /** 列表：mine 看自己的；pending 看等我审批的；all 看全部（HR/ADMIN；部门负责人看本部门待审批+自己的）。 */
    public Page<Approval> list(String scope, long page, long size, String month) {
        CurrentUser me = permission.me();
        LambdaQueryWrapper<Approval> qw = new LambdaQueryWrapper<>();
        // 月份筛选（YYYY-MM）：按申请的起止月份（补卡的起止时间就是补卡时间）；
        // 用月份起止边界比较，MySQL 与 H2 都适用；格式不对时忽略，不报错。
        if (month != null && month.matches("\\d{4}-\\d{2}")) {
            LocalDate first = LocalDate.parse(month + "-01");
            qw.ge(Approval::getStartTime, first.atStartOfDay());
            qw.lt(Approval::getStartTime, first.plusMonths(1).atStartOfDay());
        }
        if ("pending".equals(scope)) {
            List<FlowTask> tasks = flowQueryMapper.findTodoByUser(String.valueOf(me.userId()));
            if (tasks.isEmpty()) return new Page<>(page, size);
            List<Long> instanceIds = tasks.stream().map(FlowTask::getInstanceId).toList();
            qw.in(Approval::getFlowInstanceId, instanceIds);
            qw.orderByDesc(Approval::getId);
            Page<Approval> result = approvalMapper.selectPage(new Page<>(page, size), qw);
            result.getRecords().forEach(a -> { fillTaskId(a); fillStepName(a); });
            return result;
        }
        if ("all".equals(scope)) {
            if (me.isEmployee()) {
                // 普通员工看全部：降级为只看自己的
                qw.eq(Approval::getApplicantId, resolveApplicant(me).getId());
            } else if (me.isDeptManager()) {
                // 部门负责人看全部：本部门的申请 + 自己的申请
                qw.and(w -> w.eq(Approval::getDeptName, me.department())
                        .or().eq(Approval::getApplicantId, resolveApplicant(me).getId()));
            }
            // ADMIN / HR 不加过滤
        } else {
            // mine（默认）：只看自己的
            qw.eq(Approval::getApplicantId, resolveApplicant(me).getId());
        }
        qw.orderByDesc(Approval::getId);
        Page<Approval> result = approvalMapper.selectPage(new Page<>(page, size), qw);
        result.getRecords().forEach(a -> { fillTaskId(a); fillStepName(a); });
        return result;
    }

    /** 详情：申请单 + WarmFlow 历史任务时间线。 */
    public Map<String, Object> detail(Long approvalId) {
        Approval approval = getOrThrow(approvalId);
        CurrentUser me = permission.me();
        assertVisible(approval, me);
        fillTaskId(approval);
        fillStepName(approval);
        List<Map<String, Object>> history = new ArrayList<>();
        if (approval.getFlowInstanceId() != null) {
            for (FlowHisTask h : flowQueryMapper.findHistoryByInstanceId(approval.getFlowInstanceId())) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("step", nodeCodeToStep(h.getNodeCode()));
                row.put("nodeName", h.getNodeName());
                row.put("approverName", approverName(h.getApprover()));
                row.put("decision", decisionOf(h));
                row.put("comment", h.getMessage());
                row.put("decidedAt", h.getCreateTime() == null ? null
                        : java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                        .format(h.getCreateTime().toInstant()
                                .atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()));
                history.add(row);
            }
        }
        // 审批表单的字段权限：取当前第一个待办节点的配置（无待办时为空列表=不限制）
        List<com.attendance.workflow.FlowFieldPermissionDto> fieldPermissions = List.of();
        List<Map<String, Object>> current = currentTasks(approval);
        if (!current.isEmpty() && current.get(0).get("fieldPermissions") instanceof List<?> fp) {
            @SuppressWarnings("unchecked")
            List<com.attendance.workflow.FlowFieldPermissionDto> cast =
                    (List<com.attendance.workflow.FlowFieldPermissionDto>) fp;
            fieldPermissions = cast;
        }
        return Map.of("approval", approval, "history", history, "ccNodes", flowService.ccNodesOf(approval),
                "currentTasks", current, "comments", commentsOf(approval),
                "fieldPermissions", fieldPermissions);
    }

    /** 申请单的评论列表（按时间正序）。 */
    public List<Map<String, Object>> commentsOf(Approval approval) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (approval == null || approval.getId() == null) return out;
        for (FlowComment c : commentMapper.selectList(new LambdaQueryWrapper<FlowComment>()
                .eq(FlowComment::getApprovalId, approval.getId()).orderByAsc(FlowComment::getId))) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", c.getId());
            row.put("userId", c.getUserId());
            row.put("operatorName", c.getUserName());
            row.put("comment", c.getContent());
            row.put("createdAt", c.getCreatedAt());
            out.add(row);
        }
        return out;
    }

    // ---------------- 内部辅助 ----------------

    Approval getOrThrow(Long id) {
        Approval a = approvalMapper.selectById(id);
        if (a == null) throw new IllegalStateException("申请单不存在：id=" + id);
        return a;
    }

    /** 当前待办任务（一个实例同一时间只有一个待办）。 */
    FlowTask currentTask(Approval approval) {
        if (approval.getFlowInstanceId() == null) return null;
        List<FlowTask> tasks = flowQueryMapper.findTasksByInstanceId(approval.getFlowInstanceId());
        return tasks.isEmpty() ? null : tasks.get(0);
    }

    /** 选取当前用户要操作的待办：taskId 指定则取该任务（须属于本申请单）；否则取属于该用户的第一个待办；都没有则取第一个待办（交由 checkStepApprover 给出明确错误，如 ADMIN 代行 HR 节点）。 */
    FlowTask currentTaskForUser(Approval approval, CurrentUser me, Long taskId) {
        List<FlowTask> tasks = approval.getFlowInstanceId() == null
                ? List.of() : flowQueryMapper.findTasksByInstanceId(approval.getFlowInstanceId());
        if (tasks.isEmpty()) throw new IllegalStateException("该申请单当前没有待办任务");
        if (taskId != null) {
            for (FlowTask t : tasks) {
                if (taskId.equals(t.getId())) return t;
            }
            throw new IllegalStateException("指定的待办任务不存在或不属于该申请单：taskId=" + taskId);
        }
        String meId = String.valueOf(me.userId());
        for (FlowTask t : tasks) {
            if (flowQueryMapper.findHandlersByTaskId(t.getId()).contains(meId)) return t;
        }
        return tasks.get(0);
    }

    /** 当前待办列表（前端按任务展示操作按钮）：任务 id、节点编码/名称、节点类型、审批类型、办理人、按钮/驳回/高级配置、字段权限。 */
    public List<Map<String, Object>> currentTasks(Approval approval) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (approval.getFlowInstanceId() == null) return out;
        for (FlowTask task : flowQueryMapper.findTasksByInstanceId(approval.getFlowInstanceId())) {
            FlowStepDto step = flowService.findAnyStepByNodeCode(approval, task.getNodeCode());
            if (step == null) step = flowService.findStepByNodeCode(approval, task.getNodeCode());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("taskId", task.getId());
            row.put("nodeCode", task.getNodeCode());
            row.put("nodeName", step != null ? step.getName() : task.getNodeName());
            row.put("kind", step != null ? step.getKind() : "APPROVER");
            row.put("approvalType", step != null ? step.getApprovalType() : "MANUAL");
            List<String> handlerIds = flowQueryMapper.findHandlersByTaskId(task.getId());
            List<Map<String, Object>> handlers = new ArrayList<>();
            for (String hid : handlerIds) {
                try {
                    User u = userMapper.selectById(Long.valueOf(hid));
                    if (u != null) handlers.add(Map.of("userId", u.getId(),
                            "name", StrUtil.isBlank(u.getDisplayName()) ? u.getUsername() : u.getDisplayName()));
                } catch (NumberFormatException ignored) {
                }
            }
            row.put("handlers", handlers);
            if (step != null) {
                // 按钮/驳回/高级配置与字段权限：前端据此决定显示哪些操作、是否必填意见、审批表单哪些字段可改
                row.put("buttons", step.getButtons());
                row.put("rejectConfig", step.getRejectConfig());
                row.put("advanced", step.getAdvanced());
                row.put("fieldPermissions", step.getFieldPermissions());
                if (flowService.isAutoKind(step.getKind())) {
                    row.put("autoSummary", autoNodeSummary(step));
                }
            }
            out.add(row);
        }
        return out;
    }

    /** 自动节点的待办摘要（前端展示用，不产生办理人）。 */
    private static String autoNodeSummary(FlowStepDto step) {
        return switch (step.getKind()) {
            case "MESSAGE" -> "发送站内通知";
            case "EMAIL" -> "发送邮件（未配发件服务时只记日志）";
            case "CARD" -> "发送流程卡片";
            case "DATA" -> "数据操作：" + (step.getData() == null ? "" : step.getData().getOperation());
            case "SCRIPT" -> "执行脚本";
            case "SUBFLOW" -> "触发子流程：" + (step.getSubflow() == null ? "" : step.getSubflow().getTargetFlowCode());
            case "CONNECTOR" -> "连接器调用（未接入，跳过）";
            default -> "";
        };
    }

    /**
     * 自动推进：循环处理当前待办里不需要人工操作的任务，直到没有可自动处理的任务或流程结束。
     * - 自动节点（消息/邮件/卡片/数据/脚本/子流程/连接器）：由 FlowAutoNodeExecutor 执行后自动通过；
     *   子流程等子流程办结时挂起（WAITING），不处理。
     * - 审批节点 approvalType=AUTO_PASS → 自动通过；AUTO_REJECT → 自动驳回（结束流程）。
     * - 自动审批规则（发起人合并/相邻审批人合并/审批人自动去重）：当前办理人与发起人或上一环节
     *   办理人相同时自动通过。
     * - 任务无办理人（规则解析为空，如部门无负责人）→ 按节点的 emptyHandler：SKIP 自动通过，
     *   TO_ADMIN 转交给第一个启用的 ADMIN（直接写入 flow_user，任务随即变为可办理）。
     * 每次动作后重新读取待办（并行分支可能一次产生多个自动任务）；最多循环 50 次防死循环。
     * 对外公开：子流程办结恢复父任务、超时自动处理后也需要继续推进。
     */
    public void autoAdvance(Approval approval) {
        if (approval.getFlowInstanceId() == null) return;
        for (int i = 0; i < 50; i++) {
            List<FlowTask> tasks = flowQueryMapper.findTasksByInstanceId(approval.getFlowInstanceId());
            if (tasks.isEmpty()) return;
            boolean acted = false;
            for (FlowTask task : tasks) {
                FlowStepDto step = flowService.findAnyStepByNodeCode(approval, task.getNodeCode());
                if (step == null) step = flowService.findStepByNodeCode(approval, task.getNodeCode());
                if (step == null) {
                    // 解析不到步骤的合成节点（如包容空分支的自动跳过节点）：按空办理人处理
                    taskService.skip(task.getId(), FlowParams.build()
                            .skipType("PASS").ignore(true).handler("system").message("自动跳过"));
                    acted = true;
                    break;
                }
                // 自动节点：先执行节点动作，再自动通过；子流程等待时挂起
                if (flowService.isAutoKind(step.getKind())) {
                    if ("SUBFLOW".equals(step.getKind())
                            && autoNodeExecutor.isWaitingSubflow(approval.getFlowInstanceId(), task.getId())) {
                        continue;
                    }
                    String result = autoNodeExecutor.execute(approval, step, task.getId());
                    if ("WAITING".equals(result)) continue;
                    taskService.skip(task.getId(), FlowParams.build()
                            .skipType("PASS").ignore(true).handler("system")
                            .message("自动节点已执行：" + step.getName()));
                    acted = true;
                    break;
                }
                if ("APPROVER".equals(step.getKind())
                        && "AUTO_REJECT".equals(step.getApprovalType())) {
                    taskService.termination(task.getId(), FlowParams.build()
                            .ignore(true).handler("system").message("自动驳回")
                            .flowStatus(FlowStatus.REJECT.getKey()));
                    return; // 流程已结束
                }
                if ("APPROVER".equals(step.getKind())
                        && "AUTO_PASS".equals(step.getApprovalType())) {
                    taskService.skip(task.getId(), FlowParams.build()
                            .skipType("PASS").ignore(true).handler("system").message("自动通过"));
                    acted = true;
                    break;
                }
                List<String> handlers = flowQueryMapper.findHandlersByTaskId(task.getId());
                if (handlers.isEmpty()) {
                    if ("TO_ADMIN".equals(step.getEmptyHandler())) {
                        List<User> admins = userMapper.findByRole(Role.ADMIN);
                        if (admins.isEmpty()) {
                            throw new IllegalStateException("节点【"
                                    + (step.getName() == null ? task.getNodeCode() : step.getName())
                                    + "】无办理人且无可用管理员");
                        }
                        flowQueryMapper.assignHandler(task.getId(), String.valueOf(admins.get(0).getId()));
                        continue; // 转交后任务变为可办理，不再自动处理
                    }
                    // SKIP（默认）：自动通过
                    taskService.skip(task.getId(), FlowParams.build()
                            .skipType("PASS").ignore(true).handler("system").message("办理人为空，自动跳过"));
                    acted = true;
                    break;
                }
                // 自动审批规则：办理人与发起人/上一环节相同 → 自动通过
                if (shouldAutoSkipByRules(approval, task, handlers)) {
                    taskService.skip(task.getId(), FlowParams.build()
                            .skipType("PASS").ignore(true).handler("system")
                            .message("自动审批规则：与发起人/上一环节办理人相同，自动通过"));
                    acted = true;
                    break;
                }
            }
            if (!acted) return;
        }
    }

    /**
     * 自动审批规则判定：发起人合并（办理人含申请人）/ 相邻合并（办理人含上一环节办理人）/
     * 自动去重（办理人含任一已办理过的人）。
     */
    private boolean shouldAutoSkipByRules(Approval approval, FlowTask task, List<String> handlers) {
        FlowAutoApprovalDto rules = flowService.autoApprovalOf(approval);
        if (rules == null) return false;
        if (rules.isMergeInitiator()) {
            Long applicantUserId = applicantUserId(approval);
            if (applicantUserId != null && handlers.contains(String.valueOf(applicantUserId))) return true;
        }
        if (rules.isMergeAdjacent() || rules.isDedupe()) {
            List<String> previous = previousHandlers(approval, task.getNodeCode(), rules.isDedupe());
            if (handlers.stream().anyMatch(previous::contains)) return true;
        }
        return false;
    }

    /** 申请人的系统用户 id（按 employeeId 关联账号）。 */
    private Long applicantUserId(Approval approval) {
        User u = userMapper.selectOne(new LambdaQueryWrapper<User>()
                .eq(User::getEmployeeId, approval.getApplicantId()));
        return u == null ? null : u.getId();
    }

    /**
     * 之前环节的办理人：相邻合并只取最近一个已完成环节的办理人；去重取全部已完成环节的办理人。
     * 同一节点的历史（如退回重走）不计入。
     */
    private List<String> previousHandlers(Approval approval, String currentNodeCode, boolean all) {
        if (approval.getFlowInstanceId() == null) return List.of();
        List<String> out = new ArrayList<>();
        List<FlowHisTask> history = flowQueryMapper.findHistoryByInstanceId(approval.getFlowInstanceId());
        for (int i = history.size() - 1; i >= 0; i--) {
            FlowHisTask h = history.get(i);
            if (h.getNodeCode() == null || h.getNodeCode().equals(currentNodeCode)) continue;
            if (StrUtil.isBlank(h.getApprover())) continue;
            out.add(h.getApprover());
            if (!all) break;
        }
        return out;
    }

    /** 启动后的收尾：自动推进（自动通过/驳回/空办理人）→ 重新读取实例并同步状态。 */
    private Approval afterStart(Approval approval, Instance instance) {
        autoAdvance(approval);
        Instance fresh = insService.getById(instance.getId());
        Approval synced = syncFromInstance(approval, fresh == null ? instance : fresh);
        // 钉钉通知：流程启动，给当前环节审批人建待办（失败不影响提交本身，钩子内部已捕获异常）。
        dingTalkHook.notifyOnFlowStarted(synced);
        return synced;
    }

    /** 通过/办理后的公共收尾：同步状态 → 节点完成时触发抄送 → 自动推进 → 重新同步。 */
    private Approval afterTaskDone(Approval approval, String completedNodeCode, Instance instance) {
        Approval updated = syncFromInstance(approval, instance);
        // 该节点已完成（当前任务已不在此节点）时触发抄送；会签未完成时不触发
        if (!"APPROVED".equals(updated.getStatus()) && !"REJECTED".equals(updated.getStatus())
                && !"CANCELLED".equals(updated.getStatus())) {
            FlowTask now = currentTask(updated);
            if (now == null || !completedNodeCode.equals(now.getNodeCode())) {
                flowService.notifyCcAfterNode(updated, completedNodeCode);
            }
        }
        autoAdvance(updated);
        Instance fresh = insService.getById(updated.getFlowInstanceId());
        if (fresh != null) updated = syncFromInstance(updated, fresh);
        // 钉钉通知：完成旧环节待办；流程继续时给新环节建待办，完结时给申请人发 OA 通知。
        dingTalkHook.notifyOnTaskDone(updated, completedNodeCode);
        return updated;
    }

    /** 给申请单填充当前待办任务 id（前端展示用，审批操作本身按申请单 id 调，不依赖它）。 */
    void fillTaskId(Approval approval) {
        FlowTask task = currentTask(approval);
        approval.setTaskId(task == null ? null : task.getId());
    }

    /** 按引擎返回的实例状态同步 Approval（监听器已处理业务副作用，这里只同步状态字段）。 */
    Approval syncFromInstance(Approval approval, Instance instance) {
        String flowStatus = instance.getFlowStatus();
        if (FlowStatus.FINISHED.getKey().equals(flowStatus)) {
            approval.setStatus("APPROVED");
            approval.setCurrentStep("DONE");
        } else if (FlowStatus.REJECT.getKey().equals(flowStatus)) {
            approval.setStatus("REJECTED");
            approval.setCurrentStep("DONE");
        } else if (FlowStatus.CANCEL.getKey().equals(flowStatus)) {
            approval.setStatus("CANCELLED");
            approval.setCurrentStep("DONE");
        } else if (FlowStatus.APPROVAL.getKey().equals(flowStatus)) {
            // 还在审批中：同步到当前待办节点
            FlowTask task = currentTask(approval);
            if (task != null) {
                approval.setStatus("PENDING_" + task.getNodeCode());
                approval.setCurrentStep(task.getNodeCode());
            } else {
                approval.setStatus("PENDING");
                approval.setCurrentStep("PENDING");
            }
        }
        approval.setUpdatedAt(LocalDateTime.now());
        Db.save(approvalMapper, approval);
        fillTaskId(approval);
        fillStepName(approval);
        return approval;
    }

    /** 校验当前登录人是不是指定待办任务的审批/办理人：以该任务的办理人（flow_user）为准。 */
    void checkStepApprover(Approval approval, FlowTask task, CurrentUser me) {
        List<String> handlers = flowQueryMapper.findHandlersByTaskId(task.getId());
        if (handlers.contains(String.valueOf(me.userId()))) return;
        // ADMIN 代行：仅当该节点是 HR 角色节点（与旧版“人事步骤 ADMIN 可代行”一致）
        if (me.isAdmin()) {
            FlowStepDto step = flowService.findStepByNodeCode(approval, task.getNodeCode());
            if (step != null && "ROLE".equals(step.getRuleType()) && "HR".equals(step.getRole())) return;
        }
        throw new ForbiddenException("你不是当前环节的审批人");
    }

    /** 给申请单填充当前环节展示名（前端展示用）。 */
    void fillStepName(Approval approval) {
        if ("DONE".equals(approval.getCurrentStep())) {
            approval.setCurrentStepName("已完结");
            return;
        }
        // 旧版两步流程遗留的状态值
        if ("DEPT".equals(approval.getCurrentStep())) {
            approval.setCurrentStepName("部门负责人审批");
            return;
        }
        if ("HR".equals(approval.getCurrentStep())) {
            approval.setCurrentStepName("人事审批");
            return;
        }
        if (approval.getFlowInstanceId() == null) {
            approval.setCurrentStepName(approval.getCurrentStep());
            return;
        }
        FlowStepDto step = flowService.findStepByNodeCode(approval, approval.getCurrentStep());
        approval.setCurrentStepName(step != null ? step.getName() : approval.getCurrentStep());
    }

    /**
     * 最终批准前校验假期余额（仅 LEAVE 请假）：needBalance 的类型才校验，不足则拒绝批准，流程不推进。
     * 年假保持原有文案与行为（查旧 holiday_balances 的 annualRemaining）；
     * 其他类型查通用 leave_balances 的剩余。
     */
    void checkLeaveBalance(Approval approval) {
        LeaveRecord leave = null;
        if (approval.getLeaveId() != null) leave = leaveMapper.selectById(approval.getLeaveId());
        if (leave == null) {
            List<LeaveRecord> linked = leaveMapper.findByApprovalId(approval.getId());
            if (!linked.isEmpty()) leave = linked.get(0);
        }
        if (leave == null) return;
        if ("ANNUAL".equals(leave.getType())) {
            var balance = holidayService.getOrCreate(leave.getEmployeeId(), leave.getStartDate().getYear());
            if (balance.getAnnualRemaining() < leave.getHours()) {
                throw new IllegalStateException("年假余额不足：剩余 " + balance.getAnnualRemaining()
                        + " 小时，本次需 " + leave.getHours() + " 小时，无法批准");
            }
            return;
        }
        com.attendance.model.LeaveType type = leaveTypeService.findByCode(leave.getType());
        if (type == null || !type.isNeedBalance()) return;
        var balance = holidayService.getOrCreateBalance(leave.getEmployeeId(), leave.getType(),
                leave.getStartDate().getYear());
        if (balance.getRemainingHours() < leave.getHours()) {
            throw new IllegalStateException("【" + type.getName() + "】余额不足：剩余 "
                    + balance.getRemainingHours() + " 小时，本次需 " + leave.getHours() + " 小时，无法批准");
        }
    }

    /** 当前登录账号对应的员工档案。 */
    Employee resolveApplicant(CurrentUser me) {
        if (me.employeeId() != null) {
            Employee e = employeeMapper.selectById(me.employeeId());
            if (e != null) return e;
        }
        java.util.Optional<Employee> byUserid = employeeMapper.findByUserid(me.username());
        if (byUserid.isPresent()) return byUserid.get();
        if (StrUtil.isNotBlank(me.department())) {
            List<Employee> inDept = employeeMapper.findByDeptName(me.department());
            if (!inDept.isEmpty()) return inDept.get(0);
        }
        throw new IllegalStateException("当前账号未关联员工档案（employeeId/用户名/部门都匹配不到员工），无法提交申请");
    }

    /** 详情可见性：申请人本人、申请人部门负责人、HR、ADMIN、当前待办办理人（转办/加签后也可见）可见。 */
    void assertVisible(Approval approval, CurrentUser me) {
        if (me.isAdmin() || me.isHr()) return;
        if (approval.getFlowInstanceId() != null) {
            for (FlowTask t : flowQueryMapper.findTasksByInstanceId(approval.getFlowInstanceId())) {
                if (flowQueryMapper.findHandlersByTaskId(t.getId())
                        .contains(String.valueOf(me.userId()))) return;
            }
        }
        Employee applicant = resolveApplicant(me);
        if (approval.getApplicantId().equals(applicant.getId())) return;
        if (me.isDeptManager() && approval.getDeptName().equals(me.department())) return;
        throw new ForbiddenException("无权查看该申请单");
    }

    static String nodeCodeToStep(String nodeCode) {
        return switch (nodeCode == null ? "" : nodeCode) {
            case "dept" -> "DEPT";
            case "hr" -> "HR";
            case "start" -> "SUBMIT";
            default -> nodeCode;
        };
    }

    /** 历史任务的审批结论：按 skipType/flowStatus 翻译。 */
    static String decisionOf(FlowHisTask h) {
        if ("REJECT".equals(h.getSkipType())) return "REJECTED";
        if (FlowStatus.REJECT.getKey().equals(h.getFlowStatus())) return "REJECTED";
        if (FlowStatus.CANCEL.getKey().equals(h.getFlowStatus())
                || FlowStatus.TERMINATE.getKey().equals(h.getFlowStatus())) return "REJECTED";
        if ("PASS".equals(h.getSkipType())) return "APPROVED";
        return h.getSkipType() == null ? "" : h.getSkipType();
    }

    /** 历史任务的 approver 是 userId 字符串，转成姓名展示。 */
    String approverName(String approver) {
        if (StrUtil.isBlank(approver)) return "";
        try {
            User u = userMapper.selectById(Long.valueOf(approver));
            if (u != null) return StrUtil.isBlank(u.getDisplayName()) ? u.getUsername() : u.getDisplayName();
        } catch (NumberFormatException ignored) {
        }
        return approver;
    }
}
