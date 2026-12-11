package com.attendance.controller;

import com.attendance.log.OperationLog;
import com.attendance.mapper.AttendanceGroupMapper;
import com.attendance.mapper.EmployeeMapper;
import com.attendance.model.AttendanceGroup;
import com.attendance.model.Employee;
import com.attendance.model.OvertimePolicy;
import com.attendance.service.OvertimePolicyService;
import com.attendance.service.PermissionService;
import com.attendance.workflow.FlowDefinitionDto;
import com.attendance.workflow.FlowDefinitionService;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 考勤组加班策略：列表公开给登录用户；配置仅 ADMIN/HR。 */
@RestController
@RequestMapping("/api/overtime-policies")
public class OvertimePolicyController {
    private final AttendanceGroupMapper groupMapper;
    private final OvertimePolicyService policyService;
    private final EmployeeMapper employeeMapper;
    private final PermissionService permission;
    private final FlowDefinitionService flowService;

    OvertimePolicyController(AttendanceGroupMapper groupMapper, OvertimePolicyService policyService,
                             EmployeeMapper employeeMapper, PermissionService permission,
                             FlowDefinitionService flowService) {
        this.groupMapper = groupMapper;
        this.policyService = policyService;
        this.employeeMapper = employeeMapper;
        this.permission = permission;
        this.flowService = flowService;
    }

    /** 全部考勤组 + 策略：无策略的组返回默认 MANUAL。 */
    @GetMapping
    public List<Map<String, Object>> list() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (AttendanceGroup g : groupMapper.selectList(null)) {
            OvertimePolicy p = policyService.getPolicy(g.getGroupId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("groupId", g.getGroupId());
            m.put("groupName", g.getName());
            m.put("deptName", g.getDeptName());
            m.put("convertMode", p.getConvertMode());
            m.put("ratioWeekday", p.getRatioWeekday());
            m.put("ratioWeekend", p.getRatioWeekend());
            m.put("ratioHoliday", p.getRatioHoliday());
            out.add(m);
        }
        return out;
    }

    /** 当前登录员工的有效策略（移动端提示用）：{mode, ratioWeekday, ratioWeekend, ratioHoliday, source}。 */
    @GetMapping("/effective")
    public Map<String, Object> effective() {
        Employee employee = null;
        try {
            var me = permission.me();
            if (me.employeeId() != null) employee = employeeMapper.selectById(me.employeeId());
            if (employee == null) employee = employeeMapper.findByUserid(me.username()).orElse(null);
        } catch (Exception ignored) {
            // 未关联员工档案时返回全局默认
        }
        Map<String, Object> out = new LinkedHashMap<>(policyService.effectiveFor(employee));
        String source = "DEFAULT";
        FlowDefinitionDto overtimeDef = flowService.getByFlowCode("overtime-approval");
        String override = overtimeDef == null ? null : overtimeDef.getOvertimeConvertMode();
        if (override != null && !override.isBlank() && !"FOLLOW".equals(override)) {
            out.put("mode", override);
            source = "FLOW_OVERRIDE";
        } else if (employee != null && employee.getGroupId() != null && !employee.getGroupId().isBlank()) {
            source = "GROUP";
        }
        out.put("source", source);
        return out;
    }

    @PutMapping("/{groupId}")
    @OperationLog(module = "加班策略", action = "配置考勤组加班策略", detail = "配置考勤组 {0} 的加班策略")
    public OvertimePolicy update(@PathVariable("groupId") String groupId,
                                 @RequestBody OvertimePolicy input) {
        permission.requireAdminOrHr();
        input.setGroupId(groupId);
        return policyService.savePolicy(input);
    }
}
