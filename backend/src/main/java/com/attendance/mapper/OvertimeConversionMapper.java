package com.attendance.mapper;

import com.attendance.model.OvertimeConversion;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Optional;

@Mapper
public interface OvertimeConversionMapper extends BaseMapper<OvertimeConversion> {
    @Select("SELECT * FROM overtime_conversions WHERE approval_id = #{approvalId}")
    Optional<OvertimeConversion> findByApprovalId(Long approvalId);

    @Select("SELECT * FROM overtime_conversions WHERE employee_id = #{employeeId} ORDER BY id DESC")
    List<OvertimeConversion> findByEmployeeId(Long employeeId);
}
