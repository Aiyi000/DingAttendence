package com.attendance.mapper;

import com.attendance.model.Schedule;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Mapper
public interface ScheduleMapper extends BaseMapper<Schedule> {
    @Select("SELECT * FROM schedules WHERE work_date = #{date}")
    List<Schedule> findByWorkDate(LocalDate date);

    @Select("SELECT * FROM schedules WHERE employee_id = #{employeeId} AND work_date BETWEEN #{start} AND #{end}")
    List<Schedule> findByEmployeeIdAndWorkDateBetween(@Param("employeeId") Long employeeId, @Param("start") LocalDate start, @Param("end") LocalDate end);

    @Select("SELECT * FROM schedules WHERE employee_id = #{employeeId} AND work_date = #{date}")
    Optional<Schedule> findByEmployeeIdAndWorkDate(@Param("employeeId") Long employeeId, @Param("date") LocalDate date);

    @Select("SELECT * FROM schedules WHERE work_date BETWEEN #{start} AND #{end}")
    List<Schedule> findByWorkDateBetween(@Param("start") LocalDate start, @Param("end") LocalDate end);

    @Select("SELECT COUNT(*) FROM schedules WHERE shift_id = #{shiftId}")
    long countByShiftId(Long shiftId);
}
