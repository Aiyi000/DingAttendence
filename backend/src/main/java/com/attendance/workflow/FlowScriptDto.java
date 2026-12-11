package com.attendance.workflow;

import lombok.Data;
import lombok.experimental.Accessors;

import java.util.List;

/**
 * 脚本节点配置 —— 宜搭“开发者/脚本”节点：对流程变量做加工，通过 output 注入结果供后续节点使用。
 * 仅支持 ES5 语法的子集（见 FlowScriptEvaluator）：input 对象读输入变量，output 对象写出结果。
 * JDK 17 自带环境没有 JavaScript 引擎（Nashorn 已移除、无 GraalJS 依赖），因此脚本在本系统由
 * 内置安全子集解释器执行，不支持完整 JS（网络请求、console、window 等均不支持），见 README。
 */
@Data
@Accessors(chain = true)
public class FlowScriptDto {
    private String script;
    private List<String> inputs;
    private List<String> outputs;
}
