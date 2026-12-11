package com.attendance.mapper;

import com.attendance.model.Employee;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import java.util.List;
import java.util.Optional;

@Mapper
public interface EmployeeMapper extends BaseMapper<Employee> {
    @Select("SELECT * FROM employees WHERE userid = #{userid}")
    Optional<Employee> findByUserid(String userid);

    @Select("SELECT * FROM employees WHERE group_id = #{groupId}")
    List<Employee> findByGroupId(String groupId);

    @Select("SELECT * FROM employees WHERE dept_name = #{deptName}")
    List<Employee> findByDeptName(String deptName);

    @Select("SELECT COALESCE(MAX(sort_order), -1) FROM employees WHERE dept_name = #{deptName}")
    int findMaxSortOrderByDeptName(String deptName);

    @Select("SELECT DISTINCT dept_name FROM employees WHERE dept_name IS NOT NULL AND dept_name <> '' ORDER BY dept_name")
    List<String> findDistinctDeptNames();
}
