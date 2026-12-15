-- 已有数据库补索引（新装库不用跑，schema.sql 里已带）。
-- MySQL 不支持 ADD INDEX IF NOT EXISTS，重复执行会报 Duplicate key name，跑一次即可；
-- 若某条已存在，跳过那条继续后面的。
ALTER TABLE approvals ADD INDEX idx_approvals_applicant (applicant_id, id);
ALTER TABLE approvals ADD INDEX idx_approvals_flow_instance (flow_instance_id);
ALTER TABLE operation_logs ADD INDEX idx_oplogs_operator (operator_id, id);
ALTER TABLE operation_logs ADD INDEX idx_oplogs_module (module, id);
ALTER TABLE operation_logs ADD INDEX idx_oplogs_created (created_at);
