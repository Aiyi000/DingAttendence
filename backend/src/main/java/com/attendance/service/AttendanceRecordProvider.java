package com.attendance.service;

import com.attendance.model.AttendanceRecord;
import java.time.LocalDate;
import java.util.List;

/**
 * 打卡记录同步接口。
 *
 * 两个实现：
 *  (1) MockAttendanceRecordProvider（@Primary，默认）—— 按排班生成演示打卡数据，系统可端到端运行；
 *  (2) DingTalkAttendanceRecordProvider —— 真实实现，调钉钉“获取用户考勤数据”
 *      POST /topapi/attendance/getupdatedata（文档：
 *      https://open.dingtalk.com/document/development/obtain-the-attendance-update-data），
 *      按员工逐人逐天拉取打卡结果与请假审批单入库。切换方法见该类注释。
 * 另有旧版打卡结果接口 POST /attendance/list 与打卡详情 POST /attendance/listrecord
 * （见 DingTalkAttendanceClient），可用于批量拉取，参数请对照子文档。
 */
public interface AttendanceRecordProvider {
    List<AttendanceRecord> fetchRecords(LocalDate date);
}
