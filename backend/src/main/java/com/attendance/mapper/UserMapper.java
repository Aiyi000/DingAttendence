package com.attendance.mapper;

import com.attendance.model.Role;
import com.attendance.model.User;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import java.util.List;
import java.util.Optional;

@Mapper
public interface UserMapper extends BaseMapper<User> {
    @Select("SELECT * FROM users WHERE username = #{username}")
    Optional<User> findByUsername(String username);

    @Select("SELECT * FROM users WHERE employee_id = #{employeeId}")
    Optional<User> findByEmployeeId(Long employeeId);

    @Select("SELECT * FROM users WHERE role = #{role}")
    List<User> findByRole(Role role);

    @Select("SELECT * FROM users WHERE role = #{role} AND department = #{department}")
    List<User> findByRoleAndDepartment(Role role, String department);
}
