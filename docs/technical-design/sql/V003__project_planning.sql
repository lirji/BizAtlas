CREATE TABLE project (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '项目主键',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '项目所属空间',
  owner_id BIGINT UNSIGNED NOT NULL COMMENT '负责且可访问该项目的账号',
  project_key CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '客户端创建标识，也是创建幂等键',
  title VARCHAR(240) NOT NULL COMMENT '项目名称',
  release_sequence INT UNSIGNED NOT NULL COMMENT '固定的探索发行序号',
  lock_version INT UNSIGNED NOT NULL DEFAULT 1 COMMENT '当前已保存项目修订',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '创建时间',
  PRIMARY KEY (id),
  UNIQUE KEY uq_project_key (workspace_id, owner_id, project_key),
  KEY ix_project_owner_list (workspace_id, owner_id, id),
  FOREIGN KEY (workspace_id) REFERENCES workspace (id),
  FOREIGN KEY (owner_id) REFERENCES account (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='采用固定发行的个人建设项目';

CREATE TABLE project_snapshot (
  project_id BIGINT UNSIGNED NOT NULL COMMENT '所属项目主键',
  sequence_no INT UNSIGNED NOT NULL COMMENT '项目内不可变修订号',
  request_key CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '在同一项目内防止重复保存的请求标识',
  snapshot_json JSON NOT NULL COMMENT '用户提交的目标、背景、分类及系统决定',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '修订保存时间',
  PRIMARY KEY (project_id, sequence_no),
  UNIQUE KEY uq_project_snapshot_request (project_id, request_key),
  FOREIGN KEY (project_id) REFERENCES project (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='项目的不可变研究方案修订';
