package com.attendance;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 排班考勤管理系统。
 * MapperScan 同时覆盖本项目 mapper 与 WarmFlow 的 mapper
 *（org.dromara.warm.flow.orm.mapper），否则 WarmFlow 的 flow_* 表无法访问。
 */
@SpringBootApplication
@EnableScheduling
@MapperScan({"com.attendance.mapper", "org.dromara.warm.flow.orm.mapper"})
public class AttendanceApplication {
    public static void main(String[] args) {
        SpringApplication.run(AttendanceApplication.class, args);
    }
}
