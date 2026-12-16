package com.attendance.controller;

import com.attendance.log.OperationLog;
import com.attendance.mapper.SyncRunMapper;
import com.attendance.model.SyncRun;
import com.attendance.service.DingTalkAttendanceClient;
import com.attendance.service.DingTalkAttendanceSyncService;
import com.attendance.service.DingTalkSyncService;
import com.attendance.service.PermissionService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

/**
 * 钉钉同步接口（/api/dingtalk/*）。
 * 真实钉钉调用只在 dingtalk.mock-mode=false 且 AppKey 已填时发生；
 * 演示模式下打卡同步走 Mock 数据，其余真实接口会返回明确的原因说明。
 * 权限：打卡同步（手动）与同步记录查看仅管理员与人事可用（部门负责人调了返回 403，
 * 人事写操作由 SaTokenConfig 的 HR 白名单放行）；其余钉钉同步仅管理员可执行；
 * GET /status 所有登录角色可看。
 * 透传类接口（排班/班次/统计）直接把请求体转发给钉钉，字段请对照对应子文档。
 */
@RestController
@RequestMapping("/api/dingtalk")
public class DingTalkSyncController {
    private final DingTalkSyncService syncService;
    private final DingTalkAttendanceSyncService dailySyncService;
    private final SyncRunMapper syncRunMapper;
    private final DingTalkAttendanceClient client;
    private final PermissionService permission;

    DingTalkSyncController(DingTalkSyncService s, DingTalkAttendanceSyncService d,
                           SyncRunMapper r, DingTalkAttendanceClient c, PermissionService p) {
        this.syncService = s; this.dailySyncService = d; this.syncRunMapper = r;
        this.client = c; this.permission = p;
    }

    /** 当前同步模式：MOCK 演示数据 / DINGTALK 真实钉钉。 */
    @GetMapping("/status")
    public Map<String, Object> status() { return syncService.status(); }

    /**
     * 手动同步一段日期的打卡记录（批量同步，见 DingTalkAttendanceSyncService）。
     * 真实模式调钉钉 /attendance/list（批量）+ /attendance/listrecord（详情）；
     * 演示模式用 Mock 数据。两阶段 + 单事务：拉取/校验/写库任一环节失败则整单回滚、
     * 本次同步零落库，同步记录置 FAILED 并通知管理员与人事（失败时 HTTP 仍返回 200，
     * 由返回体 status=FAILED 区分，前端据此弹失败提示）。
     * 参数 dept 可选：只同步该部门的员工；不传则同步全部员工。
     * 返回体兼容旧接口的 source/start/end/records/employees，新增 runId/status/
     * totalUsers/newRecords/updatedRecords/skippedUsers/error/durationMs。
     */
    @PostMapping("/sync-attendance")
    public Map<String, Object> syncAttendance(
            @RequestParam("start") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
            @RequestParam("end") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end,
            @RequestParam(value = "dept", required = false) String dept) {
        permission.requireAdminOrHr();
        return dailySyncService.syncRange(start, end,
                (dept == null || dept.isBlank()) ? null : dept.trim(),
                "MANUAL", permission.me().userId(), permission.me().displayName());
    }

    /** 同步记录列表（分页，最新在前；仅管理员与人事可看）。 */
    @GetMapping("/sync-runs")
    public Page<SyncRun> syncRuns(@RequestParam(value = "page", defaultValue = "1") int page,
                                  @RequestParam(value = "size", defaultValue = "10") int size) {
        permission.requireAdminOrHr();
        return syncRunMapper.selectPage(new Page<>(page, size),
                new LambdaQueryWrapper<SyncRun>().orderByDesc(SyncRun::getId));
    }

    /** 从钉钉查询请假状态并转为本地已批准请假单（真实模式，getleavestatus）。 */
    @PostMapping("/sync-leave-status")
    @OperationLog(module = "钉钉同步", action = "同步请假状态", detail = "从钉钉同步请假状态")
    public Map<String, Object> syncLeaveStatus(
            @RequestParam("start") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
            @RequestParam("end") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end) {
        permission.requireAdmin();
        return syncService.syncLeaveStatus(start, end);
    }

    // ------------------------------------------------------------ 排班（透传，字段对照子文档）
    /** 查询成员排班信息 POST /topapi/attendance/schedule/listbyday */
    @PostMapping("/schedules/listbyday")
    public JsonNode listScheduleByDay(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return client.listScheduleByDay(client.token(), body);
    }

    /** 批量查询人员排班信息 POST /topapi/attendance/schedule/listbyusers */
    @PostMapping("/schedules/listbyusers")
    public JsonNode listScheduleByUsers(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return client.listScheduleByUsers(client.token(), body);
    }

    /** 查询排班打卡结果 POST /topapi/attendance/schedule/result/listbyids */
    @PostMapping("/schedules/result/listbyids")
    public JsonNode listScheduleResultByIds(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return client.listScheduleResultByIds(client.token(), body);
    }

    /** 查询企业考勤排班详情 POST /topapi/attendance/listschedule */
    @PostMapping("/schedules/listschedule")
    public JsonNode listSchedule(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return client.listSchedule(client.token(), body);
    }

    /** 批量查询成员排班概要信息 POST /topapi/attendance/schedule/shift/listbydays */
    @PostMapping("/schedules/shift/listbydays")
    public JsonNode listScheduleSummaries(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return client.listScheduleSummaries(client.token(), body);
    }

    /** 排班制考勤组排班（把排班写回钉钉） POST /topapi/attendance/group/schedule/async */
    @PostMapping("/schedules/group/schedule/async")
    public JsonNode scheduleGroupAsync(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return client.scheduleGroupAsync(client.token(), body);
    }

    // ------------------------------------------------------------ 班次 / 考勤组
    /** 获取班次详情 POST /topapi/attendance/shift/query */
    @GetMapping("/shift/{shiftId}")
    public JsonNode getShiftDetail(@PathVariable("shiftId") long shiftId,
                                   @RequestParam("opUserId") String opUserId) {
        permission.requireAdmin();
        return client.getShiftDetail(client.token(), opUserId, shiftId);
    }

    /** 企业班次分批查询 POST /topapi/attendance/shift/list */
    @PostMapping("/shifts/list")
    public JsonNode listShifts(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return client.listShifts(client.token(), body);
    }

    /** 按名称搜索班次 POST /topapi/attendance/shift/search */
    @PostMapping("/shifts/search")
    public JsonNode searchShift(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return client.searchShift(client.token(), body);
    }

    /** 获取考勤组列表详情 POST /topapi/attendance/getsimplegroups */
    @PostMapping("/groups/simple")
    public JsonNode getSimpleGroups(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return client.getSimpleGroups(client.token(), body);
    }

    // ------------------------------------------------------------ 打卡结果（旧版批量接口）
    /** 获取打卡结果 POST /attendance/list（旧版接口，非 topapi 前缀） */
    @PostMapping("/punch/list")
    public JsonNode getPunchResult(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return client.getPunchResult(client.token(), body);
    }

    /** 获取打卡详情 POST /attendance/listrecord */
    @PostMapping("/punch/listrecord")
    public JsonNode getPunchDetails(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return client.getPunchDetails(client.token(), body);
    }

    // ------------------------------------------------------------ 考勤统计
    /** 判断是否开启考勤智能报表 POST /topapi/attendance/isopensmartreport */
    @PostMapping("/report/isopensmartreport")
    public JsonNode isOpenSmartReport(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return client.isOpenSmartReport(client.token(), body);
    }

    /** 获取企业考勤报表列 POST /topapi/attendance/getattcolumns */
    @PostMapping("/report/getattcolumns")
    public JsonNode getAttColumns(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return client.getAttColumns(client.token(), body);
    }

    /** 获取智能考勤报表的列值 POST /topapi/attendance/getcolumnval */
    @PostMapping("/report/getcolumnval")
    public JsonNode getColumnVal(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return client.getColumnVal(client.token(), body);
    }

    // ------------------------------------------------------------ 假期余额
    /** 把本地剩余年假推送到钉钉 POST /topapi/attendance/vacation/quota/update */
    @PostMapping("/holiday-balance/push")
    @OperationLog(module = "钉钉同步", action = "推送年假余额", detail = "推送 {0} 年剩余年假到钉钉")
    public Map<String, Object> pushAnnualBalance(@RequestParam(value = "year", required = false) Integer yearParam) {
        int year = yearParam != null ? yearParam : LocalDate.now().getYear();
        permission.requireAdmin();
        return syncService.pushAnnualBalanceToDingTalk(year);
    }

    /** 初始化钉钉侧假期余额 POST /topapi/attendance/vacation/quota/init（请求体按文档透传） */
    @PostMapping("/holiday-balance/init")
    @OperationLog(module = "钉钉同步", action = "初始化钉钉假期额度", detail = "初始化钉钉侧假期额度")
    public JsonNode initVacationQuota(@RequestBody Map<String, Object> body) {
        permission.requireAdmin();
        return syncService.initVacationQuota(body);
    }
}
