-- 管理端 · 投诉成立扣分
-- 投诉处理动作新增 CREDIT_ADJUSTMENT（扣除信用分），与后端 ComplaintAction 枚举对齐。
ALTER TABLE complaint_actions DROP CONSTRAINT IF EXISTS complaint_actions_action_check;

ALTER TABLE complaint_actions
  ADD CONSTRAINT complaint_actions_action_check
  CHECK (action IN ('WARNING', 'LOG_ONLY', 'OFFLINE_REFERRAL', 'CREDIT_ADJUSTMENT'));