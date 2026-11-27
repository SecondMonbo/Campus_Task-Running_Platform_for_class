-- 管理端 · 低分任务发布复核队列
-- 任务原有业务状态保持不变；复核状态独立控制公开可见性。历史任务默认 APPROVED。
ALTER TABLE task ADD COLUMN review_status VARCHAR(32) NOT NULL DEFAULT 'APPROVED';

CREATE INDEX idx_task_review_status ON task (review_status);
