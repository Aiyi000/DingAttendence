package com.attendance.service;

import com.attendance.model.AttendanceRecord;
import com.attendance.model.Employee;
import com.attendance.model.LeaveRecord;
import com.attendance.mapper.AttendanceRecordMapper;
import com.attendance.mapper.EmployeeMapper;
import com.attendance.mapper.LeaveMapper;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 真实钉钉打卡记录同步实现：基于“获取用户考勤数据”接口。
 *
 * 接口：POST /topapi/attendance/getupdatedata
 * 文档：https://open.dingtalk.com/document/development/obtain-the-attendance-update-data
 * （更新于 2026-06-23）。一次只查一个用户、一天，因此本实现按“本地员工 × 日期”
 * 逐个调用：body {userid, work_date}（表单提交，见 DingTalkAttendanceClient.getUpdateData）。
 *
 * 返回映射：
 * - result.attendance_result_list：check_type OnDuty 的 user_check_time 记为上班打卡，
 *   OffDuty 的记为下班打卡；time_result（Normal/Early/Late/SeriousLate/Absenteeism/NotSigned）
 *   由每日核对服务按排班重新判定，本处只存原始打卡时间，source 记为 DINGTALK。
 * - result.approve_list：biz_type=3（请假）的审批单转为本地 LeaveRecord（已批准），
 *   sub_type 年假→ANNUAL、病假→SICK，其余→PERSONAL；duration_unit 为 day 时小时数=天数×8，
 *   为 hour 时直接用 duration；已存在的同员工同起止同类型请假单不重复建，建后年假自动扣减余额。
 *
 * 权限：考勤数据读 qyapi_get_attendance_data。演示模式（dingtalk.mock-mode=true，
 * 默认）或 AppKey 仍是占位值时，本类拒绝调用，系统继续用 Mock provider。
 * 切换真实模式：application.properties 里 dingtalk.mock-mode=false 并填好 AppKey/AppSecret，
 * 然后把本类的 @Primary 注解打开（见下方注释），同时去掉 MockAttendanceRecordProvider 的 @Primary。
 */
// 如需把真实钉钉作为默认打卡来源，取消下面一行的注释，并去掉 MockAttendanceRecordProvider 的 @Primary：
// @Primary
@Component
public class DingTalkAttendanceRecordProvider implements AttendanceRecordProvider {
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final DingTalkAttendanceClient client;
    private final EmployeeMapper employeeMapper;
    private final AttendanceRecordMapper recordMapper;
    private final LeaveMapper leaveMapper;
    private final HolidayService holidayService;

    public DingTalkAttendanceRecordProvider(DingTalkAttendanceClient client,
                                           EmployeeMapper employeeMapper,
                                           AttendanceRecordMapper recordMapper,
                                           LeaveMapper leaveMapper,
                                           HolidayService holidayService) {
        this.client = client;
        this.employeeMapper = employeeMapper;
        this.recordMapper = recordMapper;
        this.leaveMapper = leaveMapper;
        this.holidayService = holidayService;
    }

    @Override
    @Transactional
    public List<AttendanceRecord> fetchRecords(LocalDate date) {
        if (client.isMockMode()) {
            throw new IllegalStateException(
                    "真实钉钉打卡同步未开启：dingtalk.mock-mode=true 或 AppKey 仍是占位值。"
                    + "请在“钉钉配置”页填好 AppKey/AppSecret 并把演示模式设为关闭，"
                    + "再把本类标记为 @Primary（并去掉 Mock 的 @Primary）。");
        }
        String token = client.token();
        List<AttendanceRecord> out = new ArrayList<>();
        int leavesCreated = 0;
        for (Employee e : employeeMapper.selectList(null)) {
            JsonNode resp = client.getUpdateData(token, e.getUserid(), date);
            if (resp == null || resp.path("errcode").asInt(-1) != 0) continue;
            JsonNode result = resp.path("result");
            out.addAll(mapAttendanceResults(e, date, result));
            leavesCreated += mapApproveList(e, result);
        }
        return out;
    }

    /** 同步一段日期范围（逐天调 fetchRecords；getupdatedata 一次只能查一天）。 */
    @Transactional
    public List<AttendanceRecord> fetchRecordsRange(LocalDate start, LocalDate end) {
        List<AttendanceRecord> out = new ArrayList<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            out.addAll(fetchRecords(d));
        }
        return out;
    }

    private List<AttendanceRecord> mapAttendanceResults(Employee e, LocalDate date, JsonNode result) {
        LocalTime checkIn = null, checkOut = null;
        for (JsonNode item : result.path("attendance_result_list")) {
            String time = item.path("user_check_time").asText("");
            if (time.isBlank()) continue;
            LocalTime t;
            try { t = LocalDateTime.parse(time, DATE_TIME).toLocalTime(); }
            catch (Exception ex) { continue; }
            if ("OnDuty".equals(item.path("check_type").asText(""))) {
                if (checkIn == null || t.isBefore(checkIn)) checkIn = t;
            } else if ("OffDuty".equals(item.path("check_type").asText(""))) {
                if (checkOut == null || t.isAfter(checkOut)) checkOut = t;
            }
        }
        // 全部打卡流水（多段班次一天多次打卡）：check_record_list 里的每次打卡都收进 punches，
        // 每日核对再按班次的段逐段匹配；attendance_result_list 为空时也用它兜底。
        List<LocalTime> punches = new ArrayList<>();
        for (JsonNode item : result.path("check_record_list")) {
            String time = item.path("user_check_time").asText("");
            if (time.isBlank()) continue;
            try { punches.add(LocalDateTime.parse(time, DATE_TIME).toLocalTime()); }
            catch (Exception ignored) { }
        }
        if (punches.isEmpty() && checkIn != null) punches.add(checkIn);
        if (punches.isEmpty() && checkOut != null) punches.add(checkOut);
        if (checkIn == null && checkOut == null) return List.of();
        AttendanceRecord rec = recordMapper.findByEmployeeIdAndWorkDate(e.getId(), date)
                .orElseGet(AttendanceRecord::new);
        rec.setEmployeeId(e.getId());
        rec.setWorkDate(date);
        if (checkIn != null) rec.setCheckIn(checkIn);
        if (checkOut != null) rec.setCheckOut(checkOut);
        if (!punches.isEmpty()) {
            rec.setPunches(punches);
            rec.setWorkHours(AttendanceRecord.pairHours(punches));
        } else if (rec.getCheckIn() != null && rec.getCheckOut() != null) {
            // 跨夜班下班打卡在次日凌晨（小于上班时间），工时加 24 小时
            long minutes = Duration.between(rec.getCheckIn(), rec.getCheckOut()).toMinutes();
            if (minutes < 0) minutes += 24 * 60;
            rec.setWorkHours(Math.round(minutes / 60.0 * 100.0) / 100.0);
        }
        rec.setSource("DINGTALK");
        rec.prepareForSave(); Db.save(recordMapper, rec); return List.of(rec);
    }

    /** approve_list 里 biz_type=3 的请假审批单转为本地已批准请假单；返回新建数量。 */
    private int mapApproveList(Employee e, JsonNode result) {
        int created = 0;
        for (JsonNode item : result.path("approve_list")) {
            if (item.path("biz_type").asInt(-1) != 3) continue; // 1 加班 / 2 出差外出 / 3 请假
            String subType = item.path("sub_type").asText("");
            String type = switch (subType) {
                case "年假" -> "ANNUAL";
                case "病假" -> "SICK";
                default -> "PERSONAL";
            };
            LocalDate begin = parseDate(item.path("begin_time").asText(""));
            LocalDate end = parseDate(item.path("end_time").asText(""));
            if (begin == null || end == null) continue;
            double duration = item.path("duration").asDouble(0);
            double hours = "day".equals(item.path("duration_unit").asText(""))
                    ? duration * 8.0 : duration;
            boolean exists = leaveMapper.findByEmployeeId(e.getId()).stream()
                    .anyMatch(l -> type.equals(l.getType())
                            && begin.equals(l.getStartDate()) && end.equals(l.getEndDate()));
            if (exists) continue;
            LeaveRecord leave = new LeaveRecord();
            leave.setEmployeeId(e.getId());
            leave.setStartDate(begin);
            leave.setEndDate(end);
            leave.setType(type);
            leave.setHours(hours);
            leave.setStatus("APPROVED");
            leave.setReason("钉钉审批同步：" + item.path("tag_name").asText("请假")
                    + "（" + subType + "）");
            Db.save(leaveMapper, leave);
            holidayService.deductOnApprove(leave);
            created++;
        }
        return created;
    }

    private LocalDate parseDate(String s) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDateTime.parse(s, DATE_TIME).toLocalDate(); } catch (Exception ignored) {}
        try { return LocalDate.parse(s, DATE); } catch (Exception ignored) {}
        try { return LocalDate.parse(s.substring(0, 10), DATE); } catch (Exception ignored) { return null; }
    }
}
