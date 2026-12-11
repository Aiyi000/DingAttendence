package com.attendance.mapper;

import com.attendance.model.Approval;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import java.util.List;

@Mapper
public interface ApprovalMapper extends BaseMapper<Approval> {
    @Select("SELECT * FROM approvals WHERE applicant_id = #{applicantId} ORDER BY id DESC")
    List<Approval> findByApplicantId(Long applicantId);

    @Select("SELECT * FROM approvals WHERE status = #{status} ORDER BY id DESC")
    List<Approval> findByStatus(String status);

    @Select("SELECT * FROM approvals WHERE flow_instance_id = #{flowInstanceId}")
    Approval findByFlowInstanceId(Long flowInstanceId);

    @Select("SELECT * FROM approvals WHERE dept_name = #{deptName} AND status IN ('PENDING_DEPT','PENDING_HR') ORDER BY id DESC")
    List<Approval> findPendingByDept(String deptName);
}
