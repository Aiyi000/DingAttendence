package com.attendance.mapper;

import com.attendance.model.ShiftDepartment;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import java.util.List;

@Mapper
public interface ShiftDepartmentMapper extends BaseMapper<ShiftDepartment> {
    @Select("SELECT dept_name FROM shift_departments WHERE shift_id = #{shiftId} ORDER BY dept_name")
    List<String> findDeptNamesByShiftId(Long shiftId);

    @Select("SELECT COUNT(*) FROM shift_departments WHERE shift_id = #{shiftId} AND dept_name = #{deptName}")
    int countByShiftIdAndDeptName(Long shiftId, String deptName);
}
