package com.attendance.controller;

import com.attendance.model.*;
import com.attendance.mapper.*;
import com.attendance.service.*;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;

import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/attendance-records")
public class AttendanceRecordController {
    private final AttendanceRecordMapper repo;
    private final AttendanceRecordProvider provider;
    private final PermissionService permission;
    AttendanceRecordController(AttendanceRecordMapper r, AttendanceRecordProvider p, PermissionService perm) {
        this.repo = r; this.provider = p; this.permission = perm;
    }

    /** 打卡记录：部门负责人只能看到本部门员工。 */
    @GetMapping public List<AttendanceRecord> list(@RequestParam(value = "start", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
            @RequestParam(value = "end", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end) {
        List<AttendanceRecord> all = (start != null && end != null)
                ? repo.findByWorkDateBetween(start, end) : repo.selectList(null);
        Set<Long> scoped = permission.scopedEmployeeIds();
        if (scoped == null) return all;
        return all.stream().filter(r -> scoped.contains(r.getEmployeeId())).toList();
    }

    /** 手工录入打卡：部门负责人只能给本部门员工录入。 */
    @PostMapping public AttendanceRecord create(@RequestBody AttendanceRecord rec) {
        permission.requireEmployeeInScope(rec.getEmployeeId());
        if (rec.getPunches() != null && !rec.getPunches().isEmpty()) {
            // 多次打卡：按相邻两次配对求工时
            rec.setWorkHours(AttendanceRecord.pairHours(rec.getPunches()));
        } else if (rec.getCheckIn() != null && rec.getCheckOut() != null) {
            // 跨夜班下班打卡在次日凌晨（小于上班时间），工时加 24 小时
            long minutes = Duration.between(rec.getCheckIn(), rec.getCheckOut()).toMinutes();
            if (minutes < 0) minutes += 24 * 60;
            rec.setWorkHours(Math.round(minutes / 60.0 * 100.0) / 100.0);
        }
        rec.prepareForSave(); Db.save(repo, rec); return rec;
    }

    /** 同步当日打卡记录（全局同步，仅管理员；人事由拦截器拦）。 */
    @PostMapping("/sync")
    public List<AttendanceRecord> sync(@RequestParam("date") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        permission.requireAdmin();
        return provider.fetchRecords(date);
    }
}
