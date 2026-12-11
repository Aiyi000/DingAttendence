package com.attendance.controller;

import com.attendance.log.OperationLog;
import com.attendance.mapper.LeaveMapper;
import com.attendance.mapper.LeaveTypeMapper;
import com.attendance.model.LeaveRecord;
import com.attendance.model.LeaveType;
import com.attendance.service.LeaveTypeService;
import com.attendance.service.PermissionService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

/** 假期类型管理：列表公开给登录用户（申请下拉用）；新建/编辑仅 ADMIN/HR；删除仅 ADMIN。 */
@RestController
@RequestMapping("/api/leave-types")
public class LeaveTypeController {
    private final LeaveTypeMapper mapper;
    private final LeaveMapper leaveMapper;
    private final LeaveTypeService service;
    private final PermissionService permission;

    LeaveTypeController(LeaveTypeMapper mapper, LeaveMapper leaveMapper,
                        LeaveTypeService service, PermissionService permission) {
        this.mapper = mapper; this.leaveMapper = leaveMapper;
        this.service = service; this.permission = permission;
    }

    /** 假期类型列表：?enabled=true 时只返回启用中的（申请下拉用）。 */
    @GetMapping
    public List<LeaveType> list(@RequestParam(value = "enabled", required = false) Boolean enabled) {
        return Boolean.TRUE.equals(enabled) ? service.listEnabled() : service.listAll();
    }

    @GetMapping("/{id}")
    public LeaveType get(@PathVariable("id") Long id) {
        LeaveType t = mapper.selectById(id);
        if (t == null) throw new IllegalStateException("假期类型不存在：id=" + id);
        return t;
    }

    @PostMapping
    @OperationLog(module = "假期类型", action = "新建假期类型", detail = "新建假期类型 {0.name}（{0.code}）", targetType = "LEAVE", targetIdExpr = "return.id")
    public LeaveType create(@RequestBody LeaveType input) {
        permission.requireAdminOrHr();
        if (input.getCode() == null || input.getCode().isBlank()) {
            throw new IllegalStateException("假期类型编码不能为空");
        }
        if (input.getName() == null || input.getName().isBlank()) {
            throw new IllegalStateException("假期类型名称不能为空");
        }
        if (mapper.findByCode(input.getCode().trim()).isPresent()) {
            throw new IllegalStateException("假期类型编码已存在：" + input.getCode());
        }
        input.setId(null);
        input.setCode(input.getCode().trim());
        input.setCreatedAt(LocalDateTime.now());
        input.setUpdatedAt(LocalDateTime.now());
        mapper.insert(input);
        return input;
    }

    @PutMapping("/{id}")
    @OperationLog(module = "假期类型", action = "编辑假期类型", detail = "编辑假期类型 {1.name}（{1.code}）", targetType = "LEAVE", targetIdExpr = "0")
    public LeaveType update(@PathVariable("id") Long id, @RequestBody LeaveType input) {
        permission.requireAdminOrHr();
        LeaveType existing = mapper.selectById(id);
        if (existing == null) throw new IllegalStateException("假期类型不存在：id=" + id);
        if (input.getCode() != null && !input.getCode().isBlank()
                && !input.getCode().trim().equals(existing.getCode())
                && mapper.findByCode(input.getCode().trim()).isPresent()) {
            throw new IllegalStateException("假期类型编码已存在：" + input.getCode());
        }
        if (input.getCode() != null && !input.getCode().isBlank()) existing.setCode(input.getCode().trim());
        if (input.getName() != null) existing.setName(input.getName());
        existing.setEnabled(input.isEnabled());
        existing.setSortOrder(input.getSortOrder());
        existing.setNeedBalance(input.isNeedBalance());
        existing.setAnnualQuotaHours(input.getAnnualQuotaHours());
        existing.setAccrualRule(input.getAccrualRule());
        existing.setFlowCode(input.getFlowCode());
        existing.setNeedAttachment(input.isNeedAttachment());
        existing.setExpireRule(input.getExpireRule());
        existing.setUpdatedAt(LocalDateTime.now());
        mapper.updateById(existing);
        return existing;
    }

    @DeleteMapping("/{id}")
    @OperationLog(module = "假期类型", action = "删除假期类型", detail = "删除假期类型", targetType = "LEAVE", targetIdExpr = "0")
    public void delete(@PathVariable("id") Long id) {
        permission.requireAdmin();
        LeaveType existing = mapper.selectById(id);
        if (existing == null) throw new IllegalStateException("假期类型不存在：id=" + id);
        long used = leaveMapper.selectCount(new LambdaQueryWrapper<LeaveRecord>()
                .eq(LeaveRecord::getType, existing.getCode()));
        if (used > 0) {
            throw new IllegalStateException("该假期类型已有 " + used + " 条请假记录引用，不能删除（可先停用）");
        }
        mapper.deleteById(id);
    }
}
