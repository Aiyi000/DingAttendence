package com.attendance.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

/**
 * 钉钉考勤每日同步定时任务。
 * 每天凌晨 2 点跑（每日核对是凌晨 1 点，错开一小时），同步前 3 天（T-3..T-1）——
 * 钉钉文档说考勤报表同步最长可能延迟 3 天，顺带把晚到的数据补上；写库幂等，
 * 重复同步不会产生重复记录。
 * 定时任务无登录上下文：失败时操作日志的操作人为空，通知照常发给管理员与人事。
 * 演示模式（dingtalk.mock-mode=true）下直接跳过，不调用真实接口、不写库；
 * 手动同步在演示模式下仍可用 Mock 数据（见 DingTalkAttendanceSyncService）。
 * 定时任务本身永不抛异常（捕获后记日志），避免调度器停掉。
 *
 * 配置：触发时间来自 application.properties 的 dingtalk.sync.cron（默认每天 02:00），
 * 开关与回溯天数同样来自配置文件；改配置后需重启后端生效（2026-12-04 晚已撤掉
 * 前端钉钉配置页与 cron 看门狗，配置只改文件）。
 */
@Component
public class DingTalkDailySyncScheduler {
    private static final Logger log = LoggerFactory.getLogger(DingTalkDailySyncScheduler.class);

    private final DingTalkAttendanceSyncService syncService;
    private final DingTalkAttendanceClient client;

    public DingTalkDailySyncScheduler(DingTalkAttendanceSyncService syncService,
                                      DingTalkAttendanceClient client) {
        this.syncService = syncService;
        this.client = client;
    }

    @Scheduled(cron = "${dingtalk.sync.cron:0 0 2 * * *}")
    public void syncPreviousDays() {
        log.info("钉钉每日同步定时触发（生效开关={}，演示模式={}）", syncService.isSyncEnabled(), client.isMockMode());
        if (!syncService.isSyncEnabled()) {
            log.info("钉钉每日同步已关闭（dingtalk.sync.enabled=false），跳过本次定时同步");
            return;
        }
        if (client.isMockMode()) {
            log.info("演示模式：钉钉每日同步跳过，不调用真实接口、不写库（手动同步仍可用 Mock 数据）");
            return;
        }
        try {
            LocalDate end = LocalDate.now().minusDays(1);
            LocalDate start = end.minusDays(Math.max(1, syncService.getLookbackDays()) - 1);
            log.info("钉钉每日同步开始：{} 至 {}", start, end);
            syncService.syncRange(start, end, null, "SCHEDULED", null, "系统定时任务");
        } catch (Exception e) {
            log.error("钉钉每日同步定时任务异常：{}", e.getMessage(), e);
        }
    }
}
