package com.attendance.mapper;

import com.attendance.model.DingTalkTodo;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface DingTalkTodoMapper extends BaseMapper<DingTalkTodo> {
    @Select("SELECT * FROM dingtalk_todo WHERE source_id = #{sourceId}")
    DingTalkTodo findBySourceId(String sourceId);

    @Select("SELECT * FROM dingtalk_todo WHERE approval_id = #{approvalId} ORDER BY id ASC")
    List<DingTalkTodo> findByApprovalId(Long approvalId);
}
