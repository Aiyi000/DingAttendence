package com.attendance.service;

import com.attendance.model.*;
import com.attendance.mapper.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

/** 每日核对服务：排班 + 打卡 + 请假 -> 正常 / 异常。 */
@Service
public class AttendanceCheckService {
    private final ScheduleMapper scheduleRepo;
    private final AttendanceRecordMapper recordRepo;
    private final LeaveMapper leaveRepo;
    private final DailyCheckMapper checkRepo;
    private final ShiftService shiftService;
    private final AttendanceRecordProvider recordProvider;

    @Value("${attendance.check.late-tolerance-minutes:15}") private int lateTolerance;
    @Value("${attendance.check.early-tolerance-minutes:15}") private int earlyTolerance;

    AttendanceCheckService(ScheduleMapper s, AttendanceRecordMapper r, LeaveMapper l,
                           DailyCheckMapper c, ShiftService sh, AttendanceRecordProvider p) {
        this.scheduleRepo = s; this.recordRepo = r; this.leaveRepo = l; this.checkRepo = c;
        this.shiftService = sh; this.recordProvider = p;
    }

    /** 先用 Mock/钉钉 provider 同步当日打卡，再逐人核对。 */
    @Transactional
    public List<DailyCheckResult> runCheck(LocalDate date) {
        return runCheck(date, null);
    }

    /** 按部门核对：employeeIds 非空时只核对这些员工（部门负责人用）。 */
    @Transactional
    public List<DailyCheckResult> runCheck(LocalDate date, Set<Long> employeeIds) {
        try { recordProvider.fetchRecords(date); } catch (UnsupportedOperationException ignored) {}
        List<DailyCheckResult> out = new ArrayList<>();
        for (Schedule sch : scheduleRepo.findByWorkDate(date)) {
            if (employeeIds != null && !employeeIds.contains(sch.getEmployeeId())) continue;
            DailyCheckResult res = checkRepo.findByEmployeeIdAndWorkDate(sch.getEmployeeId(), date)
                    .orElseGet(DailyCheckResult::new);
            res.setEmployeeId(sch.getEmployeeId()); res.setWorkDate(date);
            res.setScheduledHours(sch.getScheduledHours());
            // 1. 已批准请假覆盖当天 -> 正常（请假）
            List<LeaveRecord> leaves = leaveRepo.findApprovedOnDate(sch.getEmployeeId(), date);
            if (!leaves.isEmpty()) {
                res.setStatus("NORMAL");
                res.setReason("请假（" + leaveTypeName(leaves.get(0).getType()) + "）");
                res.setActualHours(0);
                res.prepareForSave(); Db.save(checkRepo, res); out.add(res); continue;
            }
            // 2. 逐段核对：每段单独匹配上班/下班打卡（多段班次一天打 2×段数次卡）；
            // 无打卡记录时 SegmentCheck 返回缺勤。
            Optional<AttendanceRecord> recOpt = recordRepo.findByEmployeeIdAndWorkDate(sch.getEmployeeId(), date);
            List<SegmentCheck.SegDef> defs;
            if (sch.getShiftId() != null) {
                Shift shift = shiftService.getOrNull(sch.getShiftId());
                defs = shift == null ? SegmentCheck.singleSegment(sch.getStartTime(), sch.getEndTime())
                        : SegmentCheck.segmentsOf(shift);
            } else {
                defs = SegmentCheck.singleSegment(sch.getStartTime(), sch.getEndTime());
            }
            List<LocalTime> punches = recOpt.map(AttendanceRecord::getPunches).orElse(List.of());
            SegmentCheck.DayResult verdict = SegmentCheck.evaluate(defs, punches, date, lateTolerance, earlyTolerance);
            res.setStatus(verdict.status());
            res.setReason(verdict.reason());
            res.setActualHours(verdict.actualHours());
            res.setSegmentDetails(SegmentCheck.toMaps(verdict.segments()));
            res.prepareForSave(); Db.save(checkRepo, res); out.add(res);
        }
        return out;
    }

    private String leaveTypeName(String t) {
        return switch (t == null ? "" : t) {
            case "ANNUAL" -> "年假"; case "SICK" -> "病假"; case "PERSONAL" -> "事假"; default -> "其他假";
        };
    }
}
