package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 调休授予记录：一次加班转换产生的调休额度。调休假扣减时按 expiresAt 最早先消费（FIFO），
 * 过期后由 CompOffExpiryJob 清零并从当年 COMP_OFF 余额里扣掉。
 */
@Data
@NoArgsConstructor
@TableName("comp_off_grants")
public class CompOffGrant implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long employeeId;
    private Long conversionId;
    private Long approvalId;
    private double totalHours;
    private double remainingHours;
    private LocalDateTime grantedAt = LocalDateTime.now();
    private LocalDateTime expiresAt;
    private boolean expiryNotified;
    private boolean expired;
    private LocalDateTime createdAt = LocalDateTime.now();
}
