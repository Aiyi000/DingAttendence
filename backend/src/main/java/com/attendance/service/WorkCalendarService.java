package com.attendance.service;

import com.attendance.mapper.WorkCalendarMapper;
import com.attendance.model.WorkCalendarDay;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 工作日历判定（全系统唯一真相）：排班、月报、加班子类型都问这里，不再各算星期。
 * 表里只存例外日期（放假日/调休上班日/公司自定假），其余按星期推导：
 * 周一至周五上班、周六周日休息。
 * 加班子类型口径：法定节假日本日 -> HOLIDAY；休息日（周末/连休非法定日/公司假）-> WEEKEND；
 * 工作日（含调休上班日）-> WEEKDAY。
 */
@Service
public class WorkCalendarService {
    private final WorkCalendarMapper mapper;

    WorkCalendarService(WorkCalendarMapper mapper) { this.mapper = mapper; }

    /** 某日的例外记录（无例外返回 null）。 */
    public WorkCalendarDay exceptionOf(LocalDate date) {
        return mapper.findByDate(date).orElse(null);
    }

    /** 是否休息日：放假日/公司假是；调休上班日不是；其余看周末。 */
    public boolean isRestDay(LocalDate date) {
        WorkCalendarDay ex = exceptionOf(date);
        if (ex != null) return !"ADJUSTED_WORKDAY".equals(ex.getDayType());
        DayOfWeek w = date.getDayOfWeek();
        return w == DayOfWeek.SATURDAY || w == DayOfWeek.SUNDAY;
    }

    /** 是否法定节假日本日（加班最高档比例）。 */
    public boolean isStatutory(LocalDate date) {
        WorkCalendarDay ex = exceptionOf(date);
        return ex != null && ex.isStatutory();
    }

    /** 加班子类型自动判定（跨天加班按开始日判定，与折算取单口径一致）。 */
    public String overtimeSubType(LocalDate date) {
        if (isStatutory(date)) return "HOLIDAY";
        if (isRestDay(date)) return "WEEKEND";
        return "WEEKDAY";
    }

    /** 某月例外日期（前端渲染标注用），key 为日期字符串。 */
    public Map<String, WorkCalendarDay> monthExceptions(int year, int month) {
        LocalDate first = LocalDate.of(year, month, 1);
        LocalDate last = first.withDayOfMonth(first.lengthOfMonth());
        return mapper.findBetween(first, last).stream()
                .collect(Collectors.toMap(d -> d.getCalDate().toString(), Function.identity()));
    }

    /** 某年全部例外日期（管理页用），按日期排序。 */
    public List<WorkCalendarDay> yearExceptions(int year) {
        return mapper.findBetween(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31));
    }

    public WorkCalendarDay save(WorkCalendarDay day) {
        if (day.getCalDate() == null) throw new IllegalStateException("日期不能为空");
        if (!List.of("HOLIDAY", "ADJUSTED_WORKDAY", "COMPANY_HOLIDAY").contains(day.getDayType())) {
            throw new IllegalStateException("类型只能是 HOLIDAY / ADJUSTED_WORKDAY / COMPANY_HOLIDAY");
        }
        if (day.getName() == null || day.getName().isBlank()) {
            throw new IllegalStateException("名称不能为空");
        }
        // 同一日期只能有一条例外：编辑时排除自己
        mapper.findByDate(day.getCalDate()).ifPresent(existing -> {
            if (day.getId() == null || !day.getId().equals(existing.getId())) {
                throw new IllegalStateException(day.getCalDate() + " 已有日历记录（" + existing.getName() + "），请直接编辑那条");
            }
        });
        // 调休上班日和公司假不可能是法定日本日，避免误标导致加班高折
        if (!"HOLIDAY".equals(day.getDayType())) day.setStatutory(false);
        day.setUpdatedAt(java.time.LocalDateTime.now());
        Db.save(mapper, day);
        return day;
    }

    public void delete(Long id) {
        if (mapper.selectById(id) == null) throw new IllegalStateException("日历记录不存在");
        mapper.deleteById(id);
    }
}
