package com.attendance.service;

import com.attendance.mapper.OvertimePolicyMapper;
import com.attendance.model.Employee;
import com.attendance.model.OvertimePolicy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** 考勤组级加班策略服务：无记录时返回默认 MANUAL、三比例 1.0（不写库）。 */
@Service
public class OvertimePolicyService {
    private final OvertimePolicyMapper mapper;
    private final PermissionService permission;

    OvertimePolicyService(OvertimePolicyMapper mapper, PermissionService permission) {
        this.mapper = mapper;
        this.permission = permission;
    }

    /** 某考勤组的策略；无记录返回默认策略（MANUAL，三比例 1.0）。 */
    public OvertimePolicy getPolicy(String groupId) {
        if (groupId != null && !groupId.isBlank()) {
            OvertimePolicy p = mapper.findByGroupId(groupId).orElse(null);
            if (p != null) return p;
        }
        OvertimePolicy def = new OvertimePolicy();
        def.setGroupId(groupId);
        def.setConvertMode("MANUAL");
        def.setRatioWeekday(1);
        def.setRatioWeekend(1);
        def.setRatioHoliday(1);
        return def;
    }

    @Transactional
    public OvertimePolicy savePolicy(OvertimePolicy input) {
        if (input.getGroupId() == null || input.getGroupId().isBlank()) {
            throw new IllegalStateException("考勤组不能为空");
        }
        if (input.getConvertMode() == null || input.getConvertMode().isBlank()) {
            input.setConvertMode("MANUAL");
        }
        if (!"AUTO_COMP_OFF".equals(input.getConvertMode())
                && !"AUTO_WORK_HOURS".equals(input.getConvertMode())
                && !"MANUAL".equals(input.getConvertMode())) {
            throw new IllegalStateException("未知的转换方式：" + input.getConvertMode());
        }
        OvertimePolicy existing = mapper.findByGroupId(input.getGroupId()).orElse(null);
        OvertimePolicy policy = existing != null ? existing : new OvertimePolicy();
        policy.setGroupId(input.getGroupId());
        policy.setConvertMode(input.getConvertMode());
        policy.setRatioWeekday(input.getRatioWeekday());
        policy.setRatioWeekend(input.getRatioWeekend());
        policy.setRatioHoliday(input.getRatioHoliday());
        policy.setUpdatedBy(permission.me().userId());
        policy.setUpdatedAt(LocalDateTime.now());
        Db.save(mapper, policy);
        return policy;
    }

    /** 某员工的有效策略：{mode, ratioWeekday, ratioWeekend, ratioHoliday}。 */
    public Map<String, Object> effectiveFor(Employee employee) {
        OvertimePolicy policy = getPolicy(employee == null ? null : employee.getGroupId());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", policy.getConvertMode());
        out.put("ratioWeekday", policy.getRatioWeekday());
        out.put("ratioWeekend", policy.getRatioWeekend());
        out.put("ratioHoliday", policy.getRatioHoliday());
        return out;
    }

    /** 按加班子类型取折算比例：WEEKDAY 工作日 / WEEKEND 周末 / HOLIDAY 节假日，默认 1.0。 */
    public static double ratioFor(OvertimePolicy policy, String subType) {
        if (policy == null) return 1;
        return switch (subType == null ? "" : subType) {
            case "WEEKEND" -> policy.getRatioWeekend();
            case "HOLIDAY" -> policy.getRatioHoliday();
            default -> policy.getRatioWeekday();
        };
    }
}
