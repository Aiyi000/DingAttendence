package com.attendance.model;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 工作日历例外日期（节假日历）：只存例外，普通周一至周五上班、周六周日休息靠星期推导。
 * dayType：HOLIDAY 法定节假日放假日 / ADJUSTED_WORKDAY 调休上班日 / COMPANY_HOLIDAY 公司自定假。
 * statutory 表示是否法定节假日本日——连休里只有一部分是法定日（如春节 9 天里除夕至初三 4 天），
 * 加班折算比例按这个标记分档，不能只看是不是放假日。
 */
@Data
@NoArgsConstructor
@TableName("work_calendar")
public class WorkCalendarDay implements HasId {
    @TableId(type = IdType.AUTO)
    private Long id;
    private LocalDate calDate;      // 日期，唯一
    private String dayType;         // HOLIDAY / ADJUSTED_WORKDAY / COMPANY_HOLIDAY
    private String name;            // 元旦 / 春节 / 调休上班 / 公司年会假…
    private boolean statutory;      // 是否法定节假日本日
    private LocalDateTime createdAt = LocalDateTime.now();
    private LocalDateTime updatedAt = LocalDateTime.now();
}
