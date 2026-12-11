package com.attendance.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.time.LocalTime;
import java.util.List;
import java.util.Map;

/** 实体里 TEXT 列存 JSON 的小工具（打卡时间列表、各段核对明细）。 */
public final class Jsons {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule());

    private Jsons() {}

    public static String write(Object value) {
        try { return MAPPER.writeValueAsString(value); }
        catch (Exception e) { throw new IllegalStateException("JSON 序列化失败", e); }
    }

    public static List<LocalTime> readTimes(String json) {
        if (json == null || json.isBlank()) return List.of();
        try { return MAPPER.readValue(json, new TypeReference<List<LocalTime>>() {}); }
        catch (Exception e) { return List.of(); }
    }

    public static List<Map<String, Object>> readMaps(String json) {
        if (json == null || json.isBlank()) return List.of();
        try { return MAPPER.readValue(json, new TypeReference<List<Map<String, Object>>>() {}); }
        catch (Exception e) { return List.of(); }
    }

    /** 通用读 JSON：解析失败返回 null（调用方自行处理）。 */
    public static <T> T read(String json, TypeReference<T> ref) {
        if (json == null || json.isBlank()) return null;
        try { return MAPPER.readValue(json, ref); }
        catch (Exception e) { return null; }
    }

    /** 通用读 JSON（Class 版）：解析失败返回 null。 */
    public static <T> T read(String json, Class<T> clazz) {
        if (json == null || json.isBlank()) return null;
        try { return MAPPER.readValue(json, clazz); }
        catch (Exception e) { return null; }
    }
}
