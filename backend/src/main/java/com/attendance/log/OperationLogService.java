package com.attendance.log;

import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.core.util.StrUtil;
import com.attendance.mapper.UserMapper;
import com.attendance.model.OperationLog;
import com.attendance.model.User;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;

/**
 * 操作日志写入服务。写日志本身绝不能影响业务：所有写操作内部捕获异常，
 * 失败只打日志不向外抛。密码、token 等敏感信息调用方不得传入 detail。
 */
@Service
public class OperationLogService {
    private final com.attendance.mapper.OperationLogMapper logMapper;
    private final UserMapper userMapper;

    OperationLogService(com.attendance.mapper.OperationLogMapper logMapper, UserMapper userMapper) {
        this.logMapper = logMapper; this.userMapper = userMapper;
    }

    /** 以当前登录用户为操作人写一条日志。 */
    public void log(String module, String action, String targetType, String targetId,
                    String detail, String department) {
        try {
            OperationLog entry = new OperationLog();
            if (StpUtil.isLogin()) {
                User u = userMapper.selectById(StpUtil.getLoginIdAsLong());
                if (u != null) {
                    entry.setOperatorId(u.getId());
                    entry.setOperatorName(StrUtil.isBlank(u.getDisplayName()) ? u.getUsername() : u.getDisplayName());
                    entry.setOperatorRole(u.getRole().name());
                    // 注意：这里不自动用操作人部门填充 department——调用方必须显式传
                    // 归属部门（全局操作传 null）；否则 HR 建班次会被误标为“人事部”日志。
                }
            }
            entry.setModule(module);
            entry.setAction(action);
            entry.setTargetType(targetType);
            entry.setTargetId(targetId);
            entry.setDetail(detail);
            entry.setDepartment(department);
            entry.setIpAddress(clientIp());
            entry.setCreatedAt(LocalDateTime.now());
            logMapper.insert(entry);
        } catch (Exception e) {
            // 写日志失败不影响业务
            org.slf4j.LoggerFactory.getLogger(OperationLogService.class)
                    .warn("写操作日志失败：{} {}", module, action, e);
        }
    }

    /** 以指定操作人写一条日志（登录接口用：登录成功后操作人才确定）。 */
    public void logAs(User operator, String module, String action, String targetType, String targetId,
                      String detail, String department) {
        try {
            OperationLog entry = new OperationLog();
            if (operator != null) {
                entry.setOperatorId(operator.getId());
                entry.setOperatorName(StrUtil.isBlank(operator.getDisplayName()) ? operator.getUsername() : operator.getDisplayName());
                entry.setOperatorRole(operator.getRole().name());
            }
            entry.setModule(module);
            entry.setAction(action);
            entry.setTargetType(targetType);
            entry.setTargetId(targetId);
            entry.setDetail(detail);
            entry.setDepartment(department);
            entry.setIpAddress(clientIp());
            entry.setCreatedAt(LocalDateTime.now());
            logMapper.insert(entry);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(OperationLogService.class)
                    .warn("写操作日志失败：{} {}", module, action, e);
        }
    }

    /**
     * 客户端真实 IP：优先 X-Forwarded-For 的第一个（Nginx 反代时由 nginx.conf 传入），
     * 其次 X-Real-IP，最后直连的 remoteAddr。
     */
    public static String clientIp() {
        try {
            ServletRequestAttributes attrs =
                    (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attrs == null) return null;
            HttpServletRequest req = attrs.getRequest();
            String xff = req.getHeader("X-Forwarded-For");
            if (StrUtil.isNotBlank(xff)) {
                return xff.split(",")[0].trim();
            }
            String real = req.getHeader("X-Real-IP");
            if (StrUtil.isNotBlank(real)) return real.trim();
            return req.getRemoteAddr();
        } catch (Exception e) {
            return null;
        }
    }
}
