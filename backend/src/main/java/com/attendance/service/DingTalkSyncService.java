package com.attendance.service;

import com.attendance.model.Employee;
import com.attendance.model.HolidayBalance;
import com.attendance.model.LeaveRecord;
import com.attendance.mapper.EmployeeMapper;
import com.attendance.mapper.HolidayBalanceMapper;
import com.attendance.mapper.LeaveMapper;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * 钉钉同步编排服务：把 DingTalkAttendanceClient 的各接口接到本地业务上。
 * 真实模式（dingtalk.mock-mode=false 且 AppKey 已填）才调用钉钉；演示模式下
 * 请假状态同步与余额推送会直接报错说明原因。
 * 打卡同步（2026-12-04 起）：走 DingTalkAttendanceSyncService 的批量同步
 * （/attendance/list 主 + /attendance/listrecord 补明细，两阶段 + 单事务回滚），
 * 本类旧的逐人逐天 syncAttendanceRange 已删除；getupdatedata 的单人实现
 * （DingTalkAttendanceRecordProvider）保留作单人补查。
 * 配置：年假 leave_code 与 op-userid 来自 application.properties
 * （dingtalk.vacation.leave-code.annual / dingtalk.op-userid），改后需重启后端生效。
 */
@Service
public class DingTalkSyncService {
    private final DingTalkAttendanceClient client;
    private final EmployeeMapper employeeMapper;
    private final LeaveMapper leaveMapper;
    private final HolidayBalanceMapper balanceMapper;
    private final HolidayService holidayService;

    @Value("${dingtalk.vacation.leave-code.annual:YOUR_LEAVE_CODE}") private String annualLeaveCode;
    @Value("${dingtalk.op-userid:}") private String opUserid;

    public DingTalkSyncService(DingTalkAttendanceClient client,
                               EmployeeMapper employeeMapper,
                               LeaveMapper leaveMapper,
                               HolidayBalanceMapper balanceMapper,
                               HolidayService holidayService) {
        this.client = client;
        this.employeeMapper = employeeMapper;
        this.leaveMapper = leaveMapper;
        this.balanceMapper = balanceMapper;
        this.holidayService = holidayService;
    }

    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mockMode", client.isMockMode());
        m.put("configured", !client.isMockMode());
        m.put("provider", client.isMockMode() ? "MOCK（演示数据）" : "DINGTALK（真实钉钉）");
        m.put("note", client.isMockMode()
                ? "演示模式：打卡同步用本地演示数据；在 application.properties 里填好 AppKey/AppSecret 并关闭演示模式后可同步真实钉钉数据。"
                : "真实模式：打卡同步调钉钉 /attendance/list（批量）+ /attendance/listrecord（详情），每天 02:00 自动同步前 3 天。");
        return m;
    }

    private void requireRealMode() {
        if (client.isMockMode()) {
            throw new IllegalStateException(
                    "当前为演示模式，未调用真实钉钉接口。请在 application.properties 里填好 AppKey/AppSecret，"
                    + "并把演示模式设为关闭。");
        }
    }

    /**
     * 从钉钉查询请假状态并转为本地已批准请假单。
     * 接口：POST /topapi/attendance/getleavestatus（已核对-官方文档），
     * body {userid_list（逗号分隔，最多 100 人）, start_time/end_time（毫秒时间戳）, offset, size（最大 20）}，
     * 查询跨度最长 180 天。返回 leave_status[]：duration_unit percent_day/percent_hour，
     * duration_percent ×100（如 100=1 天）。注意该接口不返回请假子类型，
     * 同步生成的请假单类型统一记为 OTHER，小时数按 duration 折算（天×8 小时）。
     */
    @Transactional
    public Map<String, Object> syncLeaveStatus(LocalDate start, LocalDate end) {
        requireRealMode();
        String token = client.token();
        List<Employee> employees = employeeMapper.selectList(null);
        List<String> userids = employees.stream().map(Employee::getUserid).toList();
        long startMs = start.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        long endMs = end.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() - 1;
        int created = 0, checked = 0;
        for (int i = 0; i < userids.size(); i += 100) {
            List<String> batch = userids.subList(i, Math.min(i + 100, userids.size()));
            int offset = 0;
            while (true) {
                JsonNode resp = client.getLeaveStatus(token, batch, startMs, endMs, offset, 20);
                if (resp == null || resp.path("errcode").asInt(-1) != 0) break;
                JsonNode result = resp.path("result");
                for (JsonNode item : result.path("leave_status")) {
                    checked++;
                    created += mapLeaveStatus(item);
                }
                if (!result.path("has_more").asBoolean(false)) break;
                offset += 20;
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", "DINGTALK");
        m.put("start", start.toString());
        m.put("end", end.toString());
        m.put("checked", checked);
        m.put("leavesCreated", created);
        return m;
    }

    private int mapLeaveStatus(JsonNode item) {
        String userid = item.path("userid").asText("");
        if (userid.isBlank()) return 0;
        Employee e = employeeMapper.findByUserid(userid).orElse(null);
        if (e == null) return 0;
        long sMs = item.path("start_time").asLong(0);
        long eMs = item.path("end_time").asLong(0);
        if (sMs <= 0 || eMs <= 0) return 0;
        LocalDate begin = LocalDateTime.ofInstant(Instant.ofEpochMilli(sMs), ZoneId.systemDefault()).toLocalDate();
        LocalDate finish = LocalDateTime.ofInstant(Instant.ofEpochMilli(eMs), ZoneId.systemDefault()).toLocalDate();
        double percent = item.path("duration_percent").asDouble(0);
        double hours = "percent_day".equals(item.path("duration_unit").asText(""))
                ? percent / 100.0 * 8.0 : percent / 100.0;
        boolean exists = leaveMapper.findByEmployeeId(e.getId()).stream()
                .anyMatch(l -> "OTHER".equals(l.getType())
                        && begin.equals(l.getStartDate()) && finish.equals(l.getEndDate()));
        if (exists) return 0;
        LeaveRecord leave = new LeaveRecord();
        leave.setEmployeeId(e.getId());
        leave.setStartDate(begin);
        leave.setEndDate(finish);
        leave.setType("OTHER");
        leave.setHours(hours);
        leave.setStatus("APPROVED");
        leave.setReason("钉钉请假状态同步（getleavestatus，未区分请假子类型）");
        Db.save(leaveMapper, leave);
        return 1;
    }

    /**
     * 把本地剩余年假推送到钉钉。
     * 接口：POST /topapi/attendance/vacation/quota/update（已核对-官方文档），
     * 在现有余额上加/减，不影响已用额度。quota_num_per_day 以“百分天”计（1000=10 天），
     * 本方法按（钉钉当前余额未知，无法做差值）——因此推送语义为：把本地剩余年假天数
     * 作为“增加量”写入钉钉前，请先在钉钉侧确认当前余额；为避免误加，本方法要求
     * 配置 dingtalk.vacation.leave-code.annual（通过 API 创建假期规则时得到的 leave_code），
     * 且每次推送都返回钉钉原始结果供人工核对。只支持 API 创建的假期规则类型，
     * 不支持组织内置假期类型。
     */
    @Transactional
    public Map<String, Object> pushAnnualBalanceToDingTalk(int year) {
        requireRealMode();
        if (annualLeaveCode == null || annualLeaveCode.isBlank() || annualLeaveCode.equals("YOUR_LEAVE_CODE")) {
            throw new IllegalStateException(
                    "未配置钉钉年假 leave_code：请先在钉钉用“添加假期规则”接口创建年假规则，"
                    + "拿到 leave_code 后填到 application.properties 的 dingtalk.vacation.leave-code.annual。");
        }
        String token = client.token();
        String op = opUserid.isBlank() ? employeeMapper.selectList(null).stream().findFirst()
                .map(Employee::getUserid).orElse("") : opUserid;
        List<Map<String, Object>> quotas = new ArrayList<>();
        int pushed = 0;
        for (Employee e : employeeMapper.selectList(null)) {
            HolidayBalance b = holidayService.getOrCreate(e.getId(), year);
            Map<String, Object> q = new LinkedHashMap<>();
            q.put("userid", e.getUserid());
            q.put("leave_code", annualLeaveCode);
            q.put("quota_num_per_day", Math.round(b.getAnnualRemaining() / 8.0 * 100));
            quotas.add(q);
            pushed++;
        }
        Map<String, Object> body = Map.of("op_userid", op, "leave_quotas", quotas);
        JsonNode resp = client.updateVacationQuota(token, body);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", "DINGTALK");
        m.put("year", year);
        m.put("pushed", pushed);
        m.put("dingtalkResult", resp == null ? null : resp.toString());
        return m;
    }

    /**
     * 初始化钉钉侧假期余额（批量）。
     * 接口：POST /topapi/attendance/vacation/quota/init（已核对-官方文档）。
     * body 由调用方按文档传入 {op_userid, leave_quotas:[{userid, leave_code, start_time, end_time,
     * quota_num_per_day, quota_num_per_hour, reason}]}，本方法只做透传并返回钉钉原始结果。
     */
    public JsonNode initVacationQuota(Map<String, Object> body) {
        requireRealMode();
        return client.initVacationQuota(client.token(), body);
    }
}
