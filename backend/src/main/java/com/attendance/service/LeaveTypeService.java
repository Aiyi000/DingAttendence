package com.attendance.service;

import com.attendance.mapper.LeaveTypeMapper;
import com.attendance.model.LeaveType;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 假期类型配置服务：只依赖 LeaveTypeMapper，不依赖其他业务服务，
 * 供 ApprovalService / HolidayService / FlowDefinitionService 使用，避免循环依赖。
 */
@Service
public class LeaveTypeService {
    private final LeaveTypeMapper mapper;

    LeaveTypeService(LeaveTypeMapper mapper) {
        this.mapper = mapper;
    }

    public LeaveType findByCode(String code) {
        if (code == null || code.isBlank()) return null;
        return mapper.findByCode(code).orElse(null);
    }

    public List<LeaveType> listEnabled() {
        return mapper.findEnabled();
    }

    public List<LeaveType> listAll() {
        return mapper.findAllOrdered();
    }
}
