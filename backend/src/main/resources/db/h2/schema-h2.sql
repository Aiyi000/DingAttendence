-- 排班考勤管理系统 - H2 建表脚本（仅 h2 profile：无 MySQL 环境时的演示验证）
-- 与 db/mysql/schema.sql 同表同列，语法按 H2（MODE=MySQL）调整：
-- 去掉 ENGINE/CHARSET，TINYINT(1) 改 BOOLEAN，LONGTEXT 改 TEXT。
-- 由 Spring Boot 启动时自动执行（spring.sql.init.mode=always）。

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
);

CREATE TABLE IF NOT EXISTS attendance_groups (
    id BIGINT NOT NULL AUTO_INCREMENT,
    group_id VARCHAR(64) NULL,
    name VARCHAR(128) NULL,
    dept_name VARCHAR(64) NULL,
    created_at DATETIME NULL,
    PRIMARY KEY (id)
);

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
);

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
);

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
);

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
);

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
);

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
);

CREATE TABLE IF NOT EXISTS shifts (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(64) NOT NULL,
    code VARCHAR(32) NOT NULL,
    start_time TIME NULL,
    end_time TIME NULL,
    work_hours DOUBLE NOT NULL DEFAULT 0,
    overnight BOOLEAN NOT NULL DEFAULT 0,
    rest_minutes INT NOT NULL DEFAULT 0,
    color VARCHAR(16) NOT NULL DEFAULT '#2563eb',
    enabled BOOLEAN NOT NULL DEFAULT 1,
    all_departments BOOLEAN NOT NULL DEFAULT 1,
    remark VARCHAR(512) NULL,
    created_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_code (code)
);

CREATE TABLE IF NOT EXISTS shift_departments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    shift_id BIGINT NOT NULL,
    dept_name VARCHAR(64) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_shift_dept (shift_id, dept_name)
);

CREATE TABLE IF NOT EXISTS shift_segments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    shift_id BIGINT NOT NULL,
    seq INT NOT NULL DEFAULT 0,
    start_time TIME NULL,
    end_time TIME NULL,
    PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS users (
    id BIGINT NOT NULL AUTO_INCREMENT,
    username VARCHAR(64) NOT NULL,
    password_hash VARCHAR(128) NOT NULL,
    display_name VARCHAR(64) NULL,
    role VARCHAR(32) NOT NULL,
    department VARCHAR(64) NULL,
    employee_id BIGINT NULL,
    enabled BOOLEAN NOT NULL DEFAULT 1,
    created_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_username (username)
);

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
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_approvals_applicant ON approvals (applicant_id, id);
CREATE INDEX IF NOT EXISTS idx_approvals_flow_instance ON approvals (flow_instance_id);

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
    PRIMARY KEY (id)
);

CREATE INDEX IF NOT EXISTS idx_oplogs_operator ON operation_logs (operator_id, id);
CREATE INDEX IF NOT EXISTS idx_oplogs_module ON operation_logs (module, id);
CREATE INDEX IF NOT EXISTS idx_oplogs_created ON operation_logs (created_at);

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
);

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
    def_json TEXT NULL,
    ext TEXT NULL,
    PRIMARY KEY (id)
);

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
);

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
);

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
);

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
);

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
);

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
    form_content TEXT NULL,
    ext TEXT NULL,
    tenant_id VARCHAR(64) NULL,
    PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS notifications (
    id BIGINT NOT NULL AUTO_INCREMENT,
    user_id BIGINT NULL,
    type VARCHAR(32) NULL,
    title VARCHAR(256) NULL,
    content VARCHAR(1024) NULL,
    approval_id BIGINT NULL,
    read_flag BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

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
);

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
);

CREATE TABLE IF NOT EXISTS flow_data_records (
    id BIGINT NOT NULL AUTO_INCREMENT,
    flow_code VARCHAR(64) NULL,
    instance_id BIGINT NULL,
    record_key VARCHAR(128) NULL,
    data_json TEXT NULL,
    created_at DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS flow_comments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    approval_id BIGINT NULL,
    user_id BIGINT NULL,
    user_name VARCHAR(64) NULL,
    content VARCHAR(1024) NULL,
    created_at DATETIME NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
);

-- 2026-12-04：操作日志 detail 改为 TEXT（排班变更日志要存完整逐格 diff JSON，VARCHAR(1024) 装不下）；
-- 已建库时启动脚本每次执行都会跑这句（改成同类型是无操作，可重复执行）。
ALTER TABLE operation_logs ALTER COLUMN detail SET DATA TYPE TEXT;

-- 2026-12-04：员工排班顺序 + 班次适用部门（H2 支持 ADD COLUMN IF NOT EXISTS，可重复执行）。
ALTER TABLE employees ADD COLUMN IF NOT EXISTS sort_order INT NOT NULL DEFAULT 0;
ALTER TABLE shifts ADD COLUMN IF NOT EXISTS all_departments BOOLEAN NOT NULL DEFAULT 1;

-- 2026-12-04：钉钉考勤每日同步（H2 支持 ADD COLUMN IF NOT EXISTS，可重复执行）。
ALTER TABLE attendance_records ADD COLUMN IF NOT EXISTS time_result VARCHAR(32) NULL;
ALTER TABLE attendance_records ADD COLUMN IF NOT EXISTS location_result VARCHAR(32) NULL;
ALTER TABLE attendance_records ADD COLUMN IF NOT EXISTS is_legal VARCHAR(8) NULL;
ALTER TABLE attendance_records ADD COLUMN IF NOT EXISTS invalid_record_type VARCHAR(64) NULL;
ALTER TABLE attendance_records ADD COLUMN IF NOT EXISTS invalid_record_msg VARCHAR(512) NULL;
ALTER TABLE attendance_records ADD COLUMN IF NOT EXISTS source_type VARCHAR(32) NULL;
ALTER TABLE attendance_records ADD COLUMN IF NOT EXISTS device_id VARCHAR(64) NULL;
ALTER TABLE attendance_records ADD COLUMN IF NOT EXISTS dingtalk_class_id BIGINT NULL;
ALTER TABLE attendance_records ADD COLUMN IF NOT EXISTS dingtalk_group_id BIGINT NULL;
ALTER TABLE attendance_records ADD COLUMN IF NOT EXISTS dingtalk_plan_id BIGINT NULL;
ALTER TABLE attendance_records ADD COLUMN IF NOT EXISTS raw_json TEXT NULL;

CREATE TABLE IF NOT EXISTS shift_departments (
    id BIGINT NOT NULL AUTO_INCREMENT,
    shift_id BIGINT NOT NULL,
    dept_name VARCHAR(64) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_shift_dept (shift_id, dept_name)
);

-- 2026-12-10：假期类型自定义与加班转调休（leave_types / leave_balances /
-- overtime_conversions / attendance_group_overtime_policies / comp_off_grants）
CREATE TABLE IF NOT EXISTS leave_types (
    id BIGINT NOT NULL AUTO_INCREMENT,
    code VARCHAR(32) NOT NULL,
    name VARCHAR(64) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    sort_order INT NOT NULL DEFAULT 0,
    need_balance BOOLEAN NOT NULL DEFAULT FALSE,
    annual_quota_hours DOUBLE NULL,
    accrual_rule VARCHAR(32) NULL,
    flow_code VARCHAR(64) NULL,
    need_attachment BOOLEAN NOT NULL DEFAULT FALSE,
    expire_rule VARCHAR(512) NULL,
    created_at DATETIME NULL,
    updated_at DATETIME NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_leave_type_code (code)
);

MERGE INTO leave_types (code, name, enabled, sort_order, need_balance, annual_quota_hours, accrual_rule, flow_code, need_attachment, expire_rule) KEY (code) VALUES
('ANNUAL', '年假', TRUE, 1, TRUE, NULL, 'BY_SENIORITY', 'leave-approval', FALSE, NULL),
('COMP_OFF', '调休假', TRUE, 2, TRUE, 0, 'FROM_OVERTIME', 'leave-approval', FALSE, '{"months":12,"notifyBeforeDays":7}'),
('MARRIAGE', '婚假', TRUE, 3, TRUE, 24, 'FIXED', 'marriage-approval', FALSE, NULL),
('MATERNITY', '产假', TRUE, 4, TRUE, 784, 'FIXED', 'maternity-approval', FALSE, NULL),
('BEREAVEMENT', '丧假', TRUE, 5, TRUE, 24, 'FIXED', 'bereavement-approval', FALSE, NULL),
('SICK', '病假', TRUE, 6, FALSE, NULL, NULL, 'leave-approval', TRUE, NULL),
('PERSONAL', '事假', TRUE, 7, FALSE, NULL, NULL, 'leave-approval', FALSE, NULL),
('OTHER', '其他', TRUE, 8, FALSE, NULL, NULL, 'leave-approval', FALSE, NULL);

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
);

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
);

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
);

CREATE TABLE IF NOT EXISTS comp_off_grants (
    id BIGINT NOT NULL AUTO_INCREMENT,
    employee_id BIGINT NOT NULL,
    conversion_id BIGINT NULL,
    approval_id BIGINT NULL,
    total_hours DOUBLE NOT NULL DEFAULT 0,
    remaining_hours DOUBLE NOT NULL DEFAULT 0,
    granted_at DATETIME NULL,
    expires_at DATETIME NULL,
    expiry_notified BOOLEAN NOT NULL DEFAULT FALSE,
    expired BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME NULL,
    PRIMARY KEY (id)
);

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
    UNIQUE (cal_date)
);

MERGE INTO work_calendar (cal_date, day_type, name, statutory) KEY (cal_date) VALUES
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
