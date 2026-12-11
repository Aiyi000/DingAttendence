package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 钉钉考勤同步运行记录（sync_runs）。
 * 每次手动同步或定时同步写一行：成功/失败、同步了多少人、新增/更新了多少条打卡记录、
 * 失败原因、耗时、触发方式。失败时本表是排查第一现场（配合操作日志与站内通知）。
 * 状态：RUNNING 运行中（写库事务回滚后若仍为 RUNNING，说明失败处理本身也异常，
 * 见 DingTalkAttendanceSyncService 的注释）/ SUCCESS 成功 / FAILED 失败 /
 * PARTIAL 预留（当前实现按“任一失败则整单回滚”，不产生 PARTIAL；以后若改为
 * 按人重试的模式再用）。
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("sync_runs")
public class SyncRun implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private LocalDate startDate;
    private LocalDate endDate;
    /** RUNNING / SUCCESS / FAILED / PARTIAL（预留） */
    private String status = "RUNNING";
    private Integer totalUsers = 0;
    private Integer successCount = 0;
    private Integer failCount = 0;
    private Integer newRecords = 0;
    private Integer updatedRecords = 0;
    private Integer skippedUsers = 0;
    private String errorMessage;
    private Long durationMs = 0L;
    /** MANUAL 手动同步 / SCHEDULED 定时任务 */
    private String triggeredBy;
    private Long operatorId;
    private String operatorName;
    private LocalDateTime createdAt = LocalDateTime.now();
}
