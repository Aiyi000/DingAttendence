package com.attendance.mapper;

import com.attendance.model.AttendanceRecord;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Mapper
public interface AttendanceRecordMapper extends BaseMapper<AttendanceRecord> {
    @Select("SELECT * FROM attendance_records WHERE employee_id = #{employeeId} AND work_date = #{date}")
    Optional<AttendanceRecord> findByEmployeeIdAndWorkDate(Long employeeId, LocalDate date);

    @Select("SELECT * FROM attendance_records WHERE work_date BETWEEN #{start} AND #{end}")
    List<AttendanceRecord> findByWorkDateBetween(LocalDate start, LocalDate end);

    @Select("SELECT * FROM attendance_records WHERE employee_id = #{employeeId} AND work_date BETWEEN #{start} AND #{end}")
    List<AttendanceRecord> findByEmployeeIdAndWorkDateBetween(Long employeeId, LocalDate start, LocalDate end);
}
