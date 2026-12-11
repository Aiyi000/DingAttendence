package com.attendance.mapper;

import com.attendance.model.DailyCheckResult;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Mapper
public interface DailyCheckMapper extends BaseMapper<DailyCheckResult> {
    @Select("SELECT * FROM daily_check_results WHERE work_date = #{date}")
    List<DailyCheckResult> findByWorkDate(LocalDate date);

    @Select("SELECT * FROM daily_check_results WHERE work_date BETWEEN #{start} AND #{end}")
    List<DailyCheckResult> findByWorkDateBetween(LocalDate start, LocalDate end);

    @Select("SELECT * FROM daily_check_results WHERE employee_id = #{employeeId} AND work_date = #{date}")
    Optional<DailyCheckResult> findByEmployeeIdAndWorkDate(Long employeeId, LocalDate date);
}
