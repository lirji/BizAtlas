-- V003 的 MySQL 原始检查名称。保留已有回合状态并补充调用者停止后的终态。
ALTER TABLE assistant_turn_request DROP CHECK assistant_turn_request_chk_1,
  MODIFY state VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '执行状态 RUNNING、SAVED、FAILED 或 CANCELLED',
  ADD CONSTRAINT ck_assistant_turn_request_state CHECK ((state='RUNNING' AND lease_token IS NOT NULL AND lease_until IS NOT NULL)
    OR (state IN ('SAVED','FAILED','CANCELLED') AND lease_token IS NULL AND lease_until IS NULL));
