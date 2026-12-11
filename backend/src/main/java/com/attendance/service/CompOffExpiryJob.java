package com.attendance.service;

import com.attendance.log.OperationLogService;
import com.attendance.mapper.CompOffGrantMapper;
import com.attendance.mapper.LeaveBalanceMapper;
import com.attendance.mapper.UserMapper;
import com.attendance.model.CompOffGrant;
import com.attendance.model.LeaveBalance;
import com.attendance.model.User;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 调休过期处理定时任务：每天凌晨 1 点跑。
 * - 到期前 N 天（COMP_OFF 类型 expireRule 的 notifyBeforeDays，默认 7 天）且未提醒过：
 *   站内通知员工本人一次，并置 expiryNotified=1；
 * - 已过 expiresAt 且未标记过期：expired=1、remainingHours 清零，并从当年 COMP_OFF
 *   的 leave_balances remaining 里扣掉这部分（不低于 0），记操作日志。
 * 定时任务本身永不抛异常（捕获后记日志），避免调度器停掉。
 */
@Component
public class CompOffExpiryJob {
    private static final Logger log = LoggerFactory.getLogger(CompOffExpiryJob.class);

    private final CompOffGrantMapper grantMapper;
    private final LeaveBalanceMapper balanceMapper;
    private final UserMapper userMapper;
    private final NotificationService notificationService;
    private final OperationLogService logService;
    private final OvertimeConversionService conversionService;

    public CompOffExpiryJob(CompOffGrantMapper grantMapper, LeaveBalanceMapper balanceMapper,
                            UserMapper userMapper, NotificationService notificationService,
                            OperationLogService logService,
                            OvertimeConversionService conversionService) {
        this.grantMapper = grantMapper;
        this.balanceMapper = balanceMapper;
        this.userMapper = userMapper;
        this.notificationService = notificationService;
        this.logService = logService;
        this.conversionService = conversionService;
    }

    @Scheduled(cron = "0 0 1 * * *")
    public void checkExpiringGrants() {
        try {
            LocalDateTime now = LocalDateTime.now();
            int notifyDays = conversionService.compOffNotifyBeforeDays();
            List<CompOffGrant> grants = grantMapper.selectList(
                    new LambdaQueryWrapper<CompOffGrant>().eq(CompOffGrant::isExpired, false));
            int reminded = 0, expiredCount = 0;
            for (CompOffGrant grant : grants) {
                if (grant.getExpiresAt() == null) continue;
                try {
                    if (!grant.getExpiresAt().isAfter(now)) {
                        expiredCount += expireOne(grant, now);
                    } else if (!grant.isExpiryNotified()
                            && !grant.getExpiresAt().isAfter(now.plusDays(notifyDays))) {
                        reminded += remindOne(grant, now);
                    }
                } catch (Exception e) {
                    log.warn("调休授予处理失败：grantId={}，{}", grant.getId(), e.getMessage());
                }
            }
            if (reminded > 0 || expiredCount > 0) {
                log.info("调休过期检查完成：提醒 {} 条，清零 {} 条", reminded, expiredCount);
            }
        } catch (Exception e) {
            log.error("调休过期检查定时任务异常：{}", e.getMessage(), e);
        }
    }

    /** 过期清零一条授予：标记过期、剩余清零，并从当年 COMP_OFF 余额剩余里扣掉（不低于 0）。 */
    private int expireOne(CompOffGrant grant, LocalDateTime now) {
        double lost = grant.getRemainingHours();
        grant.setExpired(true);
        grant.setRemainingHours(0);
        Db.save(grantMapper, grant);
        if (lost > 0) {
            int year = grant.getGrantedAt() == null ? now.getYear() : grant.getGrantedAt().getYear();
            LeaveBalance balance = balanceMapper
                    .findByEmployeeTypeYear(grant.getEmployeeId(), "COMP_OFF", year).orElse(null);
            if (balance != null) {
                balance.setRemainingHours(Math.max(0, balance.getRemainingHours() - lost));
                balance.setUpdatedAt(now);
                Db.save(balanceMapper, balance);
            }
        }
        logService.log("调休假", "调休过期清零", "LEAVE", String.valueOf(grant.getId()),
                "调休过期清零：" + lost + " 小时（授予 id=" + grant.getId() + "）", null);
        return 1;
    }

    /** 到期前提醒一次：站内通知员工本人，并置 expiryNotified=1。 */
    private int remindOne(CompOffGrant grant, LocalDateTime now) {
        User user = userMapper.findByEmployeeId(grant.getEmployeeId()).orElse(null);
        if (user != null) {
            notificationService.notifyUsers(List.of(user.getId()), "COMP_OFF_EXPIRY",
                    "调休即将过期",
                    "您的调休假还有 " + grant.getRemainingHours() + " 小时将于 "
                            + grant.getExpiresAt().toLocalDate() + " 过期，请及时使用。",
                    grant.getApprovalId());
        }
        grant.setExpiryNotified(true);
        Db.save(grantMapper, grant);
        return 1;
    }
}
