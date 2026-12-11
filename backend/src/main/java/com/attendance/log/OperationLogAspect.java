package com.attendance.log;

import cn.dev33.satoken.stp.StpUtil;
import cn.hutool.core.util.StrUtil;
import com.attendance.mapper.AttendanceGroupMapper;
import com.attendance.mapper.EmployeeMapper;
import com.attendance.mapper.UserMapper;
import com.attendance.model.AttendanceGroup;
import com.attendance.model.Employee;
import com.attendance.model.User;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.Map;

/**
 * @OperationLog 切面：方法成功返回后写一条操作日志；抛异常不记。
 * 操作人解析：方法执行后若已登录（登录接口就是这种情况）用当前登录用户；
 * 否则尝试从返回值里取 user（如登录接口返回的 {token, user}）。
 * 归属部门解析：deptExpr > 按 targetType+targetId 查目标归属部门 >
 * 操作人自己的部门（部门负责人操作本部门数据时）> 空（全局日志，仅 ADMIN/HR 可见）。
 */
@Aspect
@Component
public class OperationLogAspect {
    private final OperationLogService logService;
    private final UserMapper userMapper;
    private final EmployeeMapper employeeMapper;
    private final AttendanceGroupMapper groupMapper;

    OperationLogAspect(OperationLogService logService, UserMapper userMapper,
                       EmployeeMapper employeeMapper, AttendanceGroupMapper groupMapper) {
        this.logService = logService; this.userMapper = userMapper;
        this.employeeMapper = employeeMapper; this.groupMapper = groupMapper;
    }

    @Around("@annotation(opLog)")
    public Object around(ProceedingJoinPoint pjp, OperationLog opLog) throws Throwable {
        Object result = pjp.proceed(); // 业务先执行；抛异常则不记日志
        try {
            write(pjp, opLog, result);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger(OperationLogAspect.class)
                    .warn("写操作日志失败：{} {}", opLog.module(), opLog.action(), e);
        }
        return result;
    }

    private void write(ProceedingJoinPoint pjp, OperationLog opLog, Object result) {
        Method method = ((MethodSignature) pjp.getSignature()).getMethod();
        Object[] args = pjp.getArgs();

        User operator = currentUser();
        if (operator == null && result instanceof Map<?, ?> map && map.get("user") instanceof Map<?, ?> u) {
            // 登录接口：返回的 user 就是刚登录的账号
            Object id = u.get("id");
            if (id != null) operator = userMapper.selectById(Long.valueOf(id.toString()));
        }

        String detail = StrUtil.isBlank(opLog.detail())
                ? opLog.action() : resolveTemplate(opLog.detail(), args, result);
        String targetId = StrUtil.isBlank(opLog.targetIdExpr())
                ? null : resolveTemplate(opLog.targetIdExpr(), args, result);
        String department = StrUtil.isBlank(opLog.deptExpr())
                ? null : resolveTemplate(opLog.deptExpr(), args, result);
        if (StrUtil.isBlank(department) && StrUtil.isNotBlank(opLog.targetType())
                && StrUtil.isNotBlank(targetId)) {
            department = resolveTargetDepartment(opLog.targetType(), targetId);
        }
        if (StrUtil.isBlank(department) && operator != null
                && "DEPT_MANAGER".equals(operator.getRole().name())) {
            department = operator.getDepartment();
        }

        if (operator != null) {
            logService.logAs(operator, opLog.module(), opLog.action(), opLog.targetType(),
                    targetId, detail, department);
        } else {
            logService.log(opLog.module(), opLog.action(), opLog.targetType(),
                    targetId, detail, department);
        }
    }

    private User currentUser() {
        try {
            if (!StpUtil.isLogin()) return null;
            return userMapper.selectById(StpUtil.getLoginIdAsLong());
        } catch (Exception e) {
            return null;
        }
    }

    /** 按目标类型查目标归属部门：USER/EMPLOYEE 查账号或员工的部门；GROUP 查考勤组部门。 */
    private String resolveTargetDepartment(String targetType, String targetId) {
        try {
            return switch (targetType) {
                case "USER" -> {
                    User u = userMapper.selectById(Long.valueOf(targetId));
                    yield u == null ? null : u.getDepartment();
                }
                case "EMPLOYEE" -> {
                    Employee e = employeeMapper.selectById(Long.valueOf(targetId));
                    yield e == null ? null : e.getDeptName();
                }
                case "GROUP" -> {
                    AttendanceGroup g = groupMapper.selectById(Long.valueOf(targetId));
                    yield g == null ? null : g.getDeptName();
                }
                default -> null;
            };
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 模板解析：{0}、{1} 为参数本身（String/Number/Boolean 直接取值），
     * {0.name}、{return.deptName} 为参数/返回值的 bean 属性（getter 或字段）。
     * 取不到时替换为空字符串，不抛异常。
     */
    static String resolveTemplate(String template, Object[] args, Object result) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < template.length()) {
            int start = template.indexOf('{', i);
            if (start < 0) { out.append(template.substring(i)); break; }
            out.append(template, i, start);
            int end = template.indexOf('}', start);
            if (end < 0) { out.append(template.substring(start)); break; }
            String expr = template.substring(start + 1, end).trim();
            out.append(resolveExpr(expr, args, result));
            i = end + 1;
        }
        return out.toString();
    }

    private static String resolveExpr(String expr, Object[] args, Object result) {
        try {
            String[] parts = expr.split("\\.", 2);
            Object base;
            if ("return".equals(parts[0])) {
                base = result;
            } else {
                int idx = Integer.parseInt(parts[0]);
                base = (args != null && idx < args.length) ? args[idx] : null;
            }
            if (base == null) return "";
            if (parts.length == 1) {
                if (base instanceof String || base instanceof Number || base instanceof Boolean) {
                    return String.valueOf(base);
                }
                return "";
            }
            Object value = readProperty(base, parts[1]);
            return value == null ? "" : String.valueOf(value);
        } catch (Exception e) {
            return "";
        }
    }

    /** 先找 getter，再找字段；Map 按 key 取。 */
    private static Object readProperty(Object bean, String prop) throws Exception {
        if (bean instanceof Map<?, ?> map) return map.get(prop);
        String getter = "get" + Character.toUpperCase(prop.charAt(0)) + prop.substring(1);
        try {
            Method m = bean.getClass().getMethod(getter);
            return m.invoke(bean);
        } catch (NoSuchMethodException e) {
            String isGetter = "is" + Character.toUpperCase(prop.charAt(0)) + prop.substring(1);
            try {
                return bean.getClass().getMethod(isGetter).invoke(bean);
            } catch (NoSuchMethodException e2) {
                var f = bean.getClass().getDeclaredField(prop);
                f.setAccessible(true);
                return f.get(bean);
            }
        }
    }
}
