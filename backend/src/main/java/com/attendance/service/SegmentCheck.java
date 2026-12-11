package com.attendance.service;

import com.attendance.model.Shift;
import com.attendance.model.ShiftSegment;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

/**
 * 逐段核对器（每日核对与月度报表逐日明细共用同一套规则）：
 * 每个工作段单独判定——段内上班打卡、段内下班打卡各算一次；
 * 多段班次一天要打 2×段数次卡（如普工班 4 次）。
 *
 * 规则：
 * - 每段的上班打卡在“段开始 + 迟到容忍分钟”之后 = 该段迟到；
 *   下班打卡在“段结束 − 早退容忍分钟”之前 = 该段早退；
 * - 段内找不到上班卡 / 下班卡 = 该段缺卡；
 * - 任一段异常 => 当天异常，原因按段列出（如“下午迟到 25 分钟”）；
 *   全部段正常 => 正常；当天一次卡都没有 => 缺勤（无打卡记录）。
 * - 当天工时 = 各段（下班打卡 − 上班打卡）之和，只计有完整一对打卡的段。
 * - 跨夜段的下班时间按次日算；凌晨打卡（小于段开始）按次日算。
 * - 段名：两段时为 上午 / 下午；一段时不带前缀；三段及以上为 第1段/第2段/…。
 */
public final class SegmentCheck {
    private SegmentCheck() {}

    public record SegDef(LocalTime start, LocalTime end, String label, boolean overnight) {}
    public record SegResult(String label, String expectedIn, String expectedOut,
                            String actualIn, String actualOut,
                            boolean normal, String reason, double hours) {}
    public record DayResult(String status, String reason, double actualHours, List<SegResult> segments) {}

    private static final int MATCH_WINDOW_MINUTES = 180;

    /** 班次的段定义（含段名）。 */
    public static List<SegDef> segmentsOf(Shift shift) {
        List<ShiftSegment> segs = shift.effectiveSegments();
        List<SegDef> out = new ArrayList<>();
        for (int i = 0; i < segs.size(); i++) {
            ShiftSegment s = segs.get(i);
            String label = segs.size() == 2 ? (i == 0 ? "上午" : "下午")
                    : segs.size() == 1 ? "" : "第" + (i + 1) + "段";
            out.add(new SegDef(s.getStartTime(), s.getEndTime(), label,
                    ShiftService.isOvernight(s.getStartTime(), s.getEndTime())));
        }
        return out;
    }

    /** 旧排班（无 shiftId）按起止时间拼成一段。 */
    public static List<SegDef> singleSegment(LocalTime start, LocalTime end) {
        return List.of(new SegDef(start, end, "", ShiftService.isOvernight(start, end)));
    }

    /** 段定义转前端展示用的 map（期望时间在、实际打卡空着，用于请假/未到打卡日等场景）。 */
    public static List<Map<String, Object>> defsView(List<SegDef> defs) {
        return defs.stream().map(d -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("label", d.label());
            m.put("expectedIn", d.start().toString());
            m.put("expectedOut", d.end().toString());
            m.put("actualIn", null);
            m.put("actualOut", null);
            m.put("normal", true);
            m.put("reason", "");
            m.put("hours", 0);
            return m;
        }).toList();
    }

    public static List<Map<String, Object>> toMaps(List<SegResult> results) {
        return results.stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("label", r.label());
            m.put("expectedIn", r.expectedIn());
            m.put("expectedOut", r.expectedOut());
            m.put("actualIn", r.actualIn());
            m.put("actualOut", r.actualOut());
            m.put("normal", r.normal());
            m.put("reason", r.reason());
            m.put("hours", r.hours());
            return m;
        }).toList();
    }

    /** 逐段核对一天的打卡。punches 为当天全部打卡时间（LocalTime，已排序与否均可）。 */
    public static DayResult evaluate(List<SegDef> defs, List<LocalTime> punches,
                                     LocalDate date, int lateTolerance, int earlyTolerance) {
        // 各段的期望起止（带日期；后一段开始时间小于前一段时进位到次日，跨夜段结束进位到次日）
        List<LocalDateTime[]> ranges = new ArrayList<>();
        int dayOffset = 0;
        LocalTime prevStart = null;
        for (SegDef d : defs) {
            if (prevStart != null && d.start().isBefore(prevStart)) dayOffset++;
            LocalDate base = date.plusDays(dayOffset);
            LocalDateTime startDt = base.atTime(d.start());
            LocalDateTime endDt = d.overnight() ? base.plusDays(1).atTime(d.end()) : base.atTime(d.end());
            ranges.add(new LocalDateTime[]{startDt, endDt});
            prevStart = d.start();
        }
        // 打卡候选时间点：每次打卡可能是当天也可能是次日凌晨（跨夜下班卡）
        List<LocalDateTime> candidates = new ArrayList<>();
        if (punches != null) {
            for (LocalTime t : punches) {
                candidates.add(date.atTime(t));
                candidates.add(date.plusDays(1).atTime(t));
            }
        }
        Set<LocalDateTime> used = new HashSet<>();
        List<SegResult> results = new ArrayList<>();
        List<String> badReasons = new ArrayList<>();
        double totalHours = 0;

        for (int i = 0; i < defs.size(); i++) {
            SegDef d = defs.get(i);
            LocalDateTime startDt = ranges.get(i)[0];
            LocalDateTime endDt = ranges.get(i)[1];
            LocalDateTime in = nearestUnused(candidates, used, startDt);
            LocalDateTime out = nearestUnused(candidates, used, endDt);
            if (in != null && out != null && !out.isAfter(in)) out = null; // 下班卡不能早于上班卡
            String prefix = d.label().isBlank() ? "" : d.label();
            List<String> reasons = new ArrayList<>();
            double hours = 0;
            if (in == null) {
                reasons.add(prefix + "缺上班卡");
            } else if (in.isAfter(startDt.plusMinutes(lateTolerance))) {
                reasons.add(prefix + "迟到 " + Duration.between(startDt, in).toMinutes() + " 分钟");
            }
            if (out == null) {
                reasons.add(prefix + "缺下班卡");
            } else if (out.isBefore(endDt.minusMinutes(earlyTolerance))) {
                reasons.add(prefix + "早退 " + Duration.between(out, endDt).toMinutes() + " 分钟");
            }
            if (in != null && out != null) {
                hours = Math.round(Duration.between(in, out).toMinutes() / 60.0 * 100.0) / 100.0;
                totalHours += hours;
            }
            boolean normal = reasons.isEmpty();
            if (!normal) badReasons.addAll(reasons);
            results.add(new SegResult(d.label(), d.start().toString(), d.end().toString(),
                    in == null ? null : in.toLocalTime().toString(),
                    out == null ? null : out.toLocalTime().toString(),
                    normal, String.join("；", reasons), hours));
        }

        totalHours = Math.round(totalHours * 100.0) / 100.0;
        if (punches == null || punches.isEmpty()) {
            return new DayResult("ABNORMAL", "缺勤（无打卡记录）", 0, results);
        }
        if (badReasons.isEmpty()) {
            return new DayResult("NORMAL", "正常出勤", totalHours, results);
        }
        return new DayResult("ABNORMAL", String.join("；", badReasons), totalHours, results);
    }

    /** 在候选打卡中找离目标时间最近、且在 ±MATCH_WINDOW_MINUTES 内、未被用过的那一次。 */
    private static LocalDateTime nearestUnused(List<LocalDateTime> candidates, Set<LocalDateTime> used,
                                               LocalDateTime target) {
        LocalDateTime best = null;
        long bestDiff = Long.MAX_VALUE;
        for (LocalDateTime c : candidates) {
            if (used.contains(c)) continue;
            long diff = Math.abs(Duration.between(target, c).toMinutes());
            if (diff <= MATCH_WINDOW_MINUTES && diff < bestDiff) {
                bestDiff = diff;
                best = c;
            }
        }
        if (best != null) used.add(best);
        return best;
    }
}
