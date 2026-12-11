package com.attendance.mapper;

import com.attendance.model.ShiftSegment;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import java.util.List;

@Mapper
public interface ShiftSegmentMapper extends BaseMapper<ShiftSegment> {
    @Select("SELECT * FROM shift_segments WHERE shift_id = #{shiftId} ORDER BY seq ASC")
    List<ShiftSegment> findByShiftIdOrderBySeqAsc(Long shiftId);
}
