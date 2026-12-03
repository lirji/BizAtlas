-- Production 独立数据库的内容任务表。定义沿用 V1 V002__authoring.sql，已有任务可使用同结构恢复。
CREATE TABLE content_task (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '任务主键',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '所属空间',
  kind VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT '生产、复核、迁移或AI任务',
  title VARCHAR(240) NOT NULL COMMENT '工作项名称',
  status VARCHAR(16) NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN、RUNNING、DONE、CANCELLED、FAILED',
  assignee_id BIGINT UNSIGNED NULL COMMENT '待办责任人',
  input_details JSON NULL COMMENT '允许的精确引用、触发依据和范围',
  result_details JSON NULL COMMENT '审阅结果或脱敏指针',
  lock_version BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '并发更新或领取围栏',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
  PRIMARY KEY (id),
  KEY ix_task_inbox (workspace_id,status,assignee_id,id),
  FOREIGN KEY (workspace_id) REFERENCES workspace (id),
  FOREIGN KEY (assignee_id) REFERENCES account (id),
  CHECK (status IN ('OPEN','RUNNING','DONE','CANCELLED','FAILED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='生产、复核、补缺、关系迁移及AI草稿的统一任务工作台';
