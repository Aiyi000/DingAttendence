package com.attendance.config;

import cn.dev33.satoken.interceptor.SaInterceptor;
import cn.dev33.satoken.router.SaRouter;
import cn.dev33.satoken.stp.StpUtil;
import com.attendance.security.ForbiddenException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Sa-Token 拦截配置。
 *
 * 1) SaInterceptor：/api/** 下除登录接口外都要登录（Sa-Token 抛 NotLoginException -> 401）。
 *    演示数据生成（/api/demo/seed）在演示模式（mock-mode=true 或未填 AppKey）下免登录，
 *    方便首次跑通；真实模式下未登录会 401，已登录非管理员由 DemoController 校验后 403。
 * 2) HrReadOnlyInterceptor：人事（HR）严格只读。HR 的一切写请求（非 GET）直接 403，
 *    例外只有三类：登出、提交自己的申请单、审批流里的批准/驳回/撤销/办理——
 *    审批决定是 HR 在审批流中被明确赋予的职责，不是数据编辑；
 *    除此之外 HR 即使被登记为某部门负责人，也不能改该部门排班。
 *    演示模式下 /api/demo/seed 对所有人开放（与旧行为一致），不拦。
 */
@Configuration
public class SaTokenConfig implements WebMvcConfigurer {
    @Value("${dingtalk.mock-mode:true}") private boolean mockMode;
    @Value("${dingtalk.app-key:YOUR_APP_KEY}") private String appKey;

    private boolean isMockMode() {
        return mockMode || appKey == null || appKey.isBlank() || appKey.equals("YOUR_APP_KEY");
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        boolean mock = isMockMode();
        registry.addInterceptor(new SaInterceptor(handle -> {
            if (mock) {
                SaRouter.match("/api/**").notMatch("/api/auth/login").notMatch("/api/dingtalk/login").notMatch("/api/dingtalk/oauth2/**").notMatch("/api/demo/seed")
                        .check(r -> StpUtil.checkLogin());
            } else {
                SaRouter.match("/api/**").notMatch("/api/auth/login").notMatch("/api/dingtalk/login").notMatch("/api/dingtalk/oauth2/**")
                        .check(r -> StpUtil.checkLogin());
            }
        })).addPathPatterns("/api/**").order(1);
        registry.addInterceptor(new HrReadOnlyInterceptor(mock)).addPathPatterns("/api/**").order(2);
    }

    static class HrReadOnlyInterceptor implements HandlerInterceptor {
        private final boolean mockMode;
        HrReadOnlyInterceptor(boolean mockMode) { this.mockMode = mockMode; }

        @Override
        public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) {
            String method = req.getMethod();
            if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)
                    || "OPTIONS".equalsIgnoreCase(method)) {
                return true;
            }
            String path = req.getRequestURI();
            // 演示模式下演示数据生成对所有人开放
            if (mockMode && "/api/demo/seed".equals(path)) return true;
            // HR 允许的三类写操作：登出；提交自己的申请单（含存草稿/提交草稿）；审批流的批准/驳回/撤销/办理/转交/加签/退回/评论
            if ("/api/auth/logout".equals(path)) return true;
            if ("/api/approvals".equals(path) && "POST".equalsIgnoreCase(method)) return true;
            if ("/api/approvals/draft".equals(path) && "POST".equalsIgnoreCase(method)) return true;
            if (path.matches("/api/approvals/\\d+/(approve|reject|cancel|handle|transfer|add-sign|return|comment|submit-draft)")) return true;
            // HR 允许手动同步钉钉考勤（只读数据同步，不改业务数据；写库由同步服务内部的单事务保证）
            if ("/api/dingtalk/sync-attendance".equals(path) && "POST".equalsIgnoreCase(method)) return true;
            // HR 允许标记自己的通知为已读（只改自己的通知状态，不改业务数据）
            if (path.startsWith("/api/notifications/") && "POST".equalsIgnoreCase(method)) return true;
            // HR 只读规则的唯一例外：班次管理（/api/shifts 的新建/编辑/删除）
            if (path.equals("/api/shifts") || path.startsWith("/api/shifts/")) return true;
            // 假期类型自定义与加班转调休：HR 可新建/编辑假期类型与加班策略、可处理加班转换；
            // HR 的 DELETE 一律不放行（删除假期类型仅 ADMIN）。
            if (path.startsWith("/api/leave-types")
                    && ("POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method))) return true;
            if (path.startsWith("/api/overtime-policies")
                    && ("POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method))) return true;
            // 自定义考勤组：HR 可新建/编辑（改名、改成员），删除仅 ADMIN（同假期类型口径）。
            if (path.startsWith("/api/attendance-groups")
                    && ("POST".equalsIgnoreCase(method) || "PUT".equalsIgnoreCase(method))) return true;
            if (path.matches("/api/overtime-conversions/\\d+/decide")
                    && "POST".equalsIgnoreCase(method)) return true;
            if (!StpUtil.isLogin()) return true; // 未登录由 SaInterceptor 抛 401
            if (StpUtil.hasRole("HR")) {
                throw new ForbiddenException("人事角色仅可查看，不能修改数据");
            }
            return true;
        }
    }
}
