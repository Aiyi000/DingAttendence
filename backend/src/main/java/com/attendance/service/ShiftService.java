package com.attendance.service;

import cn.hutool.core.util.NumberUtil;
import cn.hutool.core.util.StrUtil;
import com.attendance.log.OperationLogService;
import com.attendance.mapper.ScheduleMapper;
import com.attendance.mapper.ShiftDepartmentMapper;
import com.attendance.mapper.ShiftMapper;
import com.attendance.mapper.ShiftSegmentMapper;
import com.attendance.model.Shift;
import com.attendance.model.ShiftDepartment;
import com.attendance.model.ShiftSegment;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalTime;
import java.util.List;

/**
 * 班次服务：CRUD + 工时/跨夜计算 + 演示班次种子。
 * 多段班次的段存在 shift_segments 表，由本服务显式读写
 *（MyBatis-Plus 不做 JPA 式的级联；Shift.segments 是 @TableField(exist=false)）。
 * Hutool 用途：StrUtil.isBlank 做空值校验、NumberUtil.round 做工时四舍五入。
 */
@Service
public class ShiftService {
    private final ShiftMapper repo;
    private final ShiftSegmentMapper segmentMapper;
    private final ScheduleMapper scheduleRepo;
    private final ShiftDepartmentMapper shiftDeptMapper;
    private final OperationLogService logService;

    ShiftService(ShiftMapper repo, ShiftSegmentMapper segmentMapper, ScheduleMapper scheduleRepo,
                 ShiftDepartmentMapper shiftDeptMapper, OperationLogService logService) {
        this.repo = repo; this.segmentMapper = segmentMapper; this.scheduleRepo = scheduleRepo;
        this.shiftDeptMapper = shiftDeptMapper; this.logService = logService;
    }

    /** 是否跨夜：下班时间小于等于上班时间，视为次日下班。 */
    public static boolean isOvernight(LocalTime start, LocalTime end) {
        return !end.isAfter(start);
    }

    /** 工作小时数：时段时长（跨夜则加 24 小时）减去休息分钟，四舍五入到 2 位小数。 */
    public static double calcWorkHours(LocalTime start, LocalTime end, int restMinutes) {
        long seconds = end.toSecondOfDay() - start.toSecondOfDay();
        if (seconds <= 0) seconds += 24L * 3600;
        long minutes = seconds / 60 - Math.max(0, restMinutes);
        if (minutes < 0) minutes = 0;
        return NumberUtil.round(minutes / 60.0, 2).doubleValue();
    }

    /**
     * 多段班次的工作小时数：各段时长之和（每段跨夜则加 24 小时）减去休息分钟。
     * 段与段之间的间隔（如 12:00-13:00 午休）本身不计入各段时长，不再重复扣；
     * restMinutes 是在段内另扣的休息（如段内休息），按整个班次扣一次。
     */
    public static double calcWorkHours(List<ShiftSegment> segments, int restMinutes) {
        long minutes = 0;
        for (ShiftSegment s : segments) {
            long seconds = s.getEndTime().toSecondOfDay() - s.getStartTime().toSecondOfDay();
            if (seconds <= 0) seconds += 24L * 3600;
            minutes += seconds / 60;
        }
        minutes -= Math.max(0, restMinutes);
        if (minutes < 0) minutes = 0;
        return NumberUtil.round(minutes / 60.0, 2).doubleValue();
    }

    /** 保存前统一算出 workHours 与 overnight，并做基本校验；段单独保存。 */
    @Transactional
    public Shift save(Shift shift) {
        if (StrUtil.isBlank(shift.getName())) {
            throw new IllegalStateException("班次名称不能为空");
        }
        if (StrUtil.isBlank(shift.getCode())) {
            throw new IllegalStateException("班次编码不能为空");
        }
        List<ShiftSegment> segments = shift.getSegments();
        if (segments != null && !segments.isEmpty()) {
            // 多段班次：校验各段、按传入顺序编号；起止时间取首段上班、末段下班。
            // 段按一天内的时间先后排列，跨夜段只能是最后一段。
            if (segments.size() > 6) throw new IllegalStateException("一个班次最多 6 段");
            LocalTime prevEnd = null;
            for (int i = 0; i < segments.size(); i++) {
                ShiftSegment s = segments.get(i);
                if (s.getStartTime() == null || s.getEndTime() == null) {
                    throw new IllegalStateException("每段的上班/下班时间都不能为空");
                }
                if (s.getStartTime().equals(s.getEndTime())) {
                    throw new IllegalStateException("每段的上班时间不能等于下班时间");
                }
                boolean overnightSeg = isOvernight(s.getStartTime(), s.getEndTime());
                if (overnightSeg && i != segments.size() - 1) {
                    throw new IllegalStateException("跨夜段只能是最后一段");
                }
                if (prevEnd != null && !overnightSeg && s.getStartTime().isBefore(prevEnd)) {
                    throw new IllegalStateException("各段时间不能重叠");
                }
                s.setSeq(i);
                if (!overnightSeg) prevEnd = s.getEndTime();
            }
            shift.setStartTime(segments.get(0).getStartTime());
            shift.setEndTime(segments.get(segments.size() - 1).getEndTime());
            shift.setOvernight(isOvernight(shift.getStartTime(), shift.getEndTime()));
            shift.setWorkHours(calcWorkHours(segments, shift.getRestMinutes()));
        } else {
            if (shift.getStartTime() == null || shift.getEndTime() == null) {
                throw new IllegalStateException("班次的上班/下班时间不能为空");
            }
            if (shift.getStartTime().equals(shift.getEndTime()) && shift.getRestMinutes() >= 24 * 60) {
                throw new IllegalStateException("休息时间不能超过班次时长");
            }
            shift.setOvernight(isOvernight(shift.getStartTime(), shift.getEndTime()));
            shift.setWorkHours(calcWorkHours(shift.getStartTime(), shift.getEndTime(), shift.getRestMinutes()));
        }
        repo.findByCode(shift.getCode()).ifPresent(exist -> {
            if (!exist.getId().equals(shift.getId())) {
                throw new IllegalStateException("班次编码 " + shift.getCode() + " 已存在");
            }
        });
        // 适用部门变更日志：保存前先快照旧的适用范围，变了才记一条新旧对照
        // （新建时旧范围为空；全部部门的种子班次不记，因为适用范围没变）。
        String oldDeptDisplay = null;
        boolean isCreate = shift.getId() == null;
        if (!isCreate) {
            Shift old = getOrNull(shift.getId());
            if (old != null) oldDeptDisplay = deptDisplay(old);
        }
        Db.save(repo, shift);
        // 段：先删旧段，再按新段插入（新班次此时已有 id）。
        segmentMapper.delete(new LambdaQueryWrapper<ShiftSegment>().eq(ShiftSegment::getShiftId, shift.getId()));
        if (segments != null) {
            for (ShiftSegment s : segments) {
                s.setId(null);
                s.setShiftId(shift.getId());
                segmentMapper.insert(s);
            }
        }
        // 适用部门：全部部门时不存关联行；指定部门时先删旧关联再按新列表插入。
        shiftDeptMapper.delete(new LambdaQueryWrapper<ShiftDepartment>().eq(ShiftDepartment::getShiftId, shift.getId()));
        if (!shift.isAllDepartments()) {
            List<String> depts = shift.getDepartments() == null ? List.of()
                    : shift.getDepartments().stream().filter(d -> d != null && !d.isBlank())
                            .map(String::trim).distinct().toList();
            if (depts.isEmpty()) throw new IllegalStateException("未勾选“全部部门”时请至少选择一个适用部门");
            for (String d : depts) shiftDeptMapper.insert(new ShiftDepartment(shift.getId(), d));
        }
        // 新适用范围按入库后的实际关联行算（请求里的部门名可能含重复/空格，与库里不一致）
        String newDeptDisplay = shift.isAllDepartments() ? "全部部门"
                : String.join("、", shiftDeptMapper.findDeptNamesByShiftId(shift.getId()));
        if (newDeptDisplay.isBlank()) newDeptDisplay = "（未指定部门）";
        if (isCreate) {
            if (!shift.isAllDepartments()) {
                logService.log("班次", "设置班次适用部门", "SHIFT", String.valueOf(shift.getId()),
                        "新建班次 " + shift.getName() + "（" + shift.getCode() + "），适用部门：" + newDeptDisplay, null);
            }
        } else if (oldDeptDisplay != null && !oldDeptDisplay.equals(newDeptDisplay)) {
            logService.log("班次", "修改班次适用部门", "SHIFT", String.valueOf(shift.getId()),
                    "班次 " + shift.getName() + "（" + shift.getCode() + "）适用部门："
                            + oldDeptDisplay + " → " + newDeptDisplay, null);
        }
        return shift;
    }

    /** 适用部门的展示文案：全部部门可用，或指定部门名用“、”连接。 */
    static String deptDisplay(Shift shift) {
        if (shift.isAllDepartments()) return "全部部门";
        List<String> depts = shift.getDepartments() == null ? List.of() : shift.getDepartments();
        return depts.isEmpty() ? "（未指定部门）" : String.join("、", depts);
    }

    /** 查一个班次并填充其段与适用部门；不存在抛错。 */
    public Shift get(Long id) {
        Shift s = getOrNull(id);
        if (s == null) throw new IllegalStateException("班次不存在：id=" + id);
        return s;
    }

    /** 查一个班次并填充其段与适用部门；不存在返回 null（核对/报表里班次被删时用单段时间兜底）。 */
    public Shift getOrNull(Long id) {
        if (id == null) return null;
        Shift s = repo.selectById(id);
        if (s != null) { fillSegments(s); fillDepartments(s); }
        return s;
    }

    public List<Shift> listAll() {
        List<Shift> list = repo.findAllByOrderByIdAsc();
        list.forEach(s -> { fillSegments(s); fillDepartments(s); });
        return list;
    }

    public List<Shift> listEnabled() {
        List<Shift> list = repo.findByEnabledTrueOrderByIdAsc();
        list.forEach(s -> { fillSegments(s); fillDepartments(s); });
        return list;
    }

    /** 某部门可用的已启用班次：全部部门可用，或明确分配给了该部门。 */
    public List<Shift> listEnabledForDept(String deptName) {
        return listEnabled().stream()
                .filter(s -> isAvailableForDept(s, deptName)).toList();
    }

    /** 某部门可用该班次（已启用且全部部门可用，或明确分配给了该部门）。 */
    public boolean isAvailableForDept(Shift shift, String deptName) {
        if (shift == null || !shift.isEnabled()) return false;
        return isAssignedToDept(shift, deptName);
    }

    /** 班次是否分配给了该部门（不看启用状态，班次列表展示用）。 */
    public boolean isAssignedToDept(Shift shift, String deptName) {
        if (shift == null) return false;
        if (shift.isAllDepartments()) return true;
        if (deptName == null || deptName.isBlank()) return false;
        return shiftDeptMapper.countByShiftIdAndDeptName(shift.getId(), deptName) > 0;
    }

    /** 填充适用部门：allDepartments=true 时 departments 为空；否则读关联表。 */
    private void fillDepartments(Shift shift) {
        if (shift.isAllDepartments()) { shift.setDepartments(new java.util.ArrayList<>()); return; }
        shift.setDepartments(shiftDeptMapper.findDeptNamesByShiftId(shift.getId()));
    }

    private void fillSegments(Shift shift) {
        shift.setSegments(segmentMapper.findByShiftIdOrderBySeqAsc(shift.getId()));
    }

    /** 删除：仍有排班引用该班次时拒绝删除，先改排班或停用；同时删掉其段。 */
    @Transactional
    public void delete(Long id) {
        get(id);
        if (scheduleRepo.countByShiftId(id) > 0) {
            throw new IllegalStateException("该班次已有排班在使用，不能删除；可以先停用，或把相关排班改成其他班次。");
        }
        segmentMapper.delete(new LambdaQueryWrapper<ShiftSegment>().eq(ShiftSegment::getShiftId, id));
        shiftDeptMapper.delete(new LambdaQueryWrapper<ShiftDepartment>().eq(ShiftDepartment::getShiftId, id));
        repo.deleteById(id);
    }

    /** 演示班次种子：白班 / 夜班（跨夜）/ 半天班 / 普工班（两段）；已存在则不动。 */
    @Transactional
    public List<Shift> ensureSeedShifts() {
        createIfAbsent(new Shift("白班", "DAY", LocalTime.of(9, 0), LocalTime.of(18, 0), 60, "#2563eb"));
        createIfAbsent(new Shift("夜班", "NIGHT", LocalTime.of(20, 0), LocalTime.of(8, 0), 60, "#7c3aed"));
        createIfAbsent(new Shift("半天班", "HALF", LocalTime.of(9, 0), LocalTime.of(12, 0), 0, "#059669"));
        Shift general = new Shift("普工班", "GENERAL", LocalTime.of(8, 0), LocalTime.of(18, 0), 0, "#0891b2");
        general.setSegments(List.of(
                new ShiftSegment(0, LocalTime.of(8, 0), LocalTime.of(12, 0)),
                new ShiftSegment(1, LocalTime.of(13, 0), LocalTime.of(18, 0))));
        createIfAbsent(general);
        return listAll();
    }

    private void createIfAbsent(Shift shift) {
        if (repo.findByCode(shift.getCode()).isEmpty()) save(shift);
    }
}
