package com.attendance.service;

import com.attendance.model.*;
import com.attendance.mapper.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

/** 假期余额服务：年假自动计算 + 请假审批扣减（旧 holiday_balances 双写 + 通用 leave_balances）。 */
@Service
public class HolidayService {
    private final HolidayBalanceMapper balanceRepo;
    private final EmployeeMapper employeeRepo;
    private final LeaveMapper leaveRepo;
    private final LeaveTypeService leaveTypeService;
    private final LeaveBalanceMapper genericRepo;
    private final CompOffGrantMapper grantRepo;

    @Value("${attendance.annual-leave.days-1-to-10-years:5}") private int days1to10;
    @Value("${attendance.annual-leave.days-10-to-20-years:10}") private int days10to20;
    @Value("${attendance.annual-leave.days-over-20-years:15}") private int daysOver20;
    @Value("${attendance.annual-leave.hours-per-day:8}") private int hoursPerDay;

    HolidayService(HolidayBalanceMapper b, EmployeeMapper e, LeaveMapper l,
                   LeaveTypeService leaveTypeService, LeaveBalanceMapper genericRepo,
                   CompOffGrantMapper grantRepo) {
        this.balanceRepo = b; this.employeeRepo = e; this.leaveRepo = l;
        this.leaveTypeService = leaveTypeService;
        this.genericRepo = genericRepo; this.grantRepo = grantRepo;
    }

    /**
     * 年假规则（示例规则，可配置，不是法律标准）：
     * 按截至当年 1 月 1 日的工龄：<1 年 0 天；1-10 年 5 天；10-20 年 10 天；>=20 年 15 天，
     * 每天 8 小时。入职未满 1 年的员工当年不产生年假。
     */
    public int annualLeaveDays(LocalDate hireDate, int year) {
        if (hireDate == null) return 0;
        long years = ChronoUnit.YEARS.between(hireDate, LocalDate.of(year, 1, 1));
        if (years < 1) return 0;
        if (years < 10) return days1to10;
        if (years < 20) return days10to20;
        return daysOver20;
    }

    @Transactional
    public HolidayBalance getOrCreate(Long employeeId, int year) {
        return balanceRepo.findByEmployeeIdAndBalanceYear(employeeId, year).orElseGet(() -> {
            HolidayBalance b = new HolidayBalance();
            b.setEmployeeId(employeeId); b.setBalanceYear(year);
            Employee e = employeeRepo.selectById(employeeId);
            int days = e == null ? 0 : annualLeaveDays(e.getHireDate(), year);
            b.setAnnualTotal(days * (double) hoursPerDay);
            b.setAnnualUsed(0); b.setAnnualRemaining(b.getAnnualTotal());
            Db.save(balanceRepo, b); return b;
        });
    }

    /**
     * 通用余额：不存在则按类型生成总额。
     * ANNUAL 按司龄算年假天数×每天小时；COMP_OFF 只由加班转换产生，初始 0；
     * 其他类型取 LeaveType.annualQuotaHours（空则 0）。
     */
    @Transactional
    public LeaveBalance getOrCreateBalance(Long employeeId, String typeCode, int year) {
        LeaveBalance balance = genericRepo.findByEmployeeTypeYear(employeeId, typeCode, year).orElseGet(() -> {
            LeaveBalance b = new LeaveBalance();
            b.setEmployeeId(employeeId);
            b.setLeaveTypeCode(typeCode);
            b.setBalanceYear(year);
            b.setTotalHours(totalHoursOf(employeeId, typeCode, year));
            b.setUsedHours(0);
            b.setRemainingHours(b.getTotalHours());
            b.setUpdatedAt(LocalDateTime.now());
            Db.save(genericRepo, b);
            return b;
        });
        if ("COMP_OFF".equals(typeCode)) {
            // 调休额度按授予记录滚动有效（默认 12 个月，必然跨年），不是自然年额度：
            // 剩余以未过期授予的 remaining 之和为准现算，避免跨年后新年份余额显示 0、
            // 旧年份还留着一笔已经用掉的幻影余额。
            double activeRemaining = grantRepo.findActiveByEmployee(employeeId).stream()
                    .mapToDouble(CompOffGrant::getRemainingHours).sum();
            double total = balance.getUsedHours() + activeRemaining;
            if (Double.compare(balance.getRemainingHours(), activeRemaining) != 0
                    || Double.compare(balance.getTotalHours(), total) != 0) {
                balance.setRemainingHours(activeRemaining);
                balance.setTotalHours(total);
                balance.setUpdatedAt(LocalDateTime.now());
                Db.save(genericRepo, balance);
            }
        }
        return balance;
    }

    /** 某员工某类型某年的总额（不建记录，只算数）。 */
    public double totalHoursOf(Long employeeId, String typeCode, int year) {
        if ("ANNUAL".equals(typeCode)) {
            Employee e = employeeRepo.selectById(employeeId);
            return annualLeaveDays(e == null ? null : e.getHireDate(), year) * (double) hoursPerDay;
        }
        if ("COMP_OFF".equals(typeCode)) return 0;
        LeaveType type = leaveTypeService.findByCode(typeCode);
        if (type == null || type.getAnnualQuotaHours() == null) return 0;
        return type.getAnnualQuotaHours();
    }

    @Transactional
    public List<HolidayBalance> recalculateYear(int year) {
        List<HolidayBalance> out = new ArrayList<>();
        for (Employee e : employeeRepo.selectList(null)) {
            HolidayBalance b = getOrCreate(e.getId(), year);
            int days = annualLeaveDays(e.getHireDate(), year);
            b.setAnnualTotal(days * (double) hoursPerDay);
            // 已用年假按当年已批准的年假单汇总
            double used = leaveRepo.findByEmployeeId(e.getId()).stream()
                    .filter(l -> "ANNUAL".equals(l.getType()) && "APPROVED".equals(l.getStatus())
                            && l.getStartDate().getYear() == year)
                    .mapToDouble(LeaveRecord::getHours).sum();
            b.setAnnualUsed(used);
            b.setAnnualRemaining(Math.max(0, b.getAnnualTotal() - used));
            b.setUpdatedAt(LocalDateTime.now());
            Db.save(balanceRepo, b); out.add(b);
        }
        return out;
    }

    /** 保存一条通用余额记录（供加班转换等服务复用）。 */
    public void saveGenericBalance(LeaveBalance balance) {
        Db.save(genericRepo, balance);
    }

    /**
     * 通用余额重算：对所有 needBalance 的类型重算总额与已用。
     * 已用 = 当年 APPROVED 的该类型请假单之和；总额按类型规则（年假按司龄、其余按定额）。
     * COMP_OFF 例外：总额 = 已用 + 未过期授予的剩余之和（余额即未过期调休授予的剩余），
     * 避免把加班转来的调休额度按定额 0 清掉。
     */
    @Transactional
    public List<LeaveBalance> recalculateGeneric(int year) {
        List<LeaveBalance> out = new ArrayList<>();
        List<LeaveType> types = leaveTypeService.listAll().stream()
                .filter(LeaveType::isNeedBalance).toList();
        for (Employee e : employeeRepo.selectList(null)) {
            for (LeaveType type : types) {
                LeaveBalance b = getOrCreateBalance(e.getId(), type.getCode(), year);
                double used = leaveRepo.findByEmployeeId(e.getId()).stream()
                        .filter(l -> type.getCode().equals(l.getType()) && "APPROVED".equals(l.getStatus())
                                && l.getStartDate() != null && l.getStartDate().getYear() == year)
                        .mapToDouble(LeaveRecord::getHours).sum();
                if ("COMP_OFF".equals(type.getCode())) {
                    double activeRemaining = grantRepo.findActiveByEmployee(e.getId()).stream()
                            .mapToDouble(CompOffGrant::getRemainingHours).sum();
                    b.setUsedHours(used);
                    b.setTotalHours(used + activeRemaining);
                    b.setRemainingHours(activeRemaining);
                } else {
                    b.setTotalHours(totalHoursOf(e.getId(), type.getCode(), year));
                    b.setUsedHours(used);
                    b.setRemainingHours(Math.max(0, b.getTotalHours() - used));
                }
                b.setUpdatedAt(LocalDateTime.now());
                Db.save(genericRepo, b);
                out.add(b);
            }
        }
        return out;
    }

    /**
     * 批准请假时扣减余额：旧 holiday_balances 逻辑不变（双写），再按 leave.type 做通用扣减。
     * needBalance 的类型才扣通用余额；COMP_OFF 扣减时再按授予记录先进先出消费
     *（按 expiresAt 最早先扣 grant.remainingHours）。
     */
    @Transactional
    public void deductOnApprove(LeaveRecord leave) {
        if (leave.getStartDate() == null) return;
        HolidayBalance b = getOrCreate(leave.getEmployeeId(), leave.getStartDate().getYear());
        if ("ANNUAL".equals(leave.getType())) {
            b.setAnnualUsed(b.getAnnualUsed() + leave.getHours());
            b.setAnnualRemaining(Math.max(0, b.getAnnualTotal() - b.getAnnualUsed()));
        } else if ("SICK".equals(leave.getType())) {
            b.setSickUsed(b.getSickUsed() + leave.getHours());
        } else if ("PERSONAL".equals(leave.getType())) {
            b.setPersonalUsed(b.getPersonalUsed() + leave.getHours());
        }
        b.setUpdatedAt(LocalDateTime.now());
        Db.save(balanceRepo, b);

        LeaveType type = leaveTypeService.findByCode(leave.getType());
        if (type == null || !type.isNeedBalance()) return;
        LeaveBalance generic = getOrCreateBalance(leave.getEmployeeId(), leave.getType(),
                leave.getStartDate().getYear());
        generic.setUsedHours(generic.getUsedHours() + leave.getHours());
        generic.setRemainingHours(Math.max(0, generic.getTotalHours() - generic.getUsedHours()));
        generic.setUpdatedAt(LocalDateTime.now());
        Db.save(genericRepo, generic);
        if ("COMP_OFF".equals(leave.getType())) {
            double left = leave.getHours();
            for (CompOffGrant grant : grantRepo.findActiveByEmployee(leave.getEmployeeId())) {
                if (left <= 0) break;
                double take = Math.min(grant.getRemainingHours(), left);
                grant.setRemainingHours(grant.getRemainingHours() - take);
                Db.save(grantRepo, grant);
                left -= take;
            }
        }
    }
}
