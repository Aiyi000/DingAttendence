package com.attendance.service;

import com.attendance.mapper.NotificationMapper;
import com.attendance.model.Notification;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 站内通知服务 —— 消息通知节点、抄送、超时提醒、卡片、转交/加签等都经这里写通知。
 * 通知只写库 + 可选操作日志，不接任何外部消息通道（见 README）。
 */
@Service
public class NotificationService {

    private final NotificationMapper mapper;

    public NotificationService(NotificationMapper mapper) {
        this.mapper = mapper;
    }

    /** 给一批用户写同一条通知（userIds 为空时不写）。 */
    public void notifyUsers(List<Long> userIds, String type, String title, String content, Long approvalId) {
        if (userIds == null) return;
        for (Long uid : userIds) {
            if (uid == null) continue;
            Notification n = new Notification();
            n.setUserId(uid);
            n.setType(type);
            n.setTitle(title);
            n.setContent(content);
            n.setApprovalId(approvalId);
            n.setReadFlag(false);
            mapper.insert(n);
        }
    }

    public List<Notification> listForUser(Long userId, int limit) {
        return mapper.selectList(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getUserId, userId)
                .orderByDesc(Notification::getId)
                .last("LIMIT " + Math.max(1, Math.min(limit, 200))));
    }

    public long unreadCount(Long userId) {
        return mapper.selectCount(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getUserId, userId)
                .eq(Notification::getReadFlag, false));
    }

    public void markRead(Long id, Long userId) {
        Notification n = mapper.selectById(id);
        if (n != null && userId.equals(n.getUserId())) {
            n.setReadFlag(true);
            mapper.updateById(n);
        }
    }

    public void markAllRead(Long userId) {
        List<Notification> list = mapper.selectList(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getUserId, userId).eq(Notification::getReadFlag, false));
        for (Notification n : list) {
            n.setReadFlag(true);
            mapper.updateById(n);
        }
    }

    /** 某任务已发送的超时提醒次数（超时处理按提醒次数封顶时用）。 */
    public long countByTypeAndApproval(String type, Long approvalId, String titlePrefix) {
        LambdaQueryWrapper<Notification> q = new LambdaQueryWrapper<Notification>()
                .eq(Notification::getType, type)
                .eq(Notification::getApprovalId, approvalId);
        if (titlePrefix != null) q.likeRight(Notification::getTitle, titlePrefix);
        return mapper.selectCount(q);
    }
}
