package com.attendance.workflow;

import cn.hutool.core.util.StrUtil;
import com.attendance.log.OperationLogService;
import com.attendance.mapper.ApprovalMapper;
import com.attendance.mapper.AttendanceRecordMapper;
import com.attendance.mapper.FlowDataRecordMapper;
import com.attendance.mapper.LeaveMapper;
import com.attendance.model.Approval;
import com.attendance.model.AttendanceRecord;
import com.attendance.model.FlowDataRecord;
import com.attendance.model.LeaveRecord;
import com.attendance.service.ApprovalService;
import com.attendance.service.AttendanceCheckService;
import com.attendance.service.Db;
import com.attendance.service.HolidayService;
import com.attendance.service.Jsons;
import com.attendance.service.OvertimeConversionService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.core.type.TypeReference;
import org.dromara.warm.flow.core.FlowEngine;
import org.dromara.warm.flow.core.dto.FlowParams;
import org.dromara.warm.flow.core.enums.FlowStatus;
import org.dromara.warm.flow.core.listener.GlobalListener;
import org.dromara.warm.flow.core.listener.ListenerVariable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * WarmFlow 全局完成监听器：流程实例走到终态时执行业务副作用。
 *
 * 触发时机：WarmFlow 在任务完成（skip/termination）且实例状态已更新后
 * 调 finish()，此时 instance.getFlowStatus() 已是最终状态：
 * - FINISHED（8）：人事通过，流程完成。LEAVE：请假单变 APPROVED 并扣假期余额；
 *   MAKEUP：把补卡时间写回当天打卡记录并重算当天核对；OVERTIME/TRIP：仅记日志。
 * - REJECT（9）：任一步驳回，流程结束。请假单（若已建）变 REJECTED。
 * - CANCEL（6）：申请人撤销。请假单（若已建）变 CANCELLED。
 * 其他中间状态（APPROVAL 等）不处理。幂等：以 Approval.status 为 guard，
 * 同一单据重复触发时直接返回，不会重复扣余额、重复写卡。
 *
 * 注意：本类故意不写无参构造器（与 AttendancePermissionHandler 同理），
 * WarmFlow 回退到 Spring Bean 时构造注入的依赖才可用。
 */
@Component
public class AttendanceFlowListener implements GlobalListener {
    private static final Logger log = LoggerFactory.getLogger(AttendanceFlowListener.class);
    private final ApprovalMapper approvalMapper;
    private final LeaveMapper leaveMapper;
    private final AttendanceRecordMapper recordMapper;
    private final HolidayService holidayService;
    private final AttendanceCheckService checkService;
    private final OperationLogService logService;
    private final FlowDefinitionService flowService;
    private final FlowDataRecordMapper dataRecordMapper;
    private final ApprovalService approvalService;
    private final OvertimeConversionService overtimeConversionService;

    public AttendanceFlowListener(ApprovalMapper approvalMapper, LeaveMapper leaveMapper,
                                  AttendanceRecordMapper recordMapper, HolidayService holidayService,
                                  AttendanceCheckService checkService, OperationLogService logService,
                                  FlowDefinitionService flowService, FlowDataRecordMapper dataRecordMapper,
                                  ApprovalService approvalService,
                                  OvertimeConversionService overtimeConversionService) {
        this.approvalMapper = approvalMapper; this.leaveMapper = leaveMapper;
        this.recordMapper = recordMapper; this.holidayService = holidayService;
        this.checkService = checkService; this.logService = logService;
        this.flowService = flowService; this.dataRecordMapper = dataRecordMapper;
        this.approvalService = approvalService;
        this.overtimeConversionService = overtimeConversionService;
    }

    @Override
    public void finish(ListenerVariable variable) {
        if (variable == null || variable.getInstance() == null) return;
        String flowStatus = variable.getInstance().getFlowStatus();
        if (!FlowStatus.FINISHED.getKey().equals(flowStatus)
                && !FlowStatus.REJECT.getKey().equals(flowStatus)
                && !FlowStatus.CANCEL.getKey().equals(flowStatus)) {
            return; // 中间环节完成，不做终态处理
        }
        String businessId = variable.getInstance().getBusinessId();
        if (StrUtil.isBlank(businessId) || !businessId.matches("\\d+")) return;
        Approval approval = approvalMapper.selectById(Long.valueOf(businessId));
        if (approval == null) return;

        if (FlowStatus.FINISHED.getKey().equals(flowStatus)) {
            if ("APPROVED".equals(approval.getStatus())) return;
            applyApprovalEffects(approval);
            // 流程结束时触发 after=end 的抄送
            flowService.notifyCcAtEnd(approval);
            approval.setStatus("APPROVED");
            approval.setCurrentStep("DONE");
            approval.setUpdatedAt(LocalDateTime.now());
            Db.save(approvalMapper, approval);
            logService.log("审批", "审批通过（流程完成）", "APPROVAL", String.valueOf(approval.getId()),
                    "申请单已通过：" + approval.getApplicantName() + " " + typeName(approval.getType())
                            + "（" + approval.getSubType() + "）", approval.getDeptName());
        } else if (FlowStatus.REJECT.getKey().equals(flowStatus)) {
            if ("REJECTED".equals(approval.getStatus())) return;
            rejectLinkedLeave(approval);
            approval.setStatus("REJECTED");
            approval.setCurrentStep("DONE");
            approval.setUpdatedAt(LocalDateTime.now());
            Db.save(approvalMapper, approval);
            logService.log("审批", "审批驳回（流程结束）", "APPROVAL", String.valueOf(approval.getId()),
                    "申请单被驳回：" + approval.getApplicantName() + " " + typeName(approval.getType()),
                    approval.getDeptName());
        } else {
            if ("CANCELLED".equals(approval.getStatus())) return;
            cancelLinkedLeave(approval);
            approval.setStatus("CANCELLED");
            approval.setCurrentStep("DONE");
            approval.setUpdatedAt(LocalDateTime.now());
            Db.save(approvalMapper, approval);
            logService.log("审批", "撤销申请", "APPROVAL", String.valueOf(approval.getId()),
                    "申请单已撤销：" + approval.getApplicantName() + " " + typeName(approval.getType()),
                    approval.getDeptName());
        }
        // 子流程办结：恢复等待该子流程的父流程任务（waitForChild=true 时父任务挂起）
        resumeWaitingParents(variable.getInstance().getId(), flowStatus);
    }

    /**
     * 子流程办结后恢复父流程：找到 recordKey=subflow-wait:&lt;子实例 id&gt; 的等待记录，
     * 把父任务自动通过（子流程已办结，继续父流程），删除等待记录，再自动推进父流程后续自动节点。
     * 子流程被驳回/撤销时父流程同样继续（子流程结果不阻塞父流程，只在日志里注明）。
     */
    private void resumeWaitingParents(Long childInstanceId, String flowStatus) {
        if (childInstanceId == null) return;
        List<FlowDataRecord> waits = dataRecordMapper.selectList(new LambdaQueryWrapper<FlowDataRecord>()
                .eq(FlowDataRecord::getRecordKey, "subflow-wait:" + childInstanceId));
        for (FlowDataRecord w : waits) {
            try {
                Map<String, Object> data = Jsons.read(w.getDataJson(),
                        new TypeReference<Map<String, Object>>() {
                        });
                Object pt = data == null ? null : data.get("parentTaskId");
                Object pi = data == null ? null : data.get("parentInstanceId");
                if (pt == null || pi == null) continue;
                Long parentTaskId = Long.valueOf(String.valueOf(pt));
                Long parentInstanceId = Long.valueOf(String.valueOf(pi));
                FlowEngine.taskService().skip(parentTaskId, FlowParams.build()
                        .skipType("PASS").ignore(true).handler("system")
                        .message("子流程已办结（" + flowStatusText(flowStatus) + "），继续父流程"));
                dataRecordMapper.deleteById(w.getId());
                Approval parent = approvalMapper.selectOne(new LambdaQueryWrapper<Approval>()
                        .eq(Approval::getFlowInstanceId, parentInstanceId));
                if (parent != null) {
                    approvalService.autoAdvance(parent);
                    logService.log("系统", "子流程", "APPROVAL", String.valueOf(parent.getId()),
                            "子流程已办结（" + flowStatusText(flowStatus) + "），父流程继续",
                            parent.getDeptName());
                }
            } catch (Exception ignored) {
                // 单个父任务恢复失败不影响其他
            }
        }
    }

    private static String flowStatusText(String flowStatus) {
        return switch (flowStatus == null ? "" : flowStatus) {
            case "8" -> "已通过";
            case "9" -> "已驳回";
            case "6" -> "已撤销";
            default -> flowStatus;
        };
    }

    /** 流程完成时的业务副作用：请假扣余额、补卡写回打卡记录、加班转调休/转工时。 */
    private void applyApprovalEffects(Approval approval) {
        if ("LEAVE".equals(approval.getType())) {
            applyLeaveApproval(approval);
        } else if ("MAKEUP".equals(approval.getType())) {
            applyMakeupApproval(approval);
        } else if ("OVERTIME".equals(approval.getType())) {
            // 加班转换失败绝不能影响审批完成：只记 warn 日志（服务内部已幂等）。
            try {
                overtimeConversionService.onOvertimeApproved(approval);
            } catch (Exception e) {
                log.warn("加班转换失败（审批单 id={}，不影响审批完成）：{}",
                        approval.getId(), e.getMessage(), e);
            }
        }
        // TRIP：暂无自动副作用，只留审批记录
    }

    private void applyLeaveApproval(Approval approval) {
        LeaveRecord leave = null;
        if (approval.getLeaveId() != null) leave = leaveMapper.selectById(approval.getLeaveId());
        if (leave == null) {
            List<LeaveRecord> linked = leaveMapper.findByApprovalId(approval.getId());
            if (!linked.isEmpty()) leave = linked.get(0);
        }
        if (leave == null) {
            // 兜底：提交时没建单（旧数据）则现在建一条已批准的单
            leave = new LeaveRecord();
            leave.setEmployeeId(approval.getApplicantId());
            leave.setStartDate(approval.getStartTime().toLocalDate());
            leave.setEndDate(approval.getEndTime().toLocalDate());
            leave.setType(mapSubTypeToLeaveType(approval.getSubType()));
            leave.setHours(approval.getDurationHours());
            leave.setStatus("APPROVED");
            leave.setReason(approval.getReason());
            leave.setApprovalId(approval.getId());
            Db.save(leaveMapper, leave);
            approval.setLeaveId(leave.getId());
        } else {
            leave.setStatus("APPROVED");
            Db.save(leaveMapper, leave);
        }
        holidayService.deductOnApprove(leave);
        logService.log("假期余额", "扣减余额", "LEAVE", String.valueOf(leave.getId()),
                "批准请假扣减：" + approval.getApplicantName() + " " + leave.getType()
                        + " " + leave.getHours() + " 小时", approval.getDeptName());
    }

    /** 补卡批准：把补卡时间写回当天打卡记录，并重算当天核对。 */
    private void applyMakeupApproval(Approval approval) {
        if (approval.getMakeupDate() == null || approval.getPunchTime() == null) return;
        AttendanceRecord rec = recordMapper
                .findByEmployeeIdAndWorkDate(approval.getApplicantId(), approval.getMakeupDate())
                .orElse(null);
        if (rec == null) {
            rec = new AttendanceRecord();
            rec.setEmployeeId(approval.getApplicantId());
            rec.setWorkDate(approval.getMakeupDate());
            rec.setSource("MAKEUP");
        }
        List<LocalTime> punches = new ArrayList<>(rec.getPunches());
        if (!punches.contains(approval.getPunchTime())) punches.add(approval.getPunchTime());
        rec.setPunches(punches);
        rec.prepareForSave();
        Db.save(recordMapper, rec);
        // 补卡后重算当天的核对（缺卡变正常）
        checkService.runCheck(approval.getMakeupDate(), Set.of(approval.getApplicantId()));
        logService.log("审批", "补卡写回打卡记录", "APPROVAL", String.valueOf(approval.getId()),
                "补卡已写回：" + approval.getApplicantName() + " " + approval.getMakeupDate()
                        + " " + approval.getPunchTime(), approval.getDeptName());
    }

    private void rejectLinkedLeave(Approval approval) {
        setLinkedLeaveStatus(approval, "REJECTED");
    }

    private void cancelLinkedLeave(Approval approval) {
        setLinkedLeaveStatus(approval, "CANCELLED");
    }

    private void setLinkedLeaveStatus(Approval approval, String status) {
        LeaveRecord leave = null;
        if (approval.getLeaveId() != null) leave = leaveMapper.selectById(approval.getLeaveId());
        if (leave == null) {
            List<LeaveRecord> linked = leaveMapper.findByApprovalId(approval.getId());
            if (!linked.isEmpty()) leave = linked.get(0);
        }
        if (leave != null && "PENDING".equals(leave.getStatus())) {
            leave.setStatus(status);
            Db.save(leaveMapper, leave);
        }
    }

    /**
     * 请假子类型 -> LeaveRecord.type：旧四种保持原映射；新假期类型（婚假/产假/丧假/调休假等）
     * 的 code 直接透传（与 leave_types.code 一致），未知/空值归为 OTHER。历史数据按旧 code 直接映射。
     */
    public static String mapSubTypeToLeaveType(String subType) {
        return switch (subType == null ? "" : subType) {
            case "ANNUAL" -> "ANNUAL";
            case "SICK" -> "SICK";
            case "PERSONAL" -> "PERSONAL";
            case "", "OTHER" -> "OTHER";
            default -> subType;
        };
    }

    public static String typeName(String type) {
        return switch (type == null ? "" : type) {
            case "LEAVE" -> "请假";
            case "OVERTIME" -> "加班";
            case "TRIP" -> "出差";
            case "MAKEUP" -> "补卡";
            default -> type;
        };
    }
}
