-- 排班考勤管理系统 - MySQL 8 建表脚本（默认数据库）
-- 用法：CREATE DATABASE attendance DEFAULT CHARSET utf8mb4; 然后执行本文件
--   mysql -uroot -p attendance < db/mysql/schema.sql
-- Spring Boot 启动时也会自动执行一次（spring.sql.init.mode=always，全部 IF NOT EXISTS）。
-- WarmFlow 的 8 张 flow_* 表按 warm-flow-mybatis-plus-core 1.8.9 的实体字段建
-- （官方全量脚本 warm-flow-all.sql 未随 jar 发布，表结构以实体为准；列名均为
-- MyBatis-Plus 默认的驼峰转下划线）。

CREATE TABLE IF NOT EXISTS employees (
    id BIGINT NOT NULL AUTO_INCREMENT,
    userid VARCHAR(64) NULL,
    dingtalk_unionid VARCHAR(64) NULL,
    name VARCHAR(64) NOT NULL,
    dept_id VARCHAR(64) NULL,
    dept_name VARCHAR(64) NULL,
    sort_order INT NOT NULL DEFAULT 0,
    group_id VARCHAR(64) NULL,
    mobile VARCHAR(32) NULL,
    hire_date DATE NULL,
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS attendance_groups (
    id BIGINT NOT NULL AUTO_INCREMENT,
    group_id VARCHAR(64) NULL,
    name VARCHAR(128) NULL,
    dept_name VARCHAR(64) NULL,
    created_at DATETIME NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS schedules (
    id BIGINT NOT NULL AUTO_INCREMENT,
    employee_id BIGINT NOT NULL,
    work_date DATE NOT NULL,
    shift_id BIGINT NULL,
    shift_name VARCHAR(64) NULL,
    start_time TIME NULL,
    end_time TIME NULL,
    scheduled_hours DOUBLE NOT NULL DEFAULT 0,
    created_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sched_emp_date (employee_id, work_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS leave_records (
    id BIGINT NOT NULL AUTO_INCREMENT,
    employee_id BIGINT NOT NULL,
    start_date DATE NULL,
    end_date DATE NULL,
    type VARCHAR(32) NULL,
    hours DOUBLE NOT NULL DEFAULT 0,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    reason VARCHAR(512) NULL,
    approval_id BIGINT NULL,
    created_at DATETIME NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS attendance_records (
    id BIGINT NOT NULL AUTO_INCREMENT,
    employee_id BIGINT NOT NULL,
    work_date DATE NOT NULL,
    check_in TIME NULL,
    check_out TIME NULL,
    work_hours DOUBLE NOT NULL DEFAULT 0,
    source VARCHAR(32) NOT NULL DEFAULT 'MANUAL',
    created_at DATETIME NULL,
    punches_json TEXT NULL,
    time_result VARCHAR(32) NULL,
    location_result VARCHAR(32) NULL,
    is_legal VARCHAR(8) NULL,
    invalid_record_type VARCHAR(64) NULL,
    invalid_record_msg VARCHAR(512) NULL,
    source_type VARCHAR(32) NULL,
    device_id VARCHAR(64) NULL,
    dingtalk_class_id BIGINT NULL,
    dingtalk_group_id BIGINT NULL,
    dingtalk_plan_id BIGINT NULL,
    raw_json TEXT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_att_emp_date (employee_id, work_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 钉钉考勤每日同步运行记录（DingTalkAttendanceSyncService，2026-12-04）
CREATE TABLE IF NOT EXISTS sync_runs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    start_date DATE NOT NULL,
    end_date DATE NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'RUNNING',
    total_users INT NOT NULL DEFAULT 0,
    success_count INT NOT NULL DEFAULT 0,
    fail_count INT NOT NULL DEFAULT 0,
    new_records INT NOT NULL DEFAULT 0,
    updated_records INT NOT NULL DEFAULT 0,
    skipped_users INT NOT NULL DEFAULT 0,
    error_message TEXT NULL,
    duration_ms BIGINT NOT NULL DEFAULT 0,
    triggered_by VARCHAR(16) NULL,
    operator_id BIGINT NULL,
    operator_name VARCHAR(64) NULL,
    created_at DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS holiday_balances (
    id BIGINT NOT NULL AUTO_INCREMENT,
    employee_id BIGINT NOT NULL,
    balance_year INT NOT NULL,
    annual_total DOUBLE NOT NULL DEFAULT 0,
    annual_used DOUBLE NOT NULL DEFAULT 0,
    annual_remaining DOUBLE NOT NULL DEFAULT 0,
    sick_used DOUBLE NOT NULL DEFAULT 0,
    personal_used DOUBLE NOT NULL DEFAULT 0,
    updated_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_emp_year (employee_id, balance_year)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS daily_check_results (
    id BIGINT NOT NULL AUTO_INCREMENT,
    employee_id BIGINT NOT NULL,
    work_date DATE NOT NULL,
    status VARCHAR(32) NULL,
    reason VARCHAR(512) NULL,
    scheduled_hours DOUBLE NOT NULL DEFAULT 0,
    actual_hours DOUBLE NOT NULL DEFAULT 0,
    created_at DATETIME NULL,
    segment_details_json TEXT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_check_emp_date (employee_id, work_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS shifts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(64) NOT NULL,
    code VARCHAR(32) NOT NULL,
    start_time TIME NULL,
    end_time TIME NULL,
    work_hours DOUBLE NOT NULL DEFAULT 0,
    overnight TINYINT(1) NOT NULL DEFAULT 0,
    rest_minutes INT NOT NULL DEFAULT 0,
    color VARCHAR(16) NOT NULL DEFAULT '#2563eb',
    enabled TINYINT(1) NOT NULL DEFAULT 1,
    all_departments TINYINT(1) NOT NULL DEFAULT 1,
    remark VARCHAR(512) NULL,
    created_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 班次—部门关联：all_departments=0 的班次才在这里有行（shift_id + 部门名）
CREATE TABLE IF NOT EXISTS shift_departments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    shift_id BIGINT NOT NULL,
    dept_name VARCHAR(64) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_shift_dept (shift_id, dept_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS shift_segments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    shift_id BIGINT NOT NULL,
    seq INT NOT NULL DEFAULT 0,
    start_time TIME NULL,
    end_time TIME NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS users (
    id BIGINT NOT NULL AUTO_INCREMENT,
    username VARCHAR(64) NOT NULL,
    password_hash VARCHAR(128) NOT NULL,
    display_name VARCHAR(64) NULL,
    role VARCHAR(32) NOT NULL,
    department VARCHAR(64) NULL,
    employee_id BIGINT NULL,
    enabled TINYINT(1) NOT NULL DEFAULT 1,
    created_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_username (username)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS approvals (
    id BIGINT NOT NULL AUTO_INCREMENT,
    applicant_id BIGINT NULL,
    applicant_name VARCHAR(64) NULL,
    dept_name VARCHAR(64) NULL,
    type VARCHAR(32) NULL,
    sub_type VARCHAR(32) NULL,
    start_time DATETIME NULL,
    end_time DATETIME NULL,
    duration_hours DOUBLE NOT NULL DEFAULT 0,
    reason VARCHAR(1024) NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING_DEPT',
    current_step VARCHAR(16) NOT NULL DEFAULT 'DEPT',
    leave_id BIGINT NULL,
    flow_instance_id BIGINT NULL,
    flow_code VARCHAR(64) NULL,
    makeup_date DATE NULL,
    punch_time TIME NULL,
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id),
    KEY idx_approvals_applicant (applicant_id, id),
    KEY idx_approvals_flow_instance (flow_instance_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS operation_logs (
    id BIGINT NOT NULL AUTO_INCREMENT,
    operator_id BIGINT NULL,
    operator_name VARCHAR(64) NULL,
    operator_role VARCHAR(32) NULL,
    module VARCHAR(32) NULL,
    action VARCHAR(64) NULL,
    target_type VARCHAR(32) NULL,
    target_id VARCHAR(64) NULL,
    detail TEXT NULL,
    department VARCHAR(64) NULL,
    ip_address VARCHAR(64) NULL,
    created_at DATETIME NULL,
    PRIMARY KEY (id),
    KEY idx_oplogs_operator (operator_id, id),
    KEY idx_oplogs_module (module, id),
    KEY idx_oplogs_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- ---------------- WarmFlow 1.8.9（7 张核心表 + flow_form）----------------
CREATE TABLE IF NOT EXISTS flow_definition (
    id BIGINT NOT NULL AUTO_INCREMENT,
    create_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    create_by VARCHAR(64) NULL,
    update_by VARCHAR(64) NULL,
    tenant_id VARCHAR(64) NULL,
    del_flag CHAR(1) NOT NULL DEFAULT '0',
    flow_code VARCHAR(64) NULL,
    flow_name VARCHAR(128) NULL,
    model_value VARCHAR(64) NULL,
    category VARCHAR(64) NULL,
    version VARCHAR(32) NULL,
    is_publish INT NULL,
    form_custom VARCHAR(8) NULL,
    form_path VARCHAR(255) NULL,
    activity_status INT NULL,
    listener_type VARCHAR(255) NULL,
    listener_path VARCHAR(1024) NULL,
    ext TEXT NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS flow_instance (
    id BIGINT NOT NULL AUTO_INCREMENT,
    create_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    create_by VARCHAR(64) NULL,
    update_by VARCHAR(64) NULL,
    tenant_id VARCHAR(64) NULL,
    del_flag CHAR(1) NOT NULL DEFAULT '0',
    definition_id BIGINT NULL,
    flow_name VARCHAR(128) NULL,
    business_id VARCHAR(64) NULL,
    node_type INT NULL,
    node_code VARCHAR(64) NULL,
    node_name VARCHAR(128) NULL,
    variable TEXT NULL,
    flow_status VARCHAR(8) NULL,
    activity_status INT NULL,
    form_custom VARCHAR(8) NULL,
    form_path VARCHAR(255) NULL,
    def_json LONGTEXT NULL,
    ext TEXT NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS flow_node (
    id BIGINT NOT NULL AUTO_INCREMENT,
    create_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    create_by VARCHAR(64) NULL,
    update_by VARCHAR(64) NULL,
    tenant_id VARCHAR(64) NULL,
    del_flag CHAR(1) NOT NULL DEFAULT '0',
    node_type INT NULL,
    definition_id BIGINT NULL,
    node_code VARCHAR(64) NULL,
    node_name VARCHAR(128) NULL,
    permission_flag VARCHAR(1024) NULL,
    node_ratio VARCHAR(64) NULL,
    coordinate VARCHAR(64) NULL,
    version VARCHAR(32) NULL,
    any_node_skip VARCHAR(8) NULL,
    listener_type VARCHAR(255) NULL,
    listener_path VARCHAR(1024) NULL,
    form_custom VARCHAR(8) NULL,
    form_path VARCHAR(255) NULL,
    ext TEXT NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS flow_skip (
    id BIGINT NOT NULL AUTO_INCREMENT,
    create_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    create_by VARCHAR(64) NULL,
    update_by VARCHAR(64) NULL,
    tenant_id VARCHAR(64) NULL,
    del_flag CHAR(1) NOT NULL DEFAULT '0',
    definition_id BIGINT NULL,
    node_id BIGINT NULL,
    now_node_code VARCHAR(64) NULL,
    now_node_type INT NULL,
    next_node_code VARCHAR(64) NULL,
    next_node_type INT NULL,
    skip_name VARCHAR(128) NULL,
    skip_type VARCHAR(32) NULL,
    skip_condition VARCHAR(1024) NULL,
    coordinate VARCHAR(64) NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS flow_task (
    id BIGINT NOT NULL AUTO_INCREMENT,
    create_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    create_by VARCHAR(64) NULL,
    update_by VARCHAR(64) NULL,
    tenant_id VARCHAR(64) NULL,
    del_flag CHAR(1) NOT NULL DEFAULT '0',
    definition_id BIGINT NULL,
    instance_id BIGINT NULL,
    flow_name VARCHAR(128) NULL,
    business_id VARCHAR(64) NULL,
    node_code VARCHAR(64) NULL,
    node_name VARCHAR(128) NULL,
    node_type INT NULL,
    flow_status VARCHAR(8) NULL,
    form_custom VARCHAR(8) NULL,
    form_path VARCHAR(255) NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS flow_his_task (
    id BIGINT NOT NULL AUTO_INCREMENT,
    create_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    tenant_id VARCHAR(64) NULL,
    del_flag CHAR(1) NOT NULL DEFAULT '0',
    definition_id BIGINT NULL,
    flow_name VARCHAR(128) NULL,
    instance_id BIGINT NULL,
    task_id BIGINT NULL,
    cooperate_type INT NULL,
    business_id VARCHAR(64) NULL,
    node_code VARCHAR(64) NULL,
    node_name VARCHAR(128) NULL,
    node_type INT NULL,
    target_node_code VARCHAR(64) NULL,
    target_node_name VARCHAR(128) NULL,
    approver VARCHAR(64) NULL,
    collaborator VARCHAR(1024) NULL,
    skip_type VARCHAR(32) NULL,
    flow_status VARCHAR(8) NULL,
    message TEXT NULL,
    variable TEXT NULL,
    ext TEXT NULL,
    form_custom VARCHAR(8) NULL,
    form_path VARCHAR(255) NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS flow_user (
    id BIGINT NOT NULL AUTO_INCREMENT,
    create_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    create_by VARCHAR(64) NULL,
    update_by VARCHAR(64) NULL,
    tenant_id VARCHAR(64) NULL,
    del_flag CHAR(1) NOT NULL DEFAULT '0',
    type VARCHAR(8) NULL,
    processed_by VARCHAR(64) NULL,
    associated BIGINT NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS flow_form (
    id BIGINT NOT NULL AUTO_INCREMENT,
    create_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    create_by VARCHAR(64) NULL,
    update_by VARCHAR(64) NULL,
    del_flag CHAR(1) NOT NULL DEFAULT '0',
    form_code VARCHAR(64) NULL,
    form_name VARCHAR(128) NULL,
    version VARCHAR(32) NULL,
    is_publish INT NULL,
    form_type INT NULL,
    form_path VARCHAR(255) NULL,
    form_content LONGTEXT NULL,
    ext TEXT NULL,
    tenant_id VARCHAR(64) NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS notifications (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NULL,
    type VARCHAR(32) NULL,
    title VARCHAR(256) NULL,
    content VARCHAR(1024) NULL,
    approval_id BIGINT NULL,
    read_flag TINYINT(1) NOT NULL DEFAULT 0,
    created_at DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 钉钉移动端（小程序免登 + 待办通知）：审批单与钉钉待办的映射
CREATE TABLE IF NOT EXISTS dingtalk_todo (
    id BIGINT NOT NULL AUTO_INCREMENT,
    approval_id BIGINT NULL,
    source_id VARCHAR(128) NULL,
    task_id VARCHAR(128) NULL,
    executor_unionid VARCHAR(128) NULL,
    status VARCHAR(16) NULL,
    due_time DATETIME NULL,
    created_at DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 钉钉移动端：每次发钉钉待办 / 工作通知的发送记录（便于排查“为什么没收到”）
CREATE TABLE IF NOT EXISTS dingtalk_message_log (
    id BIGINT NOT NULL AUTO_INCREMENT,
    type VARCHAR(32) NULL,
    receiver VARCHAR(128) NULL,
    title VARCHAR(256) NULL,
    status VARCHAR(16) NULL,
    task_id VARCHAR(128) NULL,
    detail TEXT NULL,
    created_at DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS flow_data_records (
    id BIGINT NOT NULL AUTO_INCREMENT,
    flow_code VARCHAR(64) NULL,
    instance_id BIGINT NULL,
    record_key VARCHAR(128) NULL,
    data_json LONGTEXT NULL,
    created_at DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS flow_comments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    approval_id BIGINT NULL,
    user_id BIGINT NULL,
    user_name VARCHAR(64) NULL,
    content VARCHAR(1024) NULL,
    created_at DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 2026-12-04：操作日志 detail 改为 TEXT（排班变更日志要存完整逐格 diff JSON，VARCHAR(1024) 装不下）；
-- 已建库时启动脚本每次执行都会跑这句（改成同类型是无操作，可重复执行）。
ALTER TABLE operation_logs MODIFY COLUMN detail TEXT NULL;

-- 2026-12-04：员工排班顺序 + 班次适用部门。
-- 新库直接用上面完整建表语句即可（已含新列/新表）。
-- 已建库升级（MySQL 的 ADD COLUMN 不支持 IF NOT EXISTS，下面的语句只在旧库上手动执行一次，不要放进自动执行脚本重复跑）：
-- ALTER TABLE employees ADD COLUMN sort_order INT NOT NULL DEFAULT 0;
-- ALTER TABLE shifts ADD COLUMN all_departments TINYINT(1) NOT NULL DEFAULT 1;
-- CREATE TABLE IF NOT EXISTS shift_departments (
--     id BIGINT NOT NULL AUTO_INCREMENT,
--     shift_id BIGINT NOT NULL,
--     dept_name VARCHAR(64) NOT NULL,
--     PRIMARY KEY (id),
--     UNIQUE KEY uk_shift_dept (shift_id, dept_name)
-- ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 2026-12-04：钉钉考勤每日同步（attendance_records 新增打卡详情字段 + sync_runs 表）。
-- 新库直接用上面完整建表语句即可（已含新列/新表）。
-- 已建库升级（MySQL 的 ADD COLUMN 不支持 IF NOT EXISTS，下面的语句只在旧库上手动执行一次，不要放进自动执行脚本重复跑）：
-- ALTER TABLE attendance_records ADD COLUMN time_result VARCHAR(32) NULL;
-- ALTER TABLE attendance_records ADD COLUMN location_result VARCHAR(32) NULL;
-- ALTER TABLE attendance_records ADD COLUMN is_legal VARCHAR(8) NULL;
-- ALTER TABLE attendance_records ADD COLUMN invalid_record_type VARCHAR(64) NULL;
-- ALTER TABLE attendance_records ADD COLUMN invalid_record_msg VARCHAR(512) NULL;
-- ALTER TABLE attendance_records ADD COLUMN source_type VARCHAR(32) NULL;
-- ALTER TABLE attendance_records ADD COLUMN device_id VARCHAR(64) NULL;
-- ALTER TABLE attendance_records ADD COLUMN dingtalk_class_id BIGINT NULL;
-- ALTER TABLE attendance_records ADD COLUMN dingtalk_group_id BIGINT NULL;
-- ALTER TABLE attendance_records ADD COLUMN dingtalk_plan_id BIGINT NULL;
-- ALTER TABLE attendance_records ADD COLUMN raw_json TEXT NULL;
-- CREATE TABLE IF NOT EXISTS sync_runs (
--     id BIGINT NOT NULL AUTO_INCREMENT,
--     start_date DATE NOT NULL,
--     end_date DATE NOT NULL,
--     status VARCHAR(16) NOT NULL DEFAULT 'RUNNING',
--     total_users INT NOT NULL DEFAULT 0,
--     success_count INT NOT NULL DEFAULT 0,
--     fail_count INT NOT NULL DEFAULT 0,
--     new_records INT NOT NULL DEFAULT 0,
--     updated_records INT NOT NULL DEFAULT 0,
--     skipped_users INT NOT NULL DEFAULT 0,
--     error_message TEXT NULL,
--     duration_ms BIGINT NOT NULL DEFAULT 0,
--     triggered_by VARCHAR(16) NULL,
--     operator_id BIGINT NULL,
--     operator_name VARCHAR(64) NULL,
--     created_at DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
--     PRIMARY KEY (id)
-- ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 2026-12-10：假期类型自定义与加班转调休（leave_types / leave_balances /
-- overtime_conversions / attendance_group_overtime_policies / comp_off_grants）
CREATE TABLE IF NOT EXISTS leave_types (
    id BIGINT NOT NULL AUTO_INCREMENT,
    code VARCHAR(32) NOT NULL,
    name VARCHAR(64) NOT NULL,
    enabled TINYINT(1) NOT NULL DEFAULT 1,
    sort_order INT NOT NULL DEFAULT 0,
    need_balance TINYINT(1) NOT NULL DEFAULT 0,
    annual_quota_hours DOUBLE NULL,
    accrual_rule VARCHAR(32) NULL,
    flow_code VARCHAR(64) NULL,
    need_attachment TINYINT(1) NOT NULL DEFAULT 0,
    expire_rule VARCHAR(512) NULL,
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_leave_type_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT IGNORE INTO leave_types (code, name, enabled, sort_order, need_balance, annual_quota_hours, accrual_rule, flow_code, need_attachment, expire_rule) VALUES
('ANNUAL', '年假', 1, 1, 1, NULL, 'BY_SENIORITY', 'leave-approval', 0, NULL),
('COMP_OFF', '调休假', 1, 2, 1, 0, 'FROM_OVERTIME', 'leave-approval', 0, '{"months":12,"notifyBeforeDays":7}'),
('MARRIAGE', '婚假', 1, 3, 1, 24, 'FIXED', 'marriage-approval', 0, NULL),
('MATERNITY', '产假', 1, 4, 1, 784, 'FIXED', 'maternity-approval', 0, NULL),
('BEREAVEMENT', '丧假', 1, 5, 1, 24, 'FIXED', 'bereavement-approval', 0, NULL),
('SICK', '病假', 1, 6, 0, NULL, NULL, 'leave-approval', 1, NULL),
('PERSONAL', '事假', 1, 7, 0, NULL, NULL, 'leave-approval', 0, NULL),
('OTHER', '其他', 1, 8, 0, NULL, NULL, 'leave-approval', 0, NULL);

CREATE TABLE IF NOT EXISTS leave_balances (
    id BIGINT NOT NULL AUTO_INCREMENT,
    employee_id BIGINT NOT NULL,
    leave_type_code VARCHAR(32) NOT NULL,
    balance_year INT NOT NULL,
    total_hours DOUBLE NOT NULL DEFAULT 0,
    used_hours DOUBLE NOT NULL DEFAULT 0,
    remaining_hours DOUBLE NOT NULL DEFAULT 0,
    updated_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_leave_bal_emp_type_year (employee_id, leave_type_code, balance_year)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS overtime_conversions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    approval_id BIGINT NOT NULL,
    employee_id BIGINT NOT NULL,
    dept_name VARCHAR(64) NULL,
    overtime_date DATE NULL,
    overtime_hours DOUBLE NOT NULL DEFAULT 0,
    sub_type VARCHAR(32) NULL,
    mode VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    comp_off_hours DOUBLE NOT NULL DEFAULT 0,
    work_hours DOUBLE NOT NULL DEFAULT 0,
    ratio_applied DOUBLE NULL,
    decided_by BIGINT NULL,
    decided_at DATETIME NULL,
    expires_at DATETIME NULL,
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ot_conv_approval (approval_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS attendance_group_overtime_policies (
    id BIGINT NOT NULL AUTO_INCREMENT,
    group_id VARCHAR(64) NOT NULL,
    convert_mode VARCHAR(32) NOT NULL DEFAULT 'MANUAL',
    ratio_weekday DOUBLE NOT NULL DEFAULT 1,
    ratio_weekend DOUBLE NOT NULL DEFAULT 1,
    ratio_holiday DOUBLE NOT NULL DEFAULT 1,
    updated_by BIGINT NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_ot_policy_group (group_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS comp_off_grants (
    id BIGINT NOT NULL AUTO_INCREMENT,
    employee_id BIGINT NOT NULL,
    conversion_id BIGINT NULL,
    approval_id BIGINT NULL,
    total_hours DOUBLE NOT NULL DEFAULT 0,
    remaining_hours DOUBLE NOT NULL DEFAULT 0,
    granted_at DATETIME NULL,
    expires_at DATETIME NULL,
    expiry_notified TINYINT(1) NOT NULL DEFAULT 0,
    expired TINYINT(1) NOT NULL DEFAULT 0,
    created_at DATETIME NULL,
    PRIMARY KEY (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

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
