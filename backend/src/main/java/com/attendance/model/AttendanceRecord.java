package com.attendance.model;

import com.attendance.service.Jsons;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 打卡记录。全部打卡时间以 JSON 存 punches_json 列；
 * MyBatis-Plus 没有 JPA 的 @PrePersist/@PostLoad，
 * 保存前由调用方调 prepareForSave() 同步 punchesJson 与首末打卡，
 * 读取时 getPunches() 懒解析 punchesJson。
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("attendance_records")
public class AttendanceRecord implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long employeeId;
    private LocalDate workDate;
    private LocalTime checkIn;      // 上班打卡（当天第一段的上班卡；跨夜班为当晚的上班时间）
    private LocalTime checkOut;     // 下班打卡（当天最后一段的下班卡；跨夜班为次日凌晨时间）
    private double workHours;       // 实际工作时长（小时）
    private String source = "MANUAL"; // MANUAL 手工 / MOCK 演示 / DINGTALK 钉钉
    private LocalDateTime createdAt = LocalDateTime.now();

    // ---- 钉钉每日同步（/attendance/list + /attendance/listRecord）回填的明细字段 ----
    // 当天全部打卡点里最严重的一条（严重度：Absenteeism > SeriousLate > Late > Early
    // > NotSigned > Normal）；当天无任何打卡点时为 null。
    private String timeResult;
    // 当天位置结果最严重的一条（Outside > NotSigned > Normal）；无打卡点时为 null。
    private String locationResult;
    // 是否合法：Y = 当天全部打卡点 isLegal 均为 Y；任一为 N 则为 N；无打卡点时为 null。
    // 注意：迟到/早退的打卡点 isLegal 也是 N（钉钉定义：timeResult 与 locationResult
    // 都为 Normal 时才为 Y），所以 isLegal=N 不等于“无效打卡”；真正需二次确认的
    // 无效打卡看 invalidRecordType（有值才表示无效）。
    private String isLegal;
    // 无效打卡类型（Security 安全原因 / Other 其他原因）：有值表示该天有需二次确认的
    // 无效打卡，那次打卡的时间不计入 punches（只留在 rawJson 里备查）。
    private String invalidRecordType;
    private String invalidRecordMsg;
    // 打卡来源（ATM 考勤机 / BEACON / DING_ATM / USER 手机打卡 / BOSS 老板改签 /
    // APPROVE 审批 / SYSTEM 考勤系统 / AUTO_CHECK 自动打卡）：取当天出现最多的一项。
    private String sourceType;
    private String deviceId;
    private Long dingtalkClassId;   // 钉钉班次 ID
    private Long dingtalkGroupId;   // 钉钉考勤组 ID
    private Long dingtalkPlanId;    // 钉钉排班 ID
    /** 当天全部钉钉原始打卡记录的 JSON 数组（list 与 listRecord 合并去重后，超长截断）。 */
    @TableField("raw_json")
    private String rawJson;

    /** 当天全部打卡时间（多段班次一天打 2×段数次），以 JSON 存 punches_json 列。 */
    @TableField("punches_json")
    private String punchesJson;

    @TableField(exist = false)
    private List<LocalTime> punches;

    /** 保存前调用：把打卡列表同步到 punchesJson，并取首末两次为 checkIn/checkOut。 */
    public void prepareForSave() {
        List<LocalTime> list = getPunches();
        if (!list.isEmpty()) {
            // 按传入顺序存（上班在前、下班在后；跨夜班的下班卡在最后），不要按时间排序，
            // 否则夜班 20:03/07:55 会被排成 07:55 在前，首末打卡就反了。
            punchesJson = Jsons.write(list);
            checkIn = list.get(0);
            checkOut = list.get(list.size() - 1);
        }
    }

    /** 全部打卡时间（按上班在前、下班在后的顺序；未存过时由 checkIn/checkOut 推导）。 */
    public List<LocalTime> getPunches() {
        if (punches != null) return punches;
        if (punchesJson != null && !punchesJson.isBlank()) {
            punches = Jsons.readTimes(punchesJson);
            return punches;
        }
        if (checkIn == null) return List.of();
        List<LocalTime> list = new ArrayList<>();
        list.add(checkIn);
        if (checkOut != null) list.add(checkOut);
        return list;
    }

    /** 按相邻两次打卡配对求工时（第 1-2 次、3-4 次……；下班小于上班时加 24 小时算跨夜）。 */
    public static double pairHours(List<LocalTime> punches) {
        if (punches == null) return 0;
        List<LocalTime> sorted = punches.stream().sorted().toList();
        long minutes = 0;
        for (int i = 0; i + 1 < sorted.size(); i += 2) {
            long m = java.time.Duration.between(sorted.get(i), sorted.get(i + 1)).toMinutes();
            if (m < 0) m += 24 * 60;
            minutes += m;
        }
        return Math.round(minutes / 60.0 * 100.0) / 100.0;
    }

    
    
    
    
    
    
    
}
