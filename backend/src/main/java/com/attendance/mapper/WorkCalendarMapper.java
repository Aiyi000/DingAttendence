package com.attendance.mapper;

import com.attendance.model.WorkCalendarDay;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Mapper
public interface WorkCalendarMapper extends BaseMapper<WorkCalendarDay> {
    @Select("SELECT * FROM work_calendar WHERE cal_date = #{date}")
    Optional<WorkCalendarDay> findByDate(@Param("date") LocalDate date);

    @Select("SELECT * FROM work_calendar WHERE cal_date >= #{start} AND cal_date <= #{end} ORDER BY cal_date")
    List<WorkCalendarDay> findBetween(@Param("start") LocalDate start, @Param("end") LocalDate end);
}
