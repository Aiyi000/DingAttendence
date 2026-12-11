package com.attendance.mapper;

import com.attendance.model.LeaveType;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Optional;

@Mapper
public interface LeaveTypeMapper extends BaseMapper<LeaveType> {
    @Select("SELECT * FROM leave_types WHERE code = #{code}")
    Optional<LeaveType> findByCode(String code);

    @Select("SELECT * FROM leave_types WHERE enabled = true ORDER BY sort_order, id")
    List<LeaveType> findEnabled();

    @Select("SELECT * FROM leave_types ORDER BY sort_order, id")
    List<LeaveType> findAllOrdered();
}
