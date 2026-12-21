-- 节假日历迁移（2026-12-21）：已有内网库手动跑一次；全新安装走 schema.sql 不用跑。
-- 建表 + 预置 2027 年节假日安排（国办发明电〔2026〕10号）；INSERT IGNORE 可重复执行。

-- 2026-12-21：节假日历（work_calendar 只存例外日期，普通工作日/周末靠星期推导；
-- statutory 标记法定节假日本日，加班折算分档用）。2027 年种子按国办发明电〔2026〕10号。
CREATE TABLE IF NOT EXISTS work_calendar (
    id BIGINT NOT NULL AUTO_INCREMENT,
    cal_date DATE NOT NULL,
    day_type VARCHAR(32) NOT NULL,
    name VARCHAR(64) NOT NULL,
    statutory TINYINT(1) NOT NULL DEFAULT 0,
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_work_calendar_date (cal_date)
);

INSERT IGNORE INTO work_calendar (cal_date, day_type, name, statutory) VALUES
('2027-01-01', 'HOLIDAY', '元旦', 1),
('2027-01-02', 'HOLIDAY', '元旦', 0),
('2027-01-03', 'HOLIDAY', '元旦', 0),
('2027-01-31', 'ADJUSTED_WORKDAY', '调休上班', 0),
('2027-02-05', 'HOLIDAY', '春节', 1),
('2027-02-06', 'HOLIDAY', '春节', 1),
('2027-02-07', 'HOLIDAY', '春节', 1),
('2027-02-08', 'HOLIDAY', '春节', 1),
('2027-02-09', 'HOLIDAY', '春节', 0),
('2027-02-10', 'HOLIDAY', '春节', 0),
('2027-02-11', 'HOLIDAY', '春节', 0),
('2027-02-12', 'HOLIDAY', '春节', 0),
('2027-02-13', 'HOLIDAY', '春节', 0),
('2027-02-14', 'ADJUSTED_WORKDAY', '调休上班', 0),
('2027-04-03', 'HOLIDAY', '清明节', 0),
('2027-04-04', 'HOLIDAY', '清明节', 0),
('2027-04-05', 'HOLIDAY', '清明节', 1),
('2027-05-01', 'HOLIDAY', '劳动节', 1),
('2027-05-02', 'HOLIDAY', '劳动节', 1),
('2027-05-03', 'HOLIDAY', '劳动节', 0),
('2027-05-04', 'HOLIDAY', '劳动节', 0),
('2027-05-05', 'HOLIDAY', '劳动节', 0),
('2027-05-08', 'ADJUSTED_WORKDAY', '调休上班', 0),
('2027-06-09', 'HOLIDAY', '端午节', 1),
('2027-09-15', 'HOLIDAY', '中秋节', 1),
('2027-09-26', 'ADJUSTED_WORKDAY', '调休上班', 0),
('2027-10-01', 'HOLIDAY', '国庆节', 1),
('2027-10-02', 'HOLIDAY', '国庆节', 1),
('2027-10-03', 'HOLIDAY', '国庆节', 1),
('2027-10-04', 'HOLIDAY', '国庆节', 0),
('2027-10-05', 'HOLIDAY', '国庆节', 0),
('2027-10-06', 'HOLIDAY', '国庆节', 0),
('2027-10-07', 'HOLIDAY', '国庆节', 0),
('2027-10-09', 'ADJUSTED_WORKDAY', '调休上班', 0);
