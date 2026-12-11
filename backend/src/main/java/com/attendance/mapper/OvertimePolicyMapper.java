package com.attendance.mapper;

import com.attendance.model.OvertimePolicy;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.Optional;

@Mapper
public interface OvertimePolicyMapper extends BaseMapper<OvertimePolicy> {
    @Select("SELECT * FROM attendance_group_overtime_policies WHERE group_id = #{groupId}")
    Optional<OvertimePolicy> findByGroupId(String groupId);
}
