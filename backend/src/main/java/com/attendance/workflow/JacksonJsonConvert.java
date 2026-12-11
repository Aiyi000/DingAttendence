package com.attendance.workflow;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.dromara.warm.flow.core.json.JsonConvert;

import java.util.List;
import java.util.Map;

/**
 * WarmFlow 的 JSON 转换 SPI 实现（基于 Jackson）。
 *
 * 背景：WarmFlow 1.8.9 的 sb3 starter 本身不带任何 JsonConvert 实现，
 * {@code FlowEngine.jsonConvert} 由 {@code WarmFlow.init()} 经 SPI
 * （{@code ServiceLoaderUtil.loadFirst(JsonConvert.class)}）加载；
 * 官方的 warm-flow-plugin-json-jackson / fastjson2 插件在 Maven Central
 * 的 org.dromara.warm 下查不到（1.8.9 无此 artifact），找不到实现时
 * jsonConvert 为 null，importJson/start 等调用会直接 NPE。
 * 本项目直接用已有的 Jackson（spring-boot-starter-json 自带）实现该接口，
 * 并在 resources/META-INF/services/org.dromara.warm.flow.core.json.JsonConvert
 * 中注册，启动时由 WarmFlow.init() 自动加载。
 */
public class JacksonJsonConvert implements JsonConvert {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @Override
    public Map<String, Object> strToMap(String jsonStr) {
        try {
            return MAPPER.readValue(jsonStr, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 转 Map 失败：" + jsonStr, e);
        }
    }

    @Override
    public <T> T strToBean(String jsonStr, Class<T> clazz) {
        try {
            return MAPPER.readValue(jsonStr, clazz);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 转 " + clazz.getSimpleName() + " 失败", e);
        }
    }

    @SuppressWarnings("unchecked")
    @Override
    public <T> List<T> strToList(String jsonStr) {
        try {
            return (List<T>) MAPPER.readValue(jsonStr, List.class);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 转 List 失败：" + jsonStr, e);
        }
    }

    @Override
    public String objToStr(Object variable) {
        if (variable == null) return null;
        try {
            return MAPPER.writeValueAsString(variable);
        } catch (Exception e) {
            throw new IllegalArgumentException("对象转 JSON 失败：" + variable.getClass().getSimpleName(), e);
        }
    }
}
