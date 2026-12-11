package com.attendance.mapper;

import com.attendance.model.AttendanceGroup;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import java.util.Optional;

@Mapper
public interface AttendanceGroupMapper extends BaseMapper<AttendanceGroup> {
    @Select("SELECT * FROM attendance_groups WHERE group_id = #{groupId}")
    Optional<AttendanceGroup> findByGroupId(String groupId);
}
