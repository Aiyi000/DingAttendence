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
import java.util.List;
import java.util.Map;

/**
 * 每日核对结果。各段核对明细以 JSON 存 segment_details_json 列；
 * 保存前由调用方调 prepareForSave() 同步，读取时 getSegmentDetails() 懒解析。
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("daily_check_results")
public class DailyCheckResult implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long employeeId;
    private LocalDate workDate;
    private String status;          // NORMAL 正常 / ABNORMAL 异常
    private String reason;          // 如：迟到 25 分钟 / 缺勤 / 请假（年假）/ 早退
    private double scheduledHours;
    private double actualHours;
    private LocalDateTime createdAt = LocalDateTime.now();

    /** 各段核对明细（label / expectedIn / expectedOut / actualIn / actualOut / normal / reason / hours），以 JSON 存列。 */
    @TableField("segment_details_json")
    private String segmentDetailsJson;

    @TableField(exist = false)
    private List<Map<String, Object>> segmentDetails;

    /** 保存前调用：把各段明细同步到 segmentDetailsJson。 */
    public void prepareForSave() {
        if (segmentDetails != null && !segmentDetails.isEmpty()) {
            segmentDetailsJson = Jsons.write(segmentDetails);
        }
    }

    public List<Map<String, Object>> getSegmentDetails() {
        if (segmentDetails != null) return segmentDetails;
        if (segmentDetailsJson != null && !segmentDetailsJson.isBlank()) {
            segmentDetails = Jsons.readMaps(segmentDetailsJson);
            return segmentDetails;
        }
        return List.of();
    }

    
    
    
    
    
    
    
}
