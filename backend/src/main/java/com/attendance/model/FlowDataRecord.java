package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 流程数据记录 —— 宜搭数据节点的存储表。
 * 数据节点（新增/更新/获取/删除）操作的就是这张表；dataJson 为字段名→值的 JSON。
 * flowCode：所属流程；instanceId：产生该记录的流程实例（可空）；recordKey：记录的业务键（可空）。
 */
@Getter
@Setter
@NoArgsConstructor
@TableName("flow_data_records")
public class FlowDataRecord implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String flowCode;
    private Long instanceId;
    private String recordKey;
    private String dataJson;
    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime updatedAt = LocalDateTime.now();
}
