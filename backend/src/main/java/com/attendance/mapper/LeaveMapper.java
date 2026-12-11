package com.attendance.mapper;

import com.attendance.model.LeaveRecord;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import java.time.LocalDate;
import java.util.List;

@Mapper
public interface LeaveMapper extends BaseMapper<LeaveRecord> {
    @Select("SELECT * FROM leave_records WHERE employee_id = #{employeeId}")
    List<LeaveRecord> findByEmployeeId(Long employeeId);

    @Select("SELECT * FROM leave_records WHERE employee_id = #{emp} AND status = 'APPROVED' AND start_date <= #{date} AND end_date >= #{date}")
    List<LeaveRecord> findApprovedOnDate(Long emp, LocalDate date);

    @Select("SELECT * FROM leave_records WHERE status = 'APPROVED' AND start_date <= #{end} AND end_date >= #{start}")
    List<LeaveRecord> findApprovedInRange(LocalDate start, LocalDate end);

    @Select("SELECT * FROM leave_records WHERE approval_id = #{approvalId}")
    List<LeaveRecord> findByApprovalId(Long approvalId);
}
