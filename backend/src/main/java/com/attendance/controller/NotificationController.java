package com.attendance.controller;

import com.attendance.model.Notification;
import com.attendance.service.NotificationService;
import com.attendance.service.PermissionService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 站内通知接口（/api/notifications）：当前登录用户自己的通知。
 * 通知只写库，不接任何外部消息通道。钉钉考勤同步失败时给管理员与人事发
 * SYSTEM 类型通知，前端右上角铃铛展示未读数与列表。
 */
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {
    private final NotificationService notificationService;
    private final PermissionService permission;

    NotificationController(NotificationService n, PermissionService p) {
        this.notificationService = n; this.permission = p;
    }

    /** 我的通知列表（最新在前，默认 20 条，最多 200 条）。 */
    @GetMapping
    public List<Notification> list(@RequestParam(value = "limit", defaultValue = "20") int limit) {
        return notificationService.listForUser(permission.me().userId(), limit);
    }

    /** 我的未读通知数（前端铃铛角标用）。 */
    @GetMapping("/unread-count")
    public Map<String, Object> unreadCount() {
        return Map.of("unreadCount", notificationService.unreadCount(permission.me().userId()));
    }

    /** 标记一条为已读（只能标自己的）。 */
    @PostMapping("/{id}/read")
    public Map<String, Object> markRead(@PathVariable("id") Long id) {
        notificationService.markRead(id, permission.me().userId());
        return Map.of("ok", true);
    }

    /** 全部标为已读。 */
    @PostMapping("/read-all")
    public Map<String, Object> markAllRead() {
        notificationService.markAllRead(permission.me().userId());
        return Map.of("ok", true);
    }
}
