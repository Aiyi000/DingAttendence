package com.attendance.service;

import cn.dev33.satoken.stp.StpUtil;
import com.attendance.mapper.UserMapper;
import com.attendance.model.Role;
import com.attendance.model.User;
import com.attendance.security.UnauthorizedException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 本地账号认证（Sa-Token）：BCrypt 存密码哈希；登录成功调 StpUtil.login，
 * Sa-Token 发 token（默认 8 小时，见 application.properties 的 sa-token.timeout），
 * 前端以 Authorization: Bearer 携带（sa-token.token-name=Authorization）。
 */
@Service
public class AuthService {
    private final UserMapper userMapper;
    private final PasswordEncoder encoder = new BCryptPasswordEncoder();

    AuthService(UserMapper userMapper) { this.userMapper = userMapper; }

    /** 演示账号（仅演示用，上线前务必改密码或删除）：admin / hr / 各部门负责人 / 普通员工 wangwu。 */
    public static final List<String[]> DEMO_USERS = List.of(
            new String[]{"admin", "admin123", "系统管理员", "ADMIN", ""},
            new String[]{"hr", "hr123", "人事专员", "HR", "人事部"},
            new String[]{"techmgr", "tech123", "技术部负责人", "DEPT_MANAGER", "技术部"},
            new String[]{"hrmgr", "hrmgr123", "人事部负责人", "DEPT_MANAGER", "人事部"},
            new String[]{"finmgr", "fin123", "财务部负责人", "DEPT_MANAGER", "财务部"},
            new String[]{"wangwu", "wangwu123", "王五", "EMPLOYEE", "技术部"}
    );

    /**
     * 启动时补齐演示账号：仅当 users 表为空（全新安装）时才种。
     * 否则管理员上线前删掉的演示账号会在每次重启时被原样复活（已知弱密码），
     * “删掉演示账号”这条上线动作就失效了。已存在的账号不动，不会覆盖已改的密码。
     */
    public synchronized void ensureSeedUsers() {
        if (userMapper.selectCount(null) > 0) return;
        seedDemoUsers();
    }

    /** 生成演示数据时显式补齐演示账号（演示模式免登录 / 真实模式仅管理员，见 DemoController）。 */
    public synchronized void ensureSeedUsersForDemo() {
        seedDemoUsers();
    }

    private void seedDemoUsers() {
        for (String[] d : DEMO_USERS) {
            if (userMapper.findByUsername(d[0]).isPresent()) continue;
            User u = new User(d[0], encoder.encode(d[1]), d[2], Role.valueOf(d[3]),
                    d[4].isBlank() ? null : d[4]);
            userMapper.insert(u);
        }
    }

    /** 登录：用户名 + 密码，成功返回 token 与用户信息；失败抛 401。 */
    public Map<String, Object> login(String username, String rawPassword) {
        User u = userMapper.findByUsername(username)
                .orElseThrow(() -> new UnauthorizedException("用户名或密码错误"));
        if (!u.isEnabled()) throw new UnauthorizedException("该账号已被停用");
        if (rawPassword == null || !encoder.matches(rawPassword, u.getPasswordHash())) {
            throw new UnauthorizedException("用户名或密码错误");
        }
        StpUtil.login(u.getId());
        return Map.of("token", StpUtil.getTokenValue(), "user", publicUser(u));
    }

    public void logout() {
        if (StpUtil.isLogin()) StpUtil.logout();
    }

    /** 对外返回的用户信息（绝不含密码哈希）。 */
    public static Map<String, Object> publicUser(User u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.getId());
        m.put("username", u.getUsername());
        m.put("displayName", u.getDisplayName());
        m.put("role", u.getRole().name());
        m.put("roleLabel", u.getRole().getLabel());
        m.put("department", u.getDepartment());
        m.put("employeeId", u.getEmployeeId());
        m.put("enabled", u.isEnabled());
        return m;
    }

    public List<User> listUsers() {
        return userMapper.selectList(null).stream()
                .sorted(Comparator.comparing(User::getRole).thenComparing(User::getUsername))
                .toList();
    }

    /**
     * 新建 / 更新账号（仅管理员）。
     * 部门负责人一个部门只能有一位：把某人设为某部门负责人时，
     * 该部门原负责人自动卸任（department 置空，账号保留，可另行分配）。
     */
    public User saveUser(User incoming, String rawPassword) {
        if (incoming.getUsername() == null || incoming.getUsername().isBlank()) {
            throw new IllegalStateException("用户名不能为空");
        }
        if (incoming.getRole() == null) throw new IllegalStateException("角色不能为空");
        if (incoming.getRole() == Role.DEPT_MANAGER
                && (incoming.getDepartment() == null || incoming.getDepartment().isBlank())) {
            throw new IllegalStateException("部门负责人必须指定管辖部门");
        }
        User u;
        if (incoming.getId() != null) {
            u = userMapper.selectById(incoming.getId());
            if (u == null) throw new IllegalStateException("账号不存在");
            if (!u.getUsername().equals(incoming.getUsername())
                    && userMapper.findByUsername(incoming.getUsername()).isPresent()) {
                throw new IllegalStateException("用户名已被占用");
            }
            u.setUsername(incoming.getUsername());
            u.setDisplayName(incoming.getDisplayName());
            u.setRole(incoming.getRole());
            u.setDepartment(incoming.getDepartment());
            u.setEmployeeId(incoming.getEmployeeId());
            u.setEnabled(incoming.isEnabled());
            if (rawPassword != null && !rawPassword.isBlank()) {
                u.setPasswordHash(encoder.encode(rawPassword));
            }
        } else {
            if (userMapper.findByUsername(incoming.getUsername()).isPresent()) {
                throw new IllegalStateException("用户名已被占用");
            }
            if (rawPassword == null || rawPassword.isBlank()) {
                throw new IllegalStateException("新建账号必须设置密码");
            }
            u = new User(incoming.getUsername(), encoder.encode(rawPassword),
                    incoming.getDisplayName(), incoming.getRole(), incoming.getDepartment());
            u.setEmployeeId(incoming.getEmployeeId());
            u.setEnabled(incoming.isEnabled());
        }
        Db.save(userMapper, u);
        if (u.getRole() == Role.DEPT_MANAGER && u.getDepartment() != null) {
            demoteOtherManagers(u.getDepartment(), u.getId());
        }
        return u;
    }

    /** 把某部门除指定账号外的其他负责人卸任（department 置空）。 */
    private void demoteOtherManagers(String department, Long keepId) {
        for (User other : userMapper.findByRoleAndDepartment(Role.DEPT_MANAGER, department)) {
            if (!other.getId().equals(keepId)) {
                other.setDepartment(null);
                Db.save(userMapper, other);
            }
        }
    }

    /** 重置密码（仅管理员）。 */
    public void resetPassword(Long id, String rawPassword) {
        if (rawPassword == null || rawPassword.length() < 6) {
            throw new IllegalStateException("新密码至少 6 位");
        }
        User u = userMapper.selectById(id);
        if (u == null) throw new IllegalStateException("账号不存在");
        u.setPasswordHash(encoder.encode(rawPassword));
        Db.save(userMapper, u);
    }

    /** 启用 / 停用账号（仅管理员）；不能停用最后一个管理员账号。 */
    public User setEnabled(Long id, boolean enabled) {
        User u = userMapper.selectById(id);
        if (u == null) throw new IllegalStateException("账号不存在");
        if (!enabled && u.getRole() == Role.ADMIN) {
            long admins = userMapper.findByRole(Role.ADMIN).stream().filter(User::isEnabled).count();
            if (admins <= 1) throw new IllegalStateException("不能停用最后一个管理员账号");
        }
        u.setEnabled(enabled);
        Db.save(userMapper, u);
        return u;
    }

    /** 删除账号（仅管理员）；不能删除最后一个管理员账号。 */
    public void deleteUser(Long id) {
        User u = userMapper.selectById(id);
        if (u == null) throw new IllegalStateException("账号不存在");
        if (u.getRole() == Role.ADMIN) {
            long admins = userMapper.findByRole(Role.ADMIN).stream().filter(User::isEnabled).count();
            if (admins <= 1) throw new IllegalStateException("不能删除最后一个管理员账号");
        }
        userMapper.deleteById(u.getId());
    }

    /** 各部门当前负责人（部门名 -> 账号），供用户管理页展示。 */
    public Map<String, Map<String, Object>> managersByDepartment() {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (User u : userMapper.findByRole(Role.DEPT_MANAGER)) {
            if (u.getDepartment() == null || u.getDepartment().isBlank()) continue;
            out.put(u.getDepartment(), publicUser(u));
        }
        return out;
    }
}
