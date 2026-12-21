package com.attendance.controller;

import com.attendance.log.OperationLog;
import com.attendance.model.WorkCalendarDay;
import com.attendance.service.PermissionService;
import com.attendance.service.WorkCalendarService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 节假日历：例外日期（放假日/调休上班日/公司自定假）的查询与维护。
 * 查询所有角色可读（排班/月报标注、加班子类型展示都要用）；
 * 新建/编辑管理员与人事，删除仅管理员（与假期类型/考勤组同一口径）。
 */
@RestController
@RequestMapping("/api/work-calendar")
public class WorkCalendarController {
    private final WorkCalendarService service;
    private final PermissionService permission;

    WorkCalendarController(WorkCalendarService service, PermissionService permission) {
        this.service = service; this.permission = permission;
    }

    /** 某月例外日期：{ "2027-01-01": {dayType, name, statutory}, ... } */
    @GetMapping
    public Map<String, WorkCalendarDay> month(@RequestParam("year") int year,
                                              @RequestParam("month") int month) {
        return service.monthExceptions(year, month);
    }

    /** 某年全部例外日期（管理页列表）。 */
    @GetMapping("/year")
    public List<WorkCalendarDay> year(@RequestParam("year") int year) {
        return service.yearExceptions(year);
    }

    @PostMapping
    @OperationLog(module = "节假日历", action = "新建日历记录", detail = "新建日历记录 {0.calDate} {0.name}（{0.dayType}）", targetType = "WORK_CALENDAR", targetIdExpr = "return.id")
    public WorkCalendarDay create(@RequestBody WorkCalendarDay day) {
        permission.requireAdminOrHr();
        day.setId(null);
        return service.save(day);
    }

    @PutMapping("/{id}")
    @OperationLog(module = "节假日历", action = "编辑日历记录", detail = "编辑日历记录 {1.calDate} {1.name}（{1.dayType}）", targetType = "WORK_CALENDAR", targetIdExpr = "0")
    public WorkCalendarDay update(@PathVariable("id") Long id, @RequestBody WorkCalendarDay day) {
        permission.requireAdminOrHr();
        day.setId(id);
        return service.save(day);
    }

    @DeleteMapping("/{id}")
    @OperationLog(module = "节假日历", action = "删除日历记录", detail = "删除日历记录", targetType = "WORK_CALENDAR", targetIdExpr = "0")
    public Map<String, Object> delete(@PathVariable("id") Long id) {
        permission.requireAdmin();
        service.delete(id);
        return Map.of("ok", true);
    }
}
