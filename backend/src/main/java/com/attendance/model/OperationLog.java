package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 操作日志。
 * department：该条日志归属的部门（供管理员/人事按部门筛选）；
 * 全局/系统级日志（如管理员给所有部门批量排班）department 为空。
 * 可见性（2026-12-04 起）：仅 ADMIN 与 HR 可查看操作日志，
 * DEPT_MANAGER 与其他角色读接口直接 403；不要再给部门负责人加可见例外。
 * 注意：密码、token 等敏感信息绝不记入 detail。
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("operation_logs")
public class OperationLog implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long operatorId;        // 操作人 userId；系统/未登录时为空
    private String operatorName;    // 操作人姓名或用户名
    private String operatorRole;    // 操作人角色：ADMIN / HR / DEPT_MANAGER
    private String module;          // 模块：登录/排班/班次/审批/假期余额/权限管理/人员/钉钉同步/系统
    private String action;          // 动作：登录/保存月度排班/新建班次/审批通过/扣减余额……
    private String targetType;      // 目标类型：EMPLOYEE / SHIFT / APPROVAL / USER / GROUP ……
    private String targetId;        // 目标 id（字符串形式）
    private String detail;          // 人可读的描述
    private String department;      // 归属部门；为空表示全局日志（仅 ADMIN/HR 可见）
    private String ipAddress;       // 客户端 IP（经 Nginx 的 X-Forwarded-For / X-Real-IP 取真实 IP）
    private LocalDateTime createdAt = LocalDateTime.now();
}
