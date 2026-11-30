-- 技术设计草案，实施时以 Flyway 审核提交。时间会话固定 UTC。

CREATE TABLE project (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '项目主键',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '项目空间',
  owner_id BIGINT UNSIGNED NOT NULL COMMENT '项目负责人',
  project_key VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '空间内稳定项目编码',
  title VARCHAR(240) NOT NULL COMMENT '项目名称',
  context_json JSON NOT NULL COMMENT '适用性条件与项目语境',
  lock_version BIGINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '项目可写态 CAS',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
  PRIMARY KEY (id),
  UNIQUE KEY uq_project_key (workspace_id,project_key),
  FOREIGN KEY (workspace_id) REFERENCES workspace (id),
  FOREIGN KEY (owner_id) REFERENCES account (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='空间内建设项目，引用共享知识的独立上下文';

CREATE TABLE project_member (
  project_id BIGINT UNSIGNED NOT NULL COMMENT '项目',
  account_id BIGINT UNSIGNED NOT NULL COMMENT '获许成员',
  project_role VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT 'OWNER、EDITOR 或 READER',
  PRIMARY KEY (project_id,account_id),
  KEY ix_project_user (account_id,project_id),
  FOREIGN KEY (project_id) REFERENCES project (id),
  FOREIGN KEY (account_id) REFERENCES account (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='项目专属访问授权，空间角色仅提供动作上限';

CREATE TABLE project_choice (
  project_id BIGINT UNSIGNED NOT NULL COMMENT '项目',
  item_id BIGINT UNSIGNED NOT NULL COMMENT '选项所属知识身份',
  version_id BIGINT UNSIGNED NOT NULL COMMENT '显式选中的知识版本',
  choice_state VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT 'ACCEPTED、EXCLUDED 或 UNCONFIRMED',
  local_delta JSON NULL COMMENT '经允许的项目差异',
  reason TEXT NOT NULL COMMENT '选择或排除理由',
  PRIMARY KEY (project_id,item_id),
  FOREIGN KEY (project_id) REFERENCES project (id),
  FOREIGN KEY (version_id,item_id) REFERENCES knowledge_version (id,item_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='当前项目选择和本地覆盖，独立于共享版本';

CREATE TABLE project_snapshot (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '方案版本主键',
  project_id BIGINT UNSIGNED NOT NULL COMMENT '所属项目',
  sequence_no INT UNSIGNED NOT NULL COMMENT '项目内顺序',
  template_id BIGINT UNSIGNED NULL COMMENT '精确方案编排版本',
  state VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT 'DRAFT 或 CONFIRMED',
  snapshot_json JSON NOT NULL COMMENT '含精确版本、条件、许可判断及用户选择的历史记录',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '快照时间',
  PRIMARY KEY (id),
  UNIQUE KEY uq_project_snapshot (project_id,sequence_no),
  FOREIGN KEY (project_id) REFERENCES project (id),
  FOREIGN KEY (template_id) REFERENCES collection_version (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='冻结模板、引用、选择及当时结果的项目方案版本';

CREATE TABLE quality_report (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '评估主键',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '责任空间',
  manifest_id BIGINT UNSIGNED NOT NULL COMMENT '固定考察范围',
  checklist_id BIGINT UNSIGNED NOT NULL COMMENT '作为SET管理的精确检查清单',
  status VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT 'DRAFT 或 RECORDED',
  report_json JSON NOT NULL COMMENT '分母、明细、证据及状态',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '评估时间',
  PRIMARY KEY (id),
  KEY ix_quality_recent (workspace_id,created_at,id),
  FOREIGN KEY (workspace_id) REFERENCES workspace (id),
  FOREIGN KEY (manifest_id) REFERENCES release_manifest (id),
  FOREIGN KEY (checklist_id) REFERENCES collection_version (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='按固定检查清单和目标发行保存可复算结果';

CREATE TABLE quality_issue (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '问题主键',
  report_id BIGINT UNSIGNED NULL COMMENT '来源检查报告',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '责任空间',
  target_ref VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '授权范围内问题目标',
  issue_type VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT 'MISSING、OUTDATED、DISPUTED 等',
  status VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT 'OPEN、RESOLVED、ACCEPTED',
  followup_task_id BIGINT UNSIGNED NULL COMMENT '关联知识建设任务',
  reason TEXT NOT NULL COMMENT '缺口判定依据',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '发现时间',
  PRIMARY KEY (id),
  KEY ix_issue_queue (workspace_id,status,id),
  FOREIGN KEY (report_id) REFERENCES quality_report (id),
  FOREIGN KEY (workspace_id) REFERENCES workspace (id),
  FOREIGN KEY (followup_task_id) REFERENCES content_task (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='内容冲突、未证实关系与覆盖缺口的责任记录';

CREATE TABLE export_receipt (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '导出主键',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '操作空间',
  actor_id BIGINT UNSIGNED NOT NULL COMMENT '请求主体',
  snapshot_id BIGINT UNSIGNED NULL COMMENT '可空项目快照',
  collection_id BIGINT UNSIGNED NULL COMMENT '可空精确知识包版本',
  request_key VARCHAR(191) COLLATE utf8mb4_bin NOT NULL COMMENT '调用幂等键',
  input_sha BINARY(32) NOT NULL COMMENT '选定用途与参数指纹',
  status VARCHAR(40) COLLATE utf8mb4_bin NOT NULL COMMENT '请求、生成、就绪、失败及过期状态',
  artifact_key VARCHAR(220) NULL COMMENT '许可校验后才可访问的存储键',
  expires_at DATETIME(6) NULL COMMENT '领取的截止时间',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '生成请求时间',
  PRIMARY KEY (id),
  UNIQUE KEY uq_export_request (workspace_id,actor_id,request_key),
  KEY ix_export_expire (status,expires_at,id),
  FOREIGN KEY (workspace_id) REFERENCES workspace (id),
  FOREIGN KEY (actor_id) REFERENCES account (id),
  FOREIGN KEY (snapshot_id) REFERENCES project_snapshot (id),
  FOREIGN KEY (collection_id) REFERENCES collection_version (id),
  CHECK ((snapshot_id IS NULL)<>(collection_id IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='有期限的导出清单及受保护文件领取状态';
