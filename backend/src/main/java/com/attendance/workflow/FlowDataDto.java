package com.attendance.workflow;

import lombok.Data;
import lombok.experimental.Accessors;

import java.util.Map;

/**
 * 数据节点配置 —— 宜搭“数据服务”节点，操作本系统的流程数据记录表 flow_data_record：
 *   CREATE 创建一条数据记录（fields 为字段名→值，值支持 ${变量} 占位符）；
 *   UPDATE 更新一条数据记录（recordId 定位）或更新流程变量（targetField 为流程变量名时）；
 *   GET_ONE 获取单条数据记录写入流程变量；GET_MANY 获取多条数据记录写入流程变量（JSON 数组）；
 *   DELETE 删除一条数据记录。
 */
@Data
@Accessors(chain = true)
public class FlowDataDto {
    private String operation;
    private Long recordId;
    private Map<String, String> fields;
    private String targetField;
}
