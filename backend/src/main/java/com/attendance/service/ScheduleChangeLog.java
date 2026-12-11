package com.attendance.service;

import com.attendance.model.Employee;
import com.fasterxml.jackson.core.type.TypeReference;

import java.time.LocalDate;
import java.util.*;

/**
 * 排班变更明细（diff）的计算与日志文本组装。
 *
 * <p>日志格式：detail = 人可读摘要 + 分隔符 + 结构化 JSON，形如</p>
 * <pre>
 * 保存月度排班：技术部 2026年12月，共 3 处变更：张三 2026-12-01 白班-&gt;夜班；李四 2026-12-05 休-&gt;白班；……
 * @@SCHEDULE_DIFF@@
 * {"operation":"保存月度排班","scope":"技术部 2026年12月","total":3,
 *  "changes":[{"employeeId":1,"employeeName":"张三","department":"技术部","date":"2026-12-01",
 *              "oldShiftId":1,"oldShift":"白班","newShiftId":2,"newShift":"夜班"}],
 *  "operations":[{"type":"ROW_FILL","label":"张三 2026-12-01 至 2026-12-05 排夜班","cellCount":5}]}
 * </pre>
 * <p>摘要只列前 {@value #SUMMARY_ITEMS} 处变更（防 detail 过长），完整 diff 全在 JSON 里，
 * 前端日志页按分隔符解析后展开显示。detail 列是 TEXT（见 schema.sql），可容纳大 diff。
 * 注意：这里只记录员工、日期与班次名，不含密码、token 等敏感信息。</p>
 */
public final class ScheduleChangeLog {
    /** detail 里摘要与 JSON 的分隔符（前端按此解析）。 */
    public static final String DIFF_MARKER = "\n@@SCHEDULE_DIFF@@\n";
    /** 未排班（休息）的班次显示名。 */
    public static final String REST = "休";
    /** 摘要里最多列出的变更条数，超出只写总数。 */
    public static final int SUMMARY_ITEMS = 8;

    private ScheduleChangeLog() {}

    /** 一个格子的班次状态：shiftId 为空表示休息。 */
    public record CellState(Long shiftId, String shiftName) {
        static CellState rest() { return new CellState(null, REST); }
        String displayName() { return shiftId == null ? REST : (shiftName == null || shiftName.isBlank() ? "未知班次" : shiftName); }
    }

    /** 一处变更：某员工某天 旧班次 -&gt; 新班次。 */
    public record Change(Long employeeId, String employeeName, String department, String date,
                         Long oldShiftId, String oldShift, Long newShiftId, String newShift) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("employeeId", employeeId);
            m.put("employeeName", employeeName);
            m.put("department", department);
            m.put("date", date);
            m.put("oldShiftId", oldShiftId);
            m.put("oldShift", oldShift);
            m.put("newShiftId", newShiftId);
            m.put("newShift", newShift);
            return m;
        }

        /** 从 toMap() 产出的 map 还原。 */
        public static Change fromMap(Map<String, Object> m) {
            return new Change(
                    m.get("employeeId") == null ? null : Long.valueOf(m.get("employeeId").toString()),
                    (String) m.get("employeeName"),
                    (String) m.get("department"),
                    (String) m.get("date"),
                    m.get("oldShiftId") == null ? null : Long.valueOf(m.get("oldShiftId").toString()),
                    (String) m.get("oldShift"),
                    m.get("newShiftId") == null ? null : Long.valueOf(m.get("newShiftId").toString()),
                    (String) m.get("newShift"));
        }
    }

    /**
     * 计算新旧两份排班状态的 diff：并集里新旧班次不同的格子就是一处变更。
     * oldState/newState：employeeId -&gt;（日期 -&gt; 班次状态），缺 key 即休息。
     */
    public static List<Change> diff(Map<Long, Map<LocalDate, CellState>> oldState,
                                    Map<Long, Map<LocalDate, CellState>> newState,
                                    Map<Long, Employee> employees) {
        List<Change> out = new ArrayList<>();
        Set<Long> empIds = new TreeSet<>();
        empIds.addAll(oldState.keySet());
        empIds.addAll(newState.keySet());
        for (Long empId : empIds) {
            Employee e = employees.get(empId);
            if (e == null) continue;
            Map<LocalDate, CellState> oldRow = oldState.getOrDefault(empId, Map.of());
            Map<LocalDate, CellState> newRow = newState.getOrDefault(empId, Map.of());
            Set<LocalDate> dates = new TreeSet<>();
            dates.addAll(oldRow.keySet());
            dates.addAll(newRow.keySet());
            for (LocalDate date : dates) {
                CellState o = oldRow.getOrDefault(date, CellState.rest());
                CellState n = newRow.getOrDefault(date, CellState.rest());
                if (Objects.equals(o.shiftId(), n.shiftId())) continue;
                out.add(new Change(empId, e.getName(), e.getDeptName(), date.toString(),
                        o.shiftId(), o.displayName(), n.shiftId(), n.displayName()));
            }
        }
        out.sort(Comparator.comparing(Change::employeeName, Comparator.nullsFirst(String::compareTo))
                .thenComparing(Change::date));
        return out;
    }

    /** 按部门分组（保持员工名顺序；部门为空的归到 ""，调用方再决定回退部门）。 */
    public static Map<String, List<Change>> byDepartment(List<Change> changes) {
        Map<String, List<Change>> grouped = new LinkedHashMap<>();
        for (Change c : changes) {
            String dept = c.department() == null ? "" : c.department();
            grouped.computeIfAbsent(dept, k -> new ArrayList<>()).add(c);
        }
        return grouped;
    }

    /**
     * 组装一条排班日志的 detail：紧凑摘要 + 分隔符 + 完整 diff JSON。
     * changeMaps：Change.toMap() 的列表；operations：前端随保存发来的界面操作记录
     *（单格修改/批量框选/整行/整列/复制上周等，见 Scheduling.vue 的 pendingOps），
     * 只含操作类型、范围与班次名，不含敏感信息。
     */
    public static String buildDetail(String operation, String scopeText,
                                     List<Map<String, Object>> changeMaps,
                                     List<Map<String, Object>> operations) {
        StringBuilder summary = new StringBuilder(operation);
        if (scopeText != null && !scopeText.isBlank()) summary.append("：").append(scopeText);
        if (changeMaps == null || changeMaps.isEmpty()) {
            summary.append("，无变更");
        } else {
            summary.append("，共 ").append(changeMaps.size()).append(" 处变更：");
            int shown = Math.min(changeMaps.size(), SUMMARY_ITEMS);
            for (int i = 0; i < shown; i++) {
                Map<String, Object> c = changeMaps.get(i);
                summary.append(c.get("employeeName")).append(" ").append(c.get("date")).append(" ")
                        .append(c.get("oldShift")).append("->").append(c.get("newShift")).append("；");
            }
            if (summary.charAt(summary.length() - 1) == '；') summary.deleteCharAt(summary.length() - 1);
            if (changeMaps.size() > shown) summary.append("……等 ").append(changeMaps.size()).append(" 处");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("operation", operation);
        if (scopeText != null && !scopeText.isBlank()) payload.put("scope", scopeText);
        payload.put("total", changeMaps == null ? 0 : changeMaps.size());
        payload.put("changes", changeMaps == null ? List.of() : changeMaps);
        if (operations != null && !operations.isEmpty()) payload.put("operations", operations);
        return summary + DIFF_MARKER + Jsons.write(payload);
    }

    /** 解析 detail 里的结构化 diff（无分隔符或解析失败返回 null；日志页展开用）。 */
    public static Map<String, Object> parseDetail(String detail) {
        if (detail == null || !detail.contains(DIFF_MARKER)) return null;
        String json = detail.substring(detail.indexOf(DIFF_MARKER) + DIFF_MARKER.length());
        return Jsons.read(json, new TypeReference<Map<String, Object>>() {});
    }

    /** 解析 detail 里的摘要部分（分隔符之前；无分隔符返回全文）。 */
    public static String summaryOf(String detail) {
        if (detail == null) return "";
        int i = detail.indexOf(DIFF_MARKER);
        return i < 0 ? detail : detail.substring(0, i);
    }
}
