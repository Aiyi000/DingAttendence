package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/** 假期类型配置（管理页可改）：code 唯一，flowCode 为该类型走的审批流（空则回落 leave-approval）。 */
@Data
@NoArgsConstructor
@TableName("leave_types")
public class LeaveType implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String code;            // ANNUAL / COMP_OFF / MARRIAGE / MATERNITY / BEREAVEMENT / SICK / PERSONAL / OTHER
    private String name;
    private boolean enabled = true;
    private int sortOrder;
    private boolean needBalance;    // 是否需要余额（年假/调休假/婚假/产假/丧假需要；病假/事假/其他不需要）
    private Double annualQuotaHours; // 年度定额（小时），空=不限额
    private String accrualRule;     // BY_SENIORITY 按司龄 / FIXED 固定定额 / FROM_OVERTIME 加班转换产生
    private String flowCode;        // 该类型走的审批流，空则回落 leave-approval
    private boolean needAttachment; // 是否需要上传证明（如病假条）
    private String expireRule;      // 有效期规则 JSON，如 {"months":12,"notifyBeforeDays":7}
    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime updatedAt = LocalDateTime.now();
}
