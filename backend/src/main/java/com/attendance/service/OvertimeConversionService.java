package com.attendance.service;

import cn.hutool.core.util.StrUtil;
import com.attendance.log.OperationLogService;
import com.attendance.mapper.CompOffGrantMapper;
import com.attendance.mapper.EmployeeMapper;
import com.attendance.mapper.OvertimeConversionMapper;
import com.attendance.mapper.UserMapper;
import com.attendance.model.CompOffGrant;
import com.attendance.model.Approval;
import com.attendance.model.Employee;
import com.attendance.model.LeaveBalance;
import com.attendance.model.LeaveType;
import com.attendance.model.OvertimeConversion;
import com.attendance.model.OvertimePolicy;
import com.attendance.model.Role;
import com.attendance.model.User;
import com.attendance.security.CurrentUser;
import com.attendance.security.ForbiddenException;
import com.attendance.workflow.FlowDefinitionService;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 加班转换服务：审批通过后按决策链决定加班小时的去向。
 * 决策链：流程级覆盖（overtime-approval 已发布定义的 overtimeConvertMode，非空且非 FOLLOW 时采用）
 * → 考勤组策略 → 默认 MANUAL。
 * 折算比例按加班子类型（WEEKDAY/WEEKEND/HOLIDAY）取考勤组策略对应比例，默认 1.0。
 */
@Service
public class OvertimeConversionService {
    private final OvertimeConversionMapper conversionMapper;
    private final CompOffGrantMapper grantMapper;
    private final EmployeeMapper employeeMapper;
    private final UserMapper userMapper;
    private final NotificationService notificationService;
    private final PermissionService permission;
    private final HolidayService holidayService;
    private final LeaveTypeService leaveTypeService;
    private final OvertimePolicyService policyService;
    private final FlowDefinitionService flowService;
    private final OperationLogService logService;

    OvertimeConversionService(OvertimeConversionMapper conversionMapper, CompOffGrantMapper grantMapper,
                              EmployeeMapper employeeMapper, UserMapper userMapper,
                              NotificationService notificationService, PermissionService permission,
                              HolidayService holidayService, LeaveTypeService leaveTypeService,
                              OvertimePolicyService policyService, FlowDefinitionService flowService,
                              OperationLogService logService) {
        this.conversionMapper = conversionMapper;
        this.grantMapper = grantMapper;
        this.employeeMapper = employeeMapper;
        this.userMapper = userMapper;
        this.notificationService = notificationService;
        this.permission = permission;
        this.holidayService = holidayService;
        this.leaveTypeService = leaveTypeService;
        this.policyService = policyService;
        this.flowService = flowService;
        this.logService = logService;
    }

    /** 某员工某申请单的有效转换方式：{mode, ratioWeekday, ratioWeekend, ratioHoliday}。 */
    public Map<String, Object> resolveEffectiveMode(Employee employee, Approval approval) {
        OvertimePolicy policy = policyService.getPolicy(employee == null ? null : employee.getGroupId());
        String mode = policy.getConvertMode();
        String override = approval == null ? null : flowService.overtimeConvertModeOf(approval);
        if (StrUtil.isNotBlank(override) && !"FOLLOW".equals(override)) {
            mode = override;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", mode);
        out.put("ratioWeekday", policy.getRatioWeekday());
        out.put("ratioWeekend", policy.getRatioWeekend());
        out.put("ratioHoliday", policy.getRatioHoliday());
        return out;
    }

    /** 加班审批通过后的转换处理：幂等（同一 approvalId 已有转换记录直接返回）。 */
    @Transactional
    public OvertimeConversion onOvertimeApproved(Approval approval) {
        OvertimeConversion existing = conversionMapper.findByApprovalId(approval.getId()).orElse(null);
        if (existing != null) return existing;
        Employee employee = employeeMapper.selectById(approval.getApplicantId());
        Map<String, Object> effective = resolveEffectiveMode(employee, approval);
        String mode = String.valueOf(effective.get("mode"));
        double ratio = OvertimePolicyService.ratioFor(
                policyService.getPolicy(employee == null ? null : employee.getGroupId()),
                approval.getSubType());
        LocalDateTime now = LocalDateTime.now();

        OvertimeConversion conv = new OvertimeConversion();
        conv.setApprovalId(approval.getId());
        conv.setEmployeeId(approval.getApplicantId());
        conv.setDeptName(approval.getDeptName());
        conv.setOvertimeDate(approval.getStartTime() == null ? null : approval.getStartTime().toLocalDate());
        conv.setOvertimeHours(approval.getDurationHours());
        conv.setSubType(approval.getSubType());
        conv.setRatioApplied(ratio);
        conv.setCreatedAt(now);
        conv.setUpdatedAt(now);

        switch (mode) {
            case "AUTO_COMP_OFF" -> {
                double compOffHours = approval.getDurationHours() * ratio;
                conv.setMode("COMP_OFF");
                conv.setStatus("DECIDED");
                conv.setCompOffHours(compOffHours);
                conv.setDecidedAt(now);
                conv.setExpiresAt(compOffExpireAt(now));
                Db.save(conversionMapper, conv);
                grantCompOff(conv, compOffHours, now);
                logService.log("加班转换", "自动转调休", "APPROVAL", String.valueOf(approval.getId()),
                        "加班自动转调休：" + approval.getApplicantName() + " " + approval.getDurationHours()
                                + " 小时 × " + ratio + " = " + compOffHours + " 小时调休",
                        approval.getDeptName());
            }
            case "AUTO_WORK_HOURS" -> {
                conv.setMode("WORK_HOURS");
                conv.setStatus("DECIDED");
                conv.setWorkHours(approval.getDurationHours());
                conv.setDecidedAt(now);
                Db.save(conversionMapper, conv);
                logService.log("加班转换", "自动转工时", "APPROVAL", String.valueOf(approval.getId()),
                        "加班自动转工时：" + approval.getApplicantName() + " " + approval.getDurationHours() + " 小时",
                        approval.getDeptName());
            }
            default -> { // MANUAL：建 PENDING 记录，通知 HR 与该部门负责人人工处理
                conv.setMode("PENDING");
                conv.setStatus("PENDING");
                Db.save(conversionMapper, conv);
                List<Long> notifyIds = new ArrayList<>();
                for (User u : userMapper.findByRole(Role.HR)) {
                    if (u.isEnabled()) notifyIds.add(u.getId());
                }
                for (User u : userMapper.findByRoleAndDepartment(Role.DEPT_MANAGER, approval.getDeptName())) {
                    if (u.isEnabled() && !notifyIds.contains(u.getId())) notifyIds.add(u.getId());
                }
                notificationService.notifyUsers(notifyIds, "OVERTIME_CONVERT", "加班转换待处理",
                        approval.getApplicantName() + " 的加班申请已通过（"
                                + approval.getDurationHours() + " 小时），请处理转调休 / 转工时。",
                        approval.getId());
            }
        }
        return conv;
    }

    /**
     * 人工处理：仅 PENDING 可处理。compOffOvertimeHours / workOvertimeHours 为调用方
     * 传入的两段“加班小时”（未折算），两者之和须 ≈ 本次加班小时（误差 0.01）；
     * 调休部分按建单时记录的 ratio 折算后建 grant 并加余额。
     * 权限：ADMIN / HR 任意；DEPT_MANAGER 仅当 conversion.deptName 等于本人部门。
     */
    @Transactional
    public OvertimeConversion decide(Long id, String mode, Double compOffOvertimeHours, Double workOvertimeHours) {
        OvertimeConversion conv = conversionMapper.selectById(id);
        if (conv == null) throw new IllegalStateException("加班转换记录不存在：id=" + id);
        if (!"PENDING".equals(conv.getStatus())) throw new IllegalStateException("该转换记录已处理，不可重复处理");
        CurrentUser me = permission.me();
        if (!me.isAdmin() && !me.isHr()) {
            String scope = permission.deptScope();
            if (scope == null || !scope.equals(conv.getDeptName())) {
                throw new ForbiddenException("部门负责人只能处理本部门的加班转换");
            }
        }
        if (mode == null || (!"COMP_OFF".equals(mode) && !"WORK_HOURS".equals(mode) && !"SPLIT".equals(mode))) {
            throw new IllegalStateException("未知的转换方式：" + mode);
        }
        double compOffHours = compOffOvertimeHours == null ? 0 : compOffOvertimeHours;
        double workHours = workOvertimeHours == null ? 0 : workOvertimeHours;
        if (compOffHours < 0 || workHours < 0) throw new IllegalStateException("转换小时不能为负数");
        if (Math.abs(compOffHours + workHours - conv.getOvertimeHours()) > 0.01) {
            throw new IllegalStateException("两段小时之和（" + (compOffHours + workHours)
                    + "）与本次加班小时（" + conv.getOvertimeHours() + "）不一致");
        }
        if ("COMP_OFF".equals(mode) && workHours > 0) throw new IllegalStateException("全部转调休时转工时须为 0");
        if ("WORK_HOURS".equals(mode) && compOffHours > 0) throw new IllegalStateException("全部转工时时转调休须为 0");
        if ("SPLIT".equals(mode) && (compOffHours <= 0 || workHours <= 0)) {
            throw new IllegalStateException("拆分时两段小时都须大于 0");
        }
        double ratio = conv.getRatioApplied() == null ? 1 : conv.getRatioApplied();
        LocalDateTime now = LocalDateTime.now();
        conv.setMode(mode);
        conv.setStatus("DECIDED");
        conv.setCompOffHours(compOffHours * ratio);
        conv.setWorkHours(workHours);
        conv.setDecidedBy(me.userId());
        conv.setDecidedAt(now);
        if (compOffHours > 0) conv.setExpiresAt(compOffExpireAt(now));
        conv.setUpdatedAt(now);
        Db.save(conversionMapper, conv);
        if (compOffHours > 0) {
            grantCompOff(conv, compOffHours * ratio, now);
        }
        logService.log("加班转换", "人工处理加班转换", "APPROVAL", String.valueOf(conv.getApprovalId()),
                "加班转换已处理：" + mode + "（转调休 " + (compOffHours * ratio)
                        + " 小时，转工时 " + workHours + " 小时）", conv.getDeptName());
        return conv;
    }

    /** 调休部分落库：建 grant，并把折算后小时加进当年 COMP_OFF 余额（总额与剩余同增）。 */
    private void grantCompOff(OvertimeConversion conv, double compOffHours, LocalDateTime grantedAt) {
        LocalDateTime expiresAt = compOffExpireAt(grantedAt);
        CompOffGrant grant = new CompOffGrant();
        grant.setEmployeeId(conv.getEmployeeId());
        grant.setConversionId(conv.getId());
        grant.setApprovalId(conv.getApprovalId());
        grant.setTotalHours(compOffHours);
        grant.setRemainingHours(compOffHours);
        grant.setGrantedAt(grantedAt);
        grant.setExpiresAt(expiresAt);
        grant.setCreatedAt(grantedAt);
        Db.save(grantMapper, grant);
        LeaveBalance balance = holidayService.getOrCreateBalance(conv.getEmployeeId(), "COMP_OFF",
                grantedAt.getYear());
        balance.setTotalHours(balance.getTotalHours() + compOffHours);
        balance.setRemainingHours(balance.getRemainingHours() + compOffHours);
        balance.setUpdatedAt(LocalDateTime.now());
        holidayService.saveGenericBalance(balance);
    }

    /** 调休到期时间 = 转换时间 + COMP_OFF 类型 expireRule 的 months，默认 12 个月。 */
    public LocalDateTime compOffExpireAt(LocalDateTime from) {
        return from.plusMonths(compOffExpireMonths());
    }

    public int compOffExpireMonths() {
        LeaveType compOff = leaveTypeService.findByCode("COMP_OFF");
        if (compOff != null && StrUtil.isNotBlank(compOff.getExpireRule())) {
            Map<String, Object> rule = Jsons.read(compOff.getExpireRule(),
                    new TypeReference<Map<String, Object>>() {
                    });
            if (rule != null && rule.get("months") instanceof Number n) return n.intValue();
        }
        return 12;
    }

    /** 调休过期前提醒天数：COMP_OFF expireRule 的 notifyBeforeDays，默认 7 天。 */
    public int compOffNotifyBeforeDays() {
        LeaveType compOff = leaveTypeService.findByCode("COMP_OFF");
        if (compOff != null && StrUtil.isNotBlank(compOff.getExpireRule())) {
            Map<String, Object> rule = Jsons.read(compOff.getExpireRule(),
                    new TypeReference<Map<String, Object>>() {
                    });
            if (rule != null && rule.get("notifyBeforeDays") instanceof Number n) return n.intValue();
        }
        return 7;
    }
}
