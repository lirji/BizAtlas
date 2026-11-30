-- 内容任务和导入批次，时间会话固定 UTC。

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

CREATE TABLE import_batch (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '批次内部主键',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '目标空间',
  actor_id BIGINT UNSIGNED NOT NULL COMMENT '认证主体，确定幂等作用域',
  batch_key VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '外部批次ID',
  revision_no INT UNSIGNED NOT NULL COMMENT '外部修订',
  input_sha BINARY(32) NOT NULL COMMENT '原逻辑载荷SHA256',
  preview_sha BINARY(32) NULL COMMENT '解析依赖、计划和权限版本的摘要',
  execution_plan JSON NULL COMMENT '提交时冻结的完整计划，含选集、精确映射、审批决定、Schema词表、依赖及顺序',
  selection_sha BINARY(32) NULL COMMENT '提交后冻结的选择集合摘要',
  commit_key VARCHAR(128) COLLATE utf8mb4_bin NULL COMMENT '首次接受提交的命令凭据',
  input_payload JSON NOT NULL COMMENT '冻结的逻辑交换对象，重试和逐项映射的原始输入',
  artifact_text MEDIUMTEXT NOT NULL COMMENT '接收的 UTF-8 原文，供导入责任人审计',
  preview_key VARCHAR(128) COLLATE utf8mb4_bin NOT NULL COMMENT '上传时的幂等命令键',
  artifact_key VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '上传原件不可变存储键',
  status VARCHAR(20) NOT NULL DEFAULT 'VALIDATING' COMMENT '阶段状态',
  lease_until DATETIME(6) NULL COMMENT '执行租约到期时间',
  lease_fence BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '执行者围栏令牌',
  result_summary JSON NULL COMMENT '各项已提交或受阻汇总',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
  PRIMARY KEY (id),
  UNIQUE KEY uq_import_batch (workspace_id,actor_id,batch_key,revision_no),
  UNIQUE KEY uq_import_preview_key (workspace_id,actor_id,preview_key),
  KEY ix_import_recovery (status,lease_until,id),
  FOREIGN KEY (workspace_id) REFERENCES workspace (id),
  FOREIGN KEY (actor_id) REFERENCES account (id),
  CHECK (revision_no>0),
  CHECK (status IN ('VALIDATING','PREVIEW_READY','RUNNING','COMPLETED','PARTIAL','REJECTED','RECOVERABLE')),
  CHECK (commit_key IS NULL OR (execution_plan IS NOT NULL AND selection_sha IS NOT NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='批次修订、指纹、预览及恢复游标';

CREATE TABLE import_entry (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '条目主键',
  batch_id BIGINT UNSIGNED NOT NULL COMMENT '批次修订',
  item_key VARCHAR(394) COLLATE utf8mb4_bin NOT NULL COMMENT '稳定条目引用或非法项地址',
  position INT UNSIGNED NOT NULL COMMENT '输入展示顺序',
  state VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT '确认前条目状态与执行回执状态，转移由应用枚举校验',
  content_sha BINARY(32) NULL COMMENT '可解析条目自身指纹',
  pointer_text VARCHAR(512) NULL COMMENT '安全的JSON Pointer',
  error_code VARCHAR(64) NULL COMMENT '稳定、可披露的结果码',
  result_ref VARCHAR(394) NULL COMMENT '已写草稿的精确引用',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '建立时间',
  PRIMARY KEY (id),
  UNIQUE KEY uq_import_entry (batch_id,item_key),
  UNIQUE KEY uq_import_order (batch_id,position),
  KEY ix_import_pending (batch_id,state,position),
  FOREIGN KEY (batch_id) REFERENCES import_batch (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='落盘条目计划及逐项最终回执，依据事务消除重复提交';
