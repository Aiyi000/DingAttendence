package com.attendance.service;

import com.attendance.model.AttendanceRecord;
import com.attendance.model.Schedule;
import com.attendance.model.Shift;
import com.attendance.mapper.AttendanceRecordMapper;
import com.attendance.mapper.LeaveMapper;
import com.attendance.mapper.ScheduleMapper;
import com.attendance.service.ShiftService;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** 演示实现：按当天排班生成打卡记录（大部分准时，个别迟到/早退/缺勤，便于演示核对）。 */
@Primary
@Component
public class MockAttendanceRecordProvider implements AttendanceRecordProvider {
    private final ScheduleMapper scheduleMapper;
    private final AttendanceRecordMapper recordMapper;
    private final LeaveMapper leaveMapper;
    private final ShiftService shiftService;

    public MockAttendanceRecordProvider(ScheduleMapper s, AttendanceRecordMapper r, LeaveMapper l, ShiftService sh) {
        this.scheduleMapper = s; this.recordMapper = r; this.leaveMapper = l; this.shiftService = sh;
    }

    /**
     * 生成当天的演示打卡（纯生成，不写库；供钉钉每日同步的 mock 拉取阶段用，
     * 由同步服务的写阶段在同一个事务里统一入库，失败可整体回滚）。
     * 已批准请假的员工不生成；roll==0 的员工当天缺勤（不生成）。
     */
    public List<AttendanceRecord> generateRecords(LocalDate date) {
        List<AttendanceRecord> out = new ArrayList<>();
        Random random = new Random(date.toEpochDay());
        for (Schedule sch : scheduleMapper.findByWorkDate(date)) {
            // 当天已批准请假的员工不生成打卡记录
            if (!leaveMapper.findApprovedOnDate(sch.getEmployeeId(), date).isEmpty()) continue;
            // 按班次的段生成打卡：每段一对上下班卡（如普工班一天 4 次）
            List<SegmentCheck.SegDef> defs;
            if (sch.getShiftId() != null) {
                Shift shift = sch.getShiftId() == null ? null : shiftService.getOrNull(sch.getShiftId());
                defs = shift != null ? SegmentCheck.segmentsOf(shift)
                        : SegmentCheck.singleSegment(sch.getStartTime(), sch.getEndTime());
            } else {
                defs = SegmentCheck.singleSegment(sch.getStartTime(), sch.getEndTime());
            }
            int roll = random.nextInt(10);
            if (roll == 0) continue; // 缺勤：不生成打卡记录
            List<LocalTime> punches = new ArrayList<>();
            for (int i = 0; i < defs.size(); i++) {
                SegmentCheck.SegDef d = defs.get(i);
                LocalTime in = d.start().plusMinutes(random.nextInt(6));
                LocalTime outTime = d.end().minusMinutes(random.nextInt(6));
                if (roll == 1 && i == 0) in = d.start().plusMinutes(25); // 首段迟到
                if (roll == 2 && i == defs.size() - 1) outTime = d.end().minusMinutes(30); // 末段早退
                punches.add(in);
                punches.add(outTime);
            }
            AttendanceRecord rec = new AttendanceRecord();
            rec.setEmployeeId(sch.getEmployeeId());
            rec.setWorkDate(date);
            rec.setSource("MOCK");
            rec.setPunches(punches);
            rec.setWorkHours(AttendanceRecord.pairHours(punches));
            rec.prepareForSave();
            out.add(rec);
        }
        return out;
    }

    @Override
    public List<AttendanceRecord> fetchRecords(LocalDate date) {
        List<AttendanceRecord> out = new ArrayList<>();
        for (AttendanceRecord rec : generateRecords(date)) {
            // 已有记录的员工跳过，避免违反 employee_id + work_date 唯一键
            if (recordMapper.findByEmployeeIdAndWorkDate(rec.getEmployeeId(), date).isPresent()) continue;
            Db.save(recordMapper, rec); out.add(rec);
        }
        return out;
    }
}
