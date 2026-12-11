package com.attendance.mapper;

import com.attendance.model.HolidayBalance;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import java.util.List;
import java.util.Optional;

@Mapper
public interface HolidayBalanceMapper extends BaseMapper<HolidayBalance> {
    @Select("SELECT * FROM holiday_balances WHERE employee_id = #{employeeId} AND balance_year = #{year}")
    Optional<HolidayBalance> findByEmployeeIdAndBalanceYear(Long employeeId, int year);

    @Select("SELECT * FROM holiday_balances WHERE balance_year = #{year}")
    List<HolidayBalance> findByBalanceYear(int year);
}
