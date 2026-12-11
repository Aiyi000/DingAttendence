package com.attendance.mapper;

import com.attendance.model.Shift;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import java.util.List;
import java.util.Optional;

@Mapper
public interface ShiftMapper extends BaseMapper<Shift> {
    @Select("SELECT * FROM shifts WHERE code = #{code}")
    Optional<Shift> findByCode(String code);

    @Select("SELECT * FROM shifts WHERE name = #{name}")
    Optional<Shift> findByName(String name);

    @Select("SELECT * FROM shifts WHERE enabled = true ORDER BY id ASC")
    List<Shift> findByEnabledTrueOrderByIdAsc();

    @Select("SELECT * FROM shifts ORDER BY id ASC")
    List<Shift> findAllByOrderByIdAsc();
}
