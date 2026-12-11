package com.attendance.mapper;

import com.attendance.model.CompOffGrant;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface CompOffGrantMapper extends BaseMapper<CompOffGrant> {
    /** 某员工未过期的有效调休授予，按到期时间最早先排（调休扣减 FIFO 用）。 */
    @Select("SELECT * FROM comp_off_grants WHERE employee_id = #{employeeId} AND expired = false AND remaining_hours > 0 ORDER BY expires_at ASC")
    List<CompOffGrant> findActiveByEmployee(Long employeeId);

    @Select("SELECT * FROM comp_off_grants WHERE conversion_id = #{conversionId}")
    List<CompOffGrant> findByConversionId(Long conversionId);
}
