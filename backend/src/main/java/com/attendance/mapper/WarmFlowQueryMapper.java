package com.attendance.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.dromara.warm.flow.orm.entity.FlowHisTask;
import org.dromara.warm.flow.orm.entity.FlowTask;

import java.util.List;

/**
 * WarmFlow 待办/历史的直查（WarmFlow 自身服务层没有“按办理人查待办”的接口，
 * 这里直接查 flow_task/flow_user/flow_his_task 三张表）。
 * flow_user.type：'1' 待办审批人（UserType.APPROVAL），只查这类。
 * 注意：del_flag 在 WarmFlow 里 '0' 未删 '2' 已删（逻辑删配置）。
 */
@Mapper
public interface WarmFlowQueryMapper {

    /** 某用户的待办任务（他是办理人且任务未删；含转办/委托后的办理人）。 */
    @Select("SELECT t.* FROM flow_task t JOIN flow_user u ON u.associated = t.id " +
            "WHERE u.processed_by = #{userId} AND u.type IN ('1', '2', '3') " +
            "AND t.del_flag = '0' AND u.del_flag = '0' ORDER BY t.id DESC")
    List<FlowTask> findTodoByUser(String userId);

    /** 某流程实例的全部历史任务（按 id 升序，即办理先后顺序）。 */
    @Select("SELECT * FROM flow_his_task WHERE instance_id = #{instanceId} " +
            "AND del_flag = '0' ORDER BY id ASC")
    List<FlowHisTask> findHistoryByInstanceId(Long instanceId);

    /** 某流程实例的当前待办任务。 */
    @Select("SELECT * FROM flow_task WHERE instance_id = #{instanceId} AND del_flag = '0' ORDER BY id ASC")
    List<FlowTask> findTasksByInstanceId(Long instanceId);

    /** 某待办任务的办理人 userId 列表（flow_user.type：'1' 待办审批人、'2' 转办人、'3' 委托人；转办后原办理人记录被删除，新办理人为 type='2'）。 */
    @Select("SELECT processed_by FROM flow_user WHERE associated = #{taskId} AND type IN ('1', '2', '3') AND del_flag = '0'")
    List<String> findHandlersByTaskId(Long taskId);

    /** 全部当前待办任务（超时检查用；只含任务 id、实例 id、节点编码、创建时间）。 */
    @Select("SELECT id, instance_id, node_code, create_time FROM flow_task WHERE del_flag = '0' ORDER BY id ASC")
    List<java.util.Map<String, Object>> findPendingTasks();

    /** 转交任务给指定办理人（TO_ADMIN 空办理人处理）：直接写入 flow_user 待办审批人记录。 */
    @Insert("INSERT INTO flow_user (type, processed_by, associated, del_flag) VALUES ('1', #{userId}, #{taskId}, '0')")
    void assignHandler(Long taskId, String userId);
}
