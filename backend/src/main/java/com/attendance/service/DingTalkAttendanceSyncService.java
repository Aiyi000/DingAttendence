package com.attendance.service;

import com.attendance.log.OperationLogService;
import com.attendance.mapper.AttendanceRecordMapper;
import com.attendance.mapper.EmployeeMapper;
import com.attendance.mapper.ScheduleMapper;
import com.attendance.mapper.SyncRunMapper;
import com.attendance.mapper.UserMapper;
import com.attendance.model.AttendanceRecord;
import com.attendance.model.Employee;
import com.attendance.model.Role;
import com.attendance.model.Schedule;
import com.attendance.model.Shift;
import com.attendance.model.SyncRun;
import com.attendance.model.User;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * 钉钉考勤每日同步（2026-12-04）。
 *
 * <p>接口（均已按官方文档核对，见 DingTalkAttendanceClient.listPunchResults /
 * listPunchDetails 的注释）：</p>
 * <ul>
 * <li>主接口：获取打卡结果 POST /attendance/list —— 批量（userIdList 最多 50 人，
 * workDateFrom/To 最多相隔 7 天，offset/limit 分页）；返回按排班的打卡点记录，
 * 有排班无打卡时也返回排班信息（不返回空）。</li>
 * <li>补充接口：获取打卡详情 POST /attendance/listrecord —— 批量（userIds 最多 50 人，
 * checkDateFrom/To 最多相隔 7 天，180 天前的数据查不到）；返回全部打卡明细，
 * 包括需二次确认的无效打卡（invalidRecordType 有值），用于补明细字段与审计；
 * 打卡来源、位置、设备、班次/考勤组/排班 ID 都从这里取。</li>
 * <li>不用的接口：getupdatedata（单人单日）只保留在 DingTalkAttendanceRecordProvider
 * 里作单人补查，不用于全员同步。</li>
 * </ul>
 *
 * <p>两阶段 + 单事务回滚：</p>
 * <ol>
 * <li>拉取阶段（无事务）：按 50 人一批、7 天一段分页拉取全部数据，先放内存；
 * token 过期自动刷新一次重试，网络异常最多重试 2 次（退避），批次间短暂停顿。</li>
 * <li>写库阶段（一个事务，TransactionTemplate）：按（员工 + 日期）幂等 upsert
 * 全部打卡记录 + 把同步记录置 SUCCESS；写库中途任何异常都会回滚整个事务，
 * 本次同步一条记录都不落库，旧数据原样不动。</li>
 * </ol>
 * <p>失败处理：拉取/校验/写库任一环节失败，同步记录在独立事务里置 FAILED（不受
 * 回滚影响），再写一条操作日志，并给全部启用的 ADMIN 与 HR 发站内通知。
 * 钉钉机器人 webhook 未接（未提供 webhook 地址）：配置项 dingtalk.webhook-url
 * 已预留，见 application.properties，配置后仍需实现发送逻辑。</p>
 *
 * <p>无效打卡过滤：invalidRecordType 有值（Security/Other）的打卡点是需二次确认的
 * 无效打卡，不计入当天打卡时间，只留在 rawJson 里备查；timeResult 为 Late/Early
 * 的打卡是有效但迟到/早退的打卡，照常计入（注意钉钉的 isLegal 定义：timeResult 与
 * locationResult 都为 Normal 时才为 Y，迟到/早退的 isLegal 也是 N）。</p>
 *
 * <p>演示模式：定时任务直接跳过（只记日志）；手动同步走 Mock 生成（与旧的
 * /sync-attendance 演示行为一致），同样走两阶段 + 单事务。</p>
 *
 * <p>配置：开关/回溯天数/批量停顿/测试钩子全部来自 application.properties
 * （dingtalk.sync.*），改后需重启后端生效。</p>
 */
@Service
public class DingTalkAttendanceSyncService {
    private static final Logger log = LoggerFactory.getLogger(DingTalkAttendanceSyncService.class);
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** token 失效的 errcode（钉钉：不合法的调用凭证 / 凭证过期类）。 */
    private static final Set<Integer> TOKEN_ERRCODES = Set.of(40001, 41001, 42001);
    /** 打卡结果严重度（取当天最严重的一条存 timeResult）。 */
    private static final Map<String, Integer> TIME_RESULT_SEVERITY = Map.of(
            "Normal", 0, "NotSigned", 2, "Early", 3, "Late", 4, "SeriousLate", 5, "Absenteeism", 6);
    private static final Map<String, Integer> LOCATION_SEVERITY = Map.of(
            "Normal", 0, "NotSigned", 2, "Outside", 3);
    /** rawJson 单条上限（MySQL TEXT 64KB，留余量）。 */
    private static final int RAW_JSON_MAX = 60000;

    private final DingTalkAttendanceClient client;
    private final DingTalkService dingTalkService;
    private final MockAttendanceRecordProvider mockProvider;
    private final EmployeeMapper employeeMapper;
    private final AttendanceRecordMapper recordMapper;
    private final SyncRunMapper syncRunMapper;
    private final UserMapper userMapper;
    private final ScheduleMapper scheduleMapper;
    private final ShiftService shiftService;
    private final OperationLogService operationLogService;
    private final NotificationService notificationService;
    private final TransactionTemplate tx;
    private final TransactionTemplate txRequiresNew;

    @Value("${attendance.check.late-tolerance-minutes:15}") private int lateTolerance;
    @Value("${attendance.check.early-tolerance-minutes:15}") private int earlyTolerance;
    @Value("${dingtalk.sync.enabled:true}") private boolean syncEnabled;
    @Value("${dingtalk.sync.lookback-days:3}") private int lookbackDays;
    @Value("${dingtalk.sync.pause-ms:200}") private long pauseMs;
    @Value("${dingtalk.sync.test-fail-write:false}") private boolean testFailWrite;

    public DingTalkAttendanceSyncService(DingTalkAttendanceClient client,
                                         DingTalkService dingTalkService,
                                         MockAttendanceRecordProvider mockProvider,
                                         EmployeeMapper employeeMapper,
                                         AttendanceRecordMapper recordMapper,
                                         SyncRunMapper syncRunMapper,
                                         UserMapper userMapper,
                                         ScheduleMapper scheduleMapper,
                                         ShiftService shiftService,
                                         OperationLogService operationLogService,
                                         NotificationService notificationService,
                                         PlatformTransactionManager txManager) {
        this.client = client;
        this.dingTalkService = dingTalkService;
        this.mockProvider = mockProvider;
        this.employeeMapper = employeeMapper;
        this.recordMapper = recordMapper;
        this.syncRunMapper = syncRunMapper;
        this.userMapper = userMapper;
        this.scheduleMapper = scheduleMapper;
        this.shiftService = shiftService;
        this.operationLogService = operationLogService;
        this.notificationService = notificationService;
        this.tx = new TransactionTemplate(txManager);
        this.txRequiresNew = new TransactionTemplate(txManager);
        this.txRequiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 定时开关（application.properties 的 dingtalk.sync.enabled）。 */
    public boolean isSyncEnabled() { return syncEnabled; }
    /** 回溯天数（application.properties 的 dingtalk.sync.lookback-days）。 */
    public int getLookbackDays() { return lookbackDays; }

    /** 同步失败时的异常（拉取失败、校验失败、钉钉返回非 0 errcode 都走这里）。 */
    public static class DingTalkSyncException extends RuntimeException {
        public DingTalkSyncException(String message) { super(message); }
        public DingTalkSyncException(String message, Throwable cause) { super(message, cause); }
    }

    /**
     * 同步一段日期的打卡记录（手动同步与定时任务共用）。
     * 返回的 Map 供前端与接口调用方展示：status SUCCESS/FAILED、runId、source、
     * start/end、dept、totalUsers、successCount、failCount、newRecords、
     * updatedRecords、skippedUsers、emptyDays、records（新增+更新）、employees、
     * error、durationMs、triggeredBy。失败时 HTTP 仍返回 200，由 status 区分，
     * 前端按 status 弹成功/失败提示。
     */
    public Map<String, Object> syncRange(LocalDate start, LocalDate end, String deptName,
                                         String triggeredBy, Long operatorId, String operatorName) {
        if (start == null || end == null || end.isBefore(start)) {
            throw new IllegalArgumentException("同步日期范围无效：start=" + start + "，end=" + end);
        }
        long t0 = System.currentTimeMillis();
        SyncRun run = createRun(start, end, deptName, triggeredBy, operatorId, operatorName);
        String source = client.isMockMode() ? "MOCK" : "DINGTALK";
        FetchOutcome fetched = null;
        try {
            // ---- 阶段 1：拉取（无事务，全部放内存） ----
            fetched = client.isMockMode()
                    ? fetchMock(start, end, deptName)
                    : fetchReal(start, end, deptName);
            // ---- 阶段 2：写库（一个事务） ----
            WriteOutcome written = writeAll(run, fetched.days);
            long durationMs = System.currentTimeMillis() - t0;
            final int totalUsers = fetched.totalUsers;
            final int skippedUsers = fetched.skippedUsers;
            txRequiresNew.executeWithoutResult(s -> {
                run.setStatus("SUCCESS");
                run.setTotalUsers(totalUsers);
                run.setSuccessCount(written.employeesWritten);
                run.setFailCount(0);
                run.setNewRecords(written.newRecords);
                run.setUpdatedRecords(written.updatedRecords);
                run.setSkippedUsers(skippedUsers);
                run.setDurationMs(durationMs);
                syncRunMapper.updateById(run);
            });
            operationLogService.log("钉钉同步", "钉钉考勤每日同步", "SyncRun", String.valueOf(run.getId()),
                    "同步 " + start + " 至 " + end + "（" + ("SCHEDULED".equals(triggeredBy) ? "定时任务" : "手动同步")
                    + (deptName == null ? "，全部部门" : "，" + deptName) + "）：" + fetched.totalUsers + " 人，"
                    + "新增 " + written.newRecords + " 条、更新 " + written.updatedRecords + " 条打卡记录",
                    null);
            Map<String, Object> m = resultMap(run, source, start, end, deptName, triggeredBy);
            m.put("status", "SUCCESS");
            m.put("durationMs", durationMs);
            m.put("emptyDays", fetched.emptyDays);
            return m;
        } catch (Exception e) {
            // 写库事务已回滚（本次同步零落库）；同步记录与通知、操作日志走独立事务，不受回滚影响。
            long durationMs = System.currentTimeMillis() - t0;
            String error = e.getMessage() == null ? e.toString() : e.getMessage();
            log.error("钉钉考勤同步失败（runId={}，{} 至 {}）：{}", run.getId(), start, end, error, e);
            if (fetched != null) run.setTotalUsers(fetched.totalUsers);
            failRun(run, error, durationMs);
            operationLogService.log("钉钉同步", "钉钉考勤同步失败", "SyncRun", String.valueOf(run.getId()),
                    "同步 " + start + " 至 " + end + "（" + ("SCHEDULED".equals(triggeredBy) ? "定时任务" : "手动同步")
                    + (deptName == null ? "，全部部门" : "，" + deptName) + "）失败，已回滚，未保存任何打卡记录："
                    + truncate(error, 400),
                    null);
            notifyAdminsOnFailure(start, end, triggeredBy, error);
            Map<String, Object> m = resultMap(run, source, start, end, deptName, triggeredBy);
            m.put("status", "FAILED");
            m.put("durationMs", durationMs);
            m.put("error", error);
            return m;
        }
    }

    // ------------------------------------------------------------ 运行记录
    private SyncRun createRun(LocalDate start, LocalDate end, String deptName,
                              String triggeredBy, Long operatorId, String operatorName) {
        SyncRun run = new SyncRun();
        run.setStartDate(start);
        run.setEndDate(end);
        run.setStatus("RUNNING");
        run.setTriggeredBy(triggeredBy);
        run.setOperatorId(operatorId);
        run.setOperatorName(operatorName);
        txRequiresNew.executeWithoutResult(s -> syncRunMapper.insert(run));
        return run;
    }

    private void failRun(SyncRun run, String error, long durationMs) {
        try {
            txRequiresNew.executeWithoutResult(s -> {
                run.setStatus("FAILED");
                run.setErrorMessage(truncate(error, 2000));
                run.setDurationMs(durationMs);
                syncRunMapper.updateById(run);
            });
        } catch (Exception ex) {
            log.error("同步记录置 FAILED 失败（runId={}）：{}", run.getId(), ex.getMessage(), ex);
        }
    }

    /** 同步失败时给全部启用的管理员与人事发站内通知（SYSTEM 类型）。 */
    private void notifyAdminsOnFailure(LocalDate start, LocalDate end, String triggeredBy, String error) {
        try {
            List<Long> userIds = new ArrayList<>();
            for (Role role : List.of(Role.ADMIN, Role.HR)) {
                for (User u : userMapper.findByRole(role)) {
                    if (u.isEnabled()) userIds.add(u.getId());
                }
            }
            notificationService.notifyUsers(userIds, "SYSTEM", "钉钉考勤同步失败",
                    "钉钉考勤同步失败（" + start + " 至 " + end + "，"
                    + ("SCHEDULED".equals(triggeredBy) ? "定时任务" : "手动同步") + "）："
                    + truncate(error, 400) + "（已回滚，未保存任何打卡记录；详见操作日志与同步记录）",
                    null);
        } catch (Exception ex) {
            log.error("同步失败通知发送失败：{}", ex.getMessage(), ex);
        }
    }

    private Map<String, Object> resultMap(SyncRun run, String source, LocalDate start, LocalDate end,
                                          String deptName, String triggeredBy) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("runId", run.getId());
        m.put("source", source);
        m.put("start", start.toString());
        m.put("end", end.toString());
        m.put("dept", deptName);
        m.put("triggeredBy", triggeredBy);
        m.put("totalUsers", run.getTotalUsers());
        m.put("successCount", run.getSuccessCount());
        m.put("failCount", run.getFailCount());
        m.put("newRecords", run.getNewRecords());
        m.put("updatedRecords", run.getUpdatedRecords());
        m.put("skippedUsers", run.getSkippedUsers());
        m.put("records", (run.getNewRecords() == null ? 0 : run.getNewRecords())
                + (run.getUpdatedRecords() == null ? 0 : run.getUpdatedRecords()));
        m.put("employees", run.getTotalUsers());
        return m;
    }

    // ------------------------------------------------------------ 拉取阶段
    /** 拉取结果：按（员工 + 日期）归一化后的待写记录 + 统计。 */
    private static class FetchOutcome {
        final List<DayRecord> days;
        final int totalUsers;
        final int skippedUsers;
        final int emptyDays;
        FetchOutcome(List<DayRecord> days, int totalUsers, int skippedUsers, int emptyDays) {
            this.days = days; this.totalUsers = totalUsers;
            this.skippedUsers = skippedUsers; this.emptyDays = emptyDays;
        }
    }

    /** 归一化后的单人单日打卡（写库阶段直接 upsert）。 */
    private static class DayRecord {
        Long employeeId;
        LocalDate workDate;
        List<LocalTime> punches = new ArrayList<>();
        String timeResult;
        String locationResult;
        String isLegal;
        String invalidRecordType;
        String invalidRecordMsg;
        String sourceType;
        String deviceId;
        Long classId;
        Long groupId;
        Long planId;
        String rawJson;
        String source;
    }

    /** 写库结果。 */
    private static class WriteOutcome {
        int newRecords;
        int updatedRecords;
        int employeesWritten;
    }

    /** 演示模式拉取：Mock 生成（不写库），再按排班轻推 timeResult。 */
    private FetchOutcome fetchMock(LocalDate start, LocalDate end, String deptName) {
        List<DayRecord> days = new ArrayList<>();
        Set<Long> users = new LinkedHashSet<>();
        int emptyDays = 0;
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            for (AttendanceRecord rec : mockProvider.generateRecords(d)) {
                Employee e = employeeMapper.selectById(rec.getEmployeeId());
                if (e == null) continue;
                if (deptName != null && !deptName.equals(e.getDeptName())) continue;
                users.add(e.getId());
                DayRecord day = new DayRecord();
                day.employeeId = e.getId();
                day.workDate = d;
                day.punches = new ArrayList<>(rec.getPunches());
                day.source = "MOCK";
                day.timeResult = deriveMockTimeResult(rec, d);
                day.locationResult = "Normal";
                day.isLegal = "Y";
                day.rawJson = "{\"mock\":true,\"punches\":" + Jsons.write(rec.getPunches()) + "}";
                days.add(day);
            }
        }
        return new FetchOutcome(days, users.size(), 0, emptyDays);
    }

    /** Mock 的 timeResult 轻推：按排班段与 15 分钟容忍算迟到/早退（演示数据用）。 */
    private String deriveMockTimeResult(AttendanceRecord rec, LocalDate date) {
        if (rec.getPunches() == null || rec.getPunches().isEmpty()) return "NotSigned";
        Schedule sch = scheduleMapper.findByEmployeeIdAndWorkDate(rec.getEmployeeId(), date).orElse(null);
        if (sch == null) return "Normal";
        List<SegmentCheck.SegDef> defs;
        if (sch.getShiftId() != null) {
            Shift shift = shiftService.getOrNull(sch.getShiftId());
            defs = shift != null ? SegmentCheck.segmentsOf(shift)
                    : SegmentCheck.singleSegment(sch.getStartTime(), sch.getEndTime());
        } else {
            defs = SegmentCheck.singleSegment(sch.getStartTime(), sch.getEndTime());
        }
        if (defs.isEmpty() || defs.get(0).start() == null) return "Normal";
        LocalTime first = rec.getPunches().get(0);
        LocalTime last = rec.getPunches().get(rec.getPunches().size() - 1);
        if (first.isAfter(defs.get(0).start().plusMinutes(lateTolerance))) return "Late";
        SegmentCheck.SegDef lastDef = defs.get(defs.size() - 1);
        if (!lastDef.overnight() && lastDef.end() != null
                && last.isBefore(lastDef.end().minusMinutes(earlyTolerance))) return "Early";
        return "Normal";
    }

    /** 真实模式拉取：list（主）+ listRecord（补明细），按 50 人一批、7 天一段分页拉全。 */
    private FetchOutcome fetchReal(LocalDate start, LocalDate end, String deptName) {
        List<Employee> employees = deptName == null
                ? employeeMapper.selectList(null)
                : employeeMapper.findByDeptName(deptName);
        List<Employee> targets = employees.stream()
                .filter(e -> e.getUserid() != null && !e.getUserid().isBlank())
                .toList();
        Map<String, Employee> byUserid = new HashMap<>();
        targets.forEach(e -> byUserid.put(e.getUserid(), e));
        AtomicReference<String> tokenRef = new AtomicReference<>(client.token());
        // 先按（userid, workDate）收原始打卡点，再归一化
        Map<String, List<JsonNode>> rawByUserDay = new HashMap<>();
        int skippedUsers = 0;
        for (LocalDate w0 = start; !w0.isAfter(end); w0 = w0.plusDays(7)) {
            LocalDate w1 = w0.plusDays(6).isAfter(end) ? end : w0.plusDays(6);
            String from = w0.format(DATE_TIME);
            String to = w1.plusDays(1).atStartOfDay().minusSeconds(1).format(DATE_TIME);
            for (int i = 0; i < targets.size(); i += 50) {
                List<String> chunk = targets.subList(i, Math.min(i + 50, targets.size()))
                        .stream().map(Employee::getUserid).toList();
                // 主接口：打卡结果（分页）
                int offset = 0;
                while (true) {
                    int off = offset;
                    JsonNode resp = callWithRetry(tokenRef,
                            t -> client.listPunchResults(t, from, to, chunk, off, 50));
                    checkErrcode(resp, "/attendance/list");
                    for (JsonNode item : resp.path("recordresult")) {
                        addRaw(rawByUserDay, item);
                    }
                    if (!resp.path("hasMore").asBoolean(false)) break;
                    offset += 50;
                }
                // 补充接口：打卡详情（无分页参数）
                JsonNode detail = callWithRetry(tokenRef,
                        t -> client.listPunchDetails(t, chunk, from, to));
                checkErrcode(detail, "/attendance/listrecord");
                for (JsonNode item : detail.path("recordresult")) {
                    addRaw(rawByUserDay, item);
                }
                pauseBetweenChunks();
            }
        }
        // 归一化：按（员工 + 日期）合并
        List<DayRecord> days = new ArrayList<>();
        int emptyDays = 0;
        Set<Long> users = new LinkedHashSet<>();
        for (Map.Entry<String, List<JsonNode>> en : rawByUserDay.entrySet()) {
            String[] parts = en.getKey().split("\\|", 2);
            Employee e = byUserid.get(parts[0]);
            if (e == null) { skippedUsers++; continue; }
            LocalDate workDate = LocalDate.parse(parts[1]);
            DayRecord day = mergeDay(e.getId(), workDate, en.getValue());
            if (day == null) { emptyDays++; continue; }
            users.add(e.getId());
            days.add(day);
        }
        return new FetchOutcome(days, targets.size(), skippedUsers, emptyDays);
    }

    /** 原始打卡点按（userid|workDate）收进 map；workDate 从毫秒时间戳取日期。 */
    private void addRaw(Map<String, List<JsonNode>> rawByUserDay, JsonNode item) {
        String userid = item.path("userId").asText("");
        long workDateMs = item.path("workDate").asLong(0);
        if (userid.isBlank() || workDateMs <= 0) {
            throw new DingTalkSyncException("钉钉返回的打卡记录缺少 userId 或 workDate："
                    + truncate(item.toString(), 300));
        }
        LocalDate workDate = LocalDateTime.ofInstant(Instant.ofEpochMilli(workDateMs),
                ZoneId.systemDefault()).toLocalDate();
        rawByUserDay.computeIfAbsent(userid + "|" + workDate, k -> new ArrayList<>()).add(item);
    }

    /** 打卡点去重键：userid|workDate|checkType|planCheckTime|userCheckTime。 */
    private String punchKey(JsonNode item) {
        return item.path("userId").asText("") + "|"
                + item.path("workDate").asText("") + "|"
                + item.path("checkType").asText("") + "|"
                + item.path("planCheckTime").asText("") + "|"
                + item.path("userCheckTime").asText("");
    }

    /** 把同一员工同一天的全部打卡点合并成一条 DayRecord；无有效打卡点时返回 null（当天不写库）。 */
    private DayRecord mergeDay(Long employeeId, LocalDate workDate, List<JsonNode> items) {
        // 按去重键合并：list 与 listRecord 的同一打卡点只保留一条（listRecord 的节点字段更全，优先）。
        Map<String, JsonNode> merged = new LinkedHashMap<>();
        for (JsonNode item : items) {
            String key = punchKey(item);
            JsonNode prev = merged.get(key);
            if (prev == null || item.hasNonNull("sourceType") || item.hasNonNull("deviceId")) {
                merged.put(key, item);
            }
        }
        // 有效打卡点：invalidRecordType 为空的才计入打卡时间
        TreeMap<Long, LocalTime> punchesByMs = new TreeMap<>();
        String timeResult = null;
        String locationResult = null;
        String isLegal = null;
        Set<String> invalidTypes = new LinkedHashSet<>();
        List<String> invalidMsgs = new ArrayList<>();
        Map<String, Integer> sourceTypeCount = new HashMap<>();
        String deviceId = null;
        Long classId = null, groupId = null, planId = null;
        List<JsonNode> rawList = new ArrayList<>();
        for (JsonNode item : merged.values()) {
            rawList.add(item);
            String tr = item.path("timeResult").asText("");
            if (!tr.isBlank()) {
                if (timeResult == null || severity(tr) > severity(timeResult)) timeResult = tr;
            }
            String lr = item.path("locationResult").asText("");
            if (!lr.isBlank()) {
                if (locationResult == null || LOCATION_SEVERITY.getOrDefault(lr, 0)
                        > LOCATION_SEVERITY.getOrDefault(locationResult, 0)) locationResult = lr;
            }
            String legal = item.path("isLegal").asText("");
            if (!legal.isBlank()) isLegal = "N".equals(legal) ? "N" : isLegal == null ? "Y" : isLegal;
            String invType = item.path("invalidRecordType").asText("");
            if (!invType.isBlank()) invalidTypes.add(invType);
            String invMsg = item.path("invalidRecordMsg").asText("");
            if (!invMsg.isBlank()) invalidMsgs.add(invMsg);
            String st = item.path("sourceType").asText("");
            if (!st.isBlank()) sourceTypeCount.merge(st, 1, Integer::sum);
            if (deviceId == null && item.hasNonNull("deviceId")) deviceId = item.path("deviceId").asText(null);
            if (classId == null) classId = item.path("classId").asLong(0) == 0 ? null : item.path("classId").asLong();
            if (groupId == null) groupId = item.path("groupId").asLong(0) == 0 ? null : item.path("groupId").asLong();
            if (planId == null) planId = item.path("planId").asLong(0) == 0 ? null : item.path("planId").asLong();
            if (invType.isBlank()) {
                long ms = item.path("userCheckTime").asLong(0);
                if (ms > 0) {
                    LocalDateTime dt = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), ZoneId.systemDefault());
                    punchesByMs.put(ms, dt.toLocalTime());
                }
            }
        }
        if (punchesByMs.isEmpty()) return null;
        DayRecord day = new DayRecord();
        day.employeeId = employeeId;
        day.workDate = workDate;
        day.punches = new ArrayList<>(punchesByMs.values());
        day.timeResult = timeResult;
        day.locationResult = locationResult;
        day.isLegal = isLegal;
        day.invalidRecordType = invalidTypes.isEmpty() ? null : String.join(";", invalidTypes);
        day.invalidRecordMsg = invalidMsgs.isEmpty() ? null : truncate(String.join("；", invalidMsgs), 500);
        day.sourceType = sourceTypeCount.entrySet().stream()
                .max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
        day.deviceId = deviceId;
        day.classId = classId;
        day.groupId = groupId;
        day.planId = planId;
        day.source = "DINGTALK";
        String raw = Jsons.write(rawList);
        day.rawJson = raw.length() > RAW_JSON_MAX ? raw.substring(0, RAW_JSON_MAX) + "...(truncated)" : raw;
        return day;
    }

    private int severity(String timeResult) {
        return TIME_RESULT_SEVERITY.getOrDefault(timeResult, 0);
    }

    // ------------------------------------------------------------ 写库阶段
    /** 写库（一个事务）：按（员工 + 日期）幂等 upsert + 同步记录置 SUCCESS 的更新。 */
    private WriteOutcome writeAll(SyncRun run, List<DayRecord> days) {
        WriteOutcome out = new WriteOutcome();
        Set<Long> employeesWritten = new LinkedHashSet<>();
        tx.executeWithoutResult(status -> {
            int written = 0;
            for (DayRecord d : days) {
                AttendanceRecord rec = recordMapper
                        .findByEmployeeIdAndWorkDate(d.employeeId, d.workDate).orElse(null);
                boolean isNew = rec == null;
                if (isNew) {
                    rec = new AttendanceRecord();
                    rec.setEmployeeId(d.employeeId);
                    rec.setWorkDate(d.workDate);
                }
                rec.setPunches(new ArrayList<>(d.punches));
                rec.setWorkHours(AttendanceRecord.pairHours(d.punches));
                rec.setSource(d.source);
                rec.setTimeResult(d.timeResult);
                rec.setLocationResult(d.locationResult);
                rec.setIsLegal(d.isLegal);
                rec.setInvalidRecordType(d.invalidRecordType);
                rec.setInvalidRecordMsg(d.invalidRecordMsg);
                rec.setSourceType(d.sourceType);
                rec.setDeviceId(d.deviceId);
                rec.setDingtalkClassId(d.classId);
                rec.setDingtalkGroupId(d.groupId);
                rec.setDingtalkPlanId(d.planId);
                rec.setRawJson(d.rawJson);
                rec.prepareForSave();
                Db.save(recordMapper, rec);
                if (isNew) out.newRecords++; else out.updatedRecords++;
                employeesWritten.add(d.employeeId);
                written++;
                // 测试钩子：写库中途主动失败，验证整单回滚（默认关闭，见 application.properties）。
                if (testFailWrite && written == 1) {
                    throw new DingTalkSyncException(
                            "测试注入：模拟写库中途失败（dingtalk.sync.test-fail-write=true），本次同步应整体回滚");
                }
            }
            out.employeesWritten = employeesWritten.size();
        });
        return out;
    }

    // ------------------------------------------------------------ 调用工具
    private void checkErrcode(JsonNode resp, String api) {
        if (resp == null) throw new DingTalkSyncException("调用钉钉接口 " + api + " 无响应");
        int errcode = resp.path("errcode").asInt(-1);
        if (errcode != 0) {
            throw new DingTalkSyncException("调用钉钉接口 " + api + " 失败（errcode=" + errcode + "）："
                    + resp.path("errmsg").asText(""));
        }
    }

    private boolean isTokenError(JsonNode resp) {
        return resp != null && TOKEN_ERRCODES.contains(resp.path("errcode").asInt(-1));
    }

    /**
     * 带 token 刷新与重试的钉钉调用：token 失效（40001/41001/42001）时刷新一次重试；
     * 网络异常最多重试 2 次（退避 500ms → 1000ms），仍失败则抛错、整单回滚。
     */
    private JsonNode callWithRetry(AtomicReference<String> tokenRef, Function<String, JsonNode> call) {
        boolean tokenRefreshed = false;
        int attempts = 0;
        while (true) {
            try {
                JsonNode resp = call.apply(tokenRef.get());
                if (isTokenError(resp) && !tokenRefreshed) {
                    tokenRefreshed = true;
                    log.info("钉钉 access_token 失效，重新获取后重试");
                    tokenRef.set(client.token());
                    continue;
                }
                return resp;
            } catch (RuntimeException e) {
                if (++attempts > 2) {
                    throw new DingTalkSyncException("调用钉钉接口失败（已重试 2 次）：" + e.getMessage(), e);
                }
                sleepQuietly(500L * attempts);
            }
        }
    }

    private void pauseBetweenChunks() {
        // 批量停顿来自 application.properties 的 dingtalk.sync.pause-ms
        if (pauseMs > 0) sleepQuietly(pauseMs);
    }

    private void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DingTalkSyncException("同步被中断", e);
        }
    }

    private String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) + "..." : s;
    }
}
