package com.attendance.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
* 钉钉考勤 API 客户端：总览页 https://open.dingtalk.com/document/development/attendance-overview
* 下各分组接口的调用封装。
*
* <p>核对说明（2026-12-04，本任务中核对）：总览页本身是索引，只列接口名、不给 endpoint。
* 下面每个方法的 endpoint 来源分三档，代码注释和 README 的接口表里都标明了：</p>
* <ul>
* <li>：在钉钉开放平台子文档或钉钉帮助中心（help.dingtalk.io）子文档里
* 看到完整 URL 和参数，如 getupdatedata、getleavestatus、vacation/quota/init|update、shift/query。</li>
* <li>：在钉钉 API 索引（dingtalk.oapi.* 命名）或 DingTalk Go SDK 文档里
* 看到方法名与完整 URL，如 /attendance/list、/attendance/listrecord、排班系列、shift/list|search、
* isopensmartreport / getattcolumns / getcolumnval。URL 形如
* dingtalk.oapi.attendance.schedule.listbyday 对应 POST /topapi/attendance/schedule/listbyday，
* 与已核对的 topapi 命名规律一致；调用前仍建议对照子文档确认请求体字段。</li>
* <li>：在总览页只看到名字，本任务未在子文档中核对到 endpoint 的接口，
* 用方法抛 UnsupportedOperationException 并给出子文档地址，不写猜测的 URL。</li>
* </ul>
*
* <p>主机说明：新版钉钉文档用 https://api.dingtalk.io，旧版用 https://oapi.dingtalk.com，
* 两者指向同一批 topapi 接口；本系统沿用已有的 dingtalk.base-url（默认 oapi），
* 如遇新版接口返回 host 相关错误，可在 application.properties 里把 base-url 改为 api.dingtalk.io。</p>
*
* <p>权限（按接口分组，创建企业内部应用时申请）：</p>
* <ul>
* <li>考勤数据读：qyapi_get_attendance_data —— getupdatedata、getleavestatus、打卡结果/详情</li>
* <li>考勤组读：qyapi_attendance_group_read —— 排班/班次查询、组详情</li>
* <li>考勤组管理：qyapi_attendance_group_manage —— 排班制考勤组排班</li>
* <li>假期管理：qyapi_holiday_manage —— 假期余额初始化 / 批量更新</li>
* </ul>
*/
@Service
public class DingTalkAttendanceClient {
private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

private final RestTemplate restTemplate;
private final DingTalkService dingTalkService;
private final ObjectMapper mapper = new ObjectMapper();

@Value("${dingtalk.base-url:https://oapi.dingtalk.com}") private String baseUrl;

public DingTalkAttendanceClient(RestTemplate restTemplate, DingTalkService dingTalkService) {
this.restTemplate = restTemplate;
this.dingTalkService = dingTalkService;
}

/** 取 token：复用 DingTalkService.getAccessToken（GET /gettoken，有效期 2 小时）。 */
public String token() { return dingTalkService.getAccessToken();}

/** 是否处于演示模式：mock-mode=true 或 AppKey 仍是占位值时，不应调用真实接口。 */
public boolean isMockMode() { return dingTalkService.isMockMode();}

// ------------------------------------------------------------------ 通用调用
/** JSON POST 到 baseUrl + path，token 放 query。返回响应 JSON（即使 errcode!= 0 也原样返回，由调用方判断）。 */
public JsonNode postJson(String path, String token, Map<String, Object> body) {
String url = baseUrl + path + "?access_token=" + token;
HttpHeaders headers = new HttpHeaders();
headers.setContentType(MediaType.APPLICATION_JSON);
HttpEntity<Map<String, Object>> req = new HttpEntity<>(body == null? Map.of(): body, headers);
ResponseEntity<JsonNode> resp = restTemplate.exchange(url, HttpMethod.POST, req, JsonNode.class);
return resp.getBody();
}

/** 表单 POST（getupdatedata 文档示例用的就是 application/x-www-form-urlencoded）。 */
public JsonNode postForm(String path, String token, Map<String, String> fields) {
String url = baseUrl + path + "?access_token=" + token;
HttpHeaders headers = new HttpHeaders();
headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
fields.forEach(form::add);
HttpEntity<MultiValueMap<String, String>> req = new HttpEntity<>(form, headers);
ResponseEntity<JsonNode> resp = restTemplate.exchange(url, HttpMethod.POST, req, JsonNode.class);
return resp.getBody();
}

// ============================================================ 1. 考勤打卡
/**
* 获取用户考勤数据。
* POST /topapi/attendance/getupdatedata
* 文档：https://open.dingtalk.com/document/development/obtain-the-attendance-update-data
* （更新于 2026-06-23）。一次只查一个用户、一天：body {userid, work_date}，
* work_date 形如 "2021-01-14 00:00:00"；返回 result.attendance_result_list
* （time_result: Normal/Early/Late/SeriousLate/Absenteeism/NotSigned）、
* check_record_list、approve_list（biz_type 1 加班 / 2 出差外出 / 3 请假）。
*/
public JsonNode getUpdateData(String token, String userid, LocalDate workDate) {
return postForm("/topapi/attendance/getupdatedata", token, Map.of(
"userid", userid,
"work_date", workDate.format(DATE_TIME)));
}

/**
* 获取打卡结果（批量，每日同步主接口）。
* POST https://oapi.dingtalk.com/attendance/list
* 文档：https://open.dingtalk.com/document/development/attendance-clock-in-record-is-open
* 的姊妹篇“获取打卡结果”（更新于 2026-11-09，2026-12-04 由浏览器打开子文档核对）。
* 请求体：workDateFrom / workDateTo（yyyy-MM-dd HH:mm:ss，HH:mm:ss 可用 00:00:00，
* 返回该日期 0 点到 24 点结果；两者相隔最多 7 天，含 7 天）、userIdList（String[]，
* 最大值 50）、offset（首次 0，下次传之前 offset+limit）、limit（最大值 50）、
* isI18n（选填）。权限：考勤数据读。说明：不支持查询半年以前的数据；当天有排班
* 无打卡时返回当天排班卡点信息（不返回空）；同一员工一天多次打卡只返回按排班的
* 记录（如上午、下午各一条）。响应：recordresult[]、hasMore、errmsg、errcode。
*/
public JsonNode listPunchResults(String token, String workDateFrom, String workDateTo,
                                 List<String> userIdList, int offset, int limit) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("workDateFrom", workDateFrom);
    body.put("workDateTo", workDateTo);
    body.put("userIdList", userIdList);
    body.put("offset", offset);
    body.put("limit", limit);
    return postJson("/attendance/list", token, body);
}

/**
* 获取打卡详情（批量，每日同步的补充接口，用于补明细字段与审计）。
* POST https://oapi.dingtalk.com/attendance/listrecord
* 文档：https://open.dingtalk.com/document/development/attendance-clock-in-record-is-open
* （更新于 2026-11-09，2026-12-04 由浏览器打开核对）。文档请求示例用
* application/x-www-form-urlencoded：参数 userIds（List，最大值 50，本方法按
* 文档示例传 JSON 数组字符串）、checkDateFrom / checkDateTo（yyyy-MM-dd HH:mm:ss，
* 相隔最多 7 天，含 7 天；注意起止时刻决定取数范围，如传 "2021-12-01 10:00:00"
* 则 09:00 的打卡取不到）、isI18n（选填，海外企业 true）。权限：考勤数据读。
* 说明：不支持查询 180 天之前的数据；当天有排班无打卡时返回空；返回全部打卡明细，
* 包括迟到、作弊打卡等需二次确认的无效打卡，需按 invalidRecordType / isLegal /
* invalidRecordMsg 过滤；考勤信息同步可能延迟。响应：recordresult[]、errmsg、errcode。
*/
public JsonNode listPunchDetails(String token, List<String> userIds,
                                 String checkDateFrom, String checkDateTo) {
    Map<String, String> fields = new LinkedHashMap<>();
    try {
        fields.put("userIds", mapper.writeValueAsString(userIds));
    } catch (Exception e) {
        fields.put("userIds", userIds.toString());
    }
    fields.put("checkDateFrom", checkDateFrom);
    fields.put("checkDateTo", checkDateTo);
    fields.put("isI18n", "false");
    return postForm("/attendance/listrecord", token, fields);
}

/**
* 获取打卡结果（旧版接口，注意不是 topapi 前缀）。
* POST https://oapi.dingtalk.com/attendance/list
* 来源：DingTalk Go SDK 文档（AttendanceCheckinList）与钉钉 API 索引
* dingtalk.oapi.attendance.list。请求体字段请对照子文档确认，本方法直接透传调用方给的 body。
* 注意：每日同步请用上面带参数的 listPunchResults（已按官方文档核对），
* 本方法只保留给 /api/dingtalk/punch/list 透传接口用。
*/
public JsonNode getPunchResult(String token, Map<String, Object> body) {
return postJson("/attendance/list", token, body);
}

/**
* 获取打卡详情。
* POST https://oapi.dingtalk.com/attendance/listrecord
* 来源：DingTalk Go SDK 文档（AttendanceListRecord）与钉钉 API 索引
* dingtalk.oapi.attendance.listRecord。请求体透传。
* 注意：每日同步请用上面带参数的 listPunchDetails（已按官方文档核对，表单提交），
* 本方法只保留给 /api/dingtalk/punch/listrecord 透传接口用。
*/
public JsonNode getPunchDetails(String token, Map<String, Object> body) {
return postJson("/attendance/listrecord", token, body);
}

/**
* 上传打卡记录（硬件考勤机等向钉钉同步打卡用，本系统不主动调用）。
* POST /topapi/attendance/record/upload
* 来源：DingTalk Go SDK 文档（AttendanceRecordUpload）。
* 出于范围考虑，本方法只做透传，不在本系统任何流程里调用。
*/
public JsonNode uploadPunchRecords(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/record/upload", token, body);
}

// ============================================================ 2. 考勤排班
/**
* 查询成员排班信息。
* POST /topapi/attendance/schedule/listbyday
* 来源：DingTalk Go SDK 文档（AttendanceScheduleListByDay）与钉钉 API 索引
* dingtalk.oapi.attendance.schedule.listbyday。请求体透传（字段请对照子文档）。
*/
public JsonNode listScheduleByDay(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/schedule/listbyday", token, body);
}

/**
* 批量查询人员排班信息。
* POST /topapi/attendance/schedule/listbyusers
* 来源：DingTalk Go SDK 文档（AttendanceScheduleListByUsers）与钉钉 API 索引
* dingtalk.oapi.attendance.schedule.listbyusers。请求体透传。
*/
public JsonNode listScheduleByUsers(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/schedule/listbyusers", token, body);
}

/**
* 查询排班打卡结果。
* POST /topapi/attendance/schedule/result/listbyids
* 来源：DingTalk Go SDK 文档（AttendanceScheduleResultListByIDs）与钉钉 API 索引
* dingtalk.oapi.attendance.schedule.result.listbyids。请求体透传。
*/
public JsonNode listScheduleResultByIds(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/schedule/result/listbyids", token, body);
}

/**
* 查询企业考勤排班详情。
* POST /topapi/attendance/listschedule
* 来源：DingTalk Go SDK 文档（AttendanceListSchedule）与钉钉 API 索引
* dingtalk.oapi.attendance.listschedule。请求体透传。
*/
public JsonNode listSchedule(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/listschedule", token, body);
}

/**
* 批量查询成员排班概要信息。
* POST /topapi/attendance/schedule/shift/listbydays
* 来源：钉钉 API 索引 dingtalk.oapi.attendance.schedule.shift.listbydays。请求体透传。
*/
public JsonNode listScheduleSummaries(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/schedule/shift/listbydays", token, body);
}

/**
* 排班制考勤组排班（把排班写回钉钉）。
* POST /topapi/attendance/group/schedule/async
* 来源：DingTalk Go SDK 文档（AttendanceScheduleGroupASync）与钉钉 API 索引
* dingtalk.oapi.attendance.group.schedule.async。请求体透传。
*/
public JsonNode scheduleGroupAsync(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/group/schedule/async", token, body);
}

// ============================================================ 3. 考勤班次
/**
* 获取班次详情。
* POST /topapi/attendance/shift/query（新版文档 host 为 api.dingtalk.io，见类注释）
* 来源：钉钉帮助中心“获取班次详情”子文档。body {op_user_id, shift_id}，
* 返回 shift_setting / sections / punches / rests 等。
*/
public JsonNode getShiftDetail(String token, String opUserId, long shiftId) {
return postJson("/topapi/attendance/shift/query", token,
Map.of("op_user_id", opUserId, "shift_id", shiftId));
}

/**
* 企业班次分批查询。
* POST /topapi/attendance/shift/list —— 来源：钉钉 API 索引 dingtalk.oapi.attendance.shift.list。请求体透传。
*/
public JsonNode listShifts(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/shift/list", token, body);
}

/**
* 按名称搜索班次。
* POST /topapi/attendance/shift/search —— 来源：钉钉 API 索引 dingtalk.oapi.attendance.shift.search。请求体透传。
*/
public JsonNode searchShift(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/shift/search", token, body);
}

/**
* 查询历史班次。
* POST /topapi/attendance/shift/history/query —— 来源：钉钉 API 索引
* dingtalk.oapi.attendance.shift.history.query。请求体透传。
*/
public JsonNode queryShiftHistory(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/shift/history/query", token, body);
}

/** 获取考勤组列表详情。POST /topapi/attendance/getsimplegroups —— 来源：钉钉 API 索引 dingtalk.oapi.attendance.getsimplegroups。请求体透传。 */
public JsonNode getSimpleGroups(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/getsimplegroups", token, body);
}

// ============================================================ 4. 假勤审批
/**
* 查询请假状态。
* POST /topapi/attendance/getleavestatus
* 来源：钉钉帮助中心“查询请假状态”子文档与 SegmentFault 钉钉打卡小工具文章。
* body {userid_list（逗号分隔，最多 100 人）, start_time（毫秒时间戳）, end_time（毫秒时间戳）,
* offset, size（最大 20）}，查询跨度最长 180 天；返回 leave_status[]，
* 每项含 duration_unit（percent_day/percent_hour）、duration_percent（×100，如 100=1 天）、
* start_time/end_time（毫秒）。权限：qyapi_get_attendance_data。
*/
public JsonNode getLeaveStatus(String token, List<String> useridList, long startMs, long endMs, int offset, int size) {
return postJson("/topapi/attendance/getleavestatus", token, Map.of(
"userid_list", String.join(",", useridList),
"start_time", startMs, "end_time", endMs,
"offset", offset, "size", size));
}

/**
* 计算请假时长。
* 总览页列出的“计算请假时长”对应钉钉 API 名 dingtalk.oapi.attendance.getleaveapproveduration，
* 按 topapi 命名规律应为 POST /topapi/attendance/getleaveapproveduration，但本任务未在
* 子文档中核对到完整 URL 与请求体，因此不在此写出猜测的调用；如需使用请先打开子文档核对后再实现。
* 子文档参考：https://open.dingtalk.com/document/development/attendance-overview
*/
public JsonNode getLeaveApproveDuration(String token, Map<String, Object> body) {
throw new UnsupportedOperationException(
"计算请假时长接口未接线：总览页只给出接口名 getleaveapproveduration，"
+ "本任务未在子文档核对到完整 URL 与请求体，未写猜测的调用。"
+ "请先打开钉钉子文档核对后再实现，参考总览页："
+ "https://open.dingtalk.com/document/development/attendance-overview");
}

/**
* 预计算时长（按排班预计算请假/加班/出差可提交的最长时长）。
* 总览页“假勤审批”分组列出“预计算时长”，但本任务未在子文档中找到对应的 topapi endpoint，
* 钉钉“自有 OA 审批同步到钉钉”方案里提到的 GET /api/leave/precalc 是该方案示例系统的
* 自有接口、不是钉钉接口，因此不实现。本地已有等价能力：请假页提交时按排班小时数
* 计算（见 ScheduleService / 请假表单的小时数），如需钉钉侧预计算请核对子文档后再接。
*/
public JsonNode preCalculateDuration(String token, Map<String, Object> body) {
throw new UnsupportedOperationException(
"预计算时长接口未接线：总览页只列出名称，未在子文档中找到对应的钉钉 topapi endpoint，"
+ "不写猜测的 URL。本地请假时长已按排班小时数计算。");
}

// ============================================================ 5. 假期管理
/**
* 初始化假期余额。
* POST /topapi/attendance/vacation/quota/init（新版文档 host 为 api.dingtalk.io，见类注释）
* 来源：钉钉帮助中心“初始化假期余额”子文档。body {op_userid, leave_quotas:[{userid,
* leave_code, start_time, end_time, quota_num_per_day（百分天，1000=10 天）,
* quota_num_per_hour, reason}]}。注意：只支持通过“添加假期规则”接口创建的假期类型，
* 不支持组织内置假期类型。权限：qyapi_holiday_manage。
*/
public JsonNode initVacationQuota(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/vacation/quota/init", token, body);
}

/**
* 批量更新假期余额（在现有余额上加/减，不影响已用额度）。
* POST /topapi/attendance/vacation/quota/update（新版文档 host 为 api.dingtalk.io）
* 来源：钉钉帮助中心“批量更新假期余额”子文档。body {op_userid, leave_quotas:[...]}，
* 字段与 init 相同。权限：qyapi_holiday_manage。
*/
public JsonNode updateVacationQuota(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/vacation/quota/update", token, body);
}

/**
* 查询假期余额 / 批量查询余额变更记录 / 查询用户假期信息 / 假期规则增删改查。
* 总览页“假期管理”分组列出这几项，但本任务未在子文档中核对到它们的 endpoint，
* 不写猜测的 URL；本地假期余额以本系统数据库为准（HolidayBalance 表），
* 如需从钉钉拉取余额请先打开对应子文档核对后再实现。
*/
public JsonNode queryVacationQuota(String token, Map<String, Object> body) {
throw new UnsupportedOperationException(
"查询假期余额接口未接线：总览页只列出名称，本任务未在子文档核对到 endpoint，"
+ "不写猜测的 URL。本地余额以 HolidayBalance 表为准。");
}

// ============================================================ 6. 考勤统计
/**
* 判断是否开启考勤智能报表。
* POST /topapi/attendance/isopensmartreport —— 来源：钉钉 API 索引
* dingtalk.oapi.attendance.isopensmartreport。请求体透传。
*/
public JsonNode isOpenSmartReport(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/isopensmartreport", token, body);
}

/**
* 获取企业考勤报表列（报表有哪些列）。
* POST /topapi/attendance/getattcolumns —— 来源：钉钉 API 索引
* dingtalk.oapi.attendance.getattcolumns。请求体透传。
*/
public JsonNode getAttColumns(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/getattcolumns", token, body);
}

/**
* 获取智能考勤报表的列值。
* POST /topapi/attendance/getcolumnval —— 来源：钉钉 API 索引
* dingtalk.oapi.attendance.getcolumnval。请求体透传。
* 注意：本系统的月度部门报表是本地计算的（ReportService），不依赖此接口；
* 此接口仅用于需要直接拉钉钉智能报表原始列值时对照。
*/
public JsonNode getColumnVal(String token, Map<String, Object> body) {
return postJson("/topapi/attendance/getcolumnval", token, body);
}

/**
* 获取用户考勤数据（同 getUpdateData 的别名入口，供统计类调用方使用）。
* POST /topapi/attendance/getupdatedata —— 已核对，见 getUpdateData。
*/
public JsonNode getUserAttendanceData(String token, String userid, LocalDate workDate) {
return getUpdateData(token, userid, workDate);
}
}
