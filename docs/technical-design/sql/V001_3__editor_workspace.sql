CREATE TABLE knowledge_draft (
  id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '编辑工作态稳定标识',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '归属知识空间',
  author_account_id BIGINT UNSIGNED NOT NULL COMMENT '可维护该草稿的作者',
  base_version_id BIGINT UNSIGNED NULL COMMENT '从现有知识起草时的精确版本',
  base_release INT UNSIGNED NULL COMMENT '起草时读取的探索发行序号',
  revision BIGINT UNSIGNED NOT NULL COMMENT '工作态保存修订号，用于并发校验',
  payload JSON NOT NULL COMMENT '标题、类型、分类、摘要及结构化作者正文',
  saved_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '最近保存时间，使用 UTC',
  PRIMARY KEY (workspace_id,author_account_id,id),
  KEY ix_draft_list (workspace_id,author_account_id,saved_at,id),
  FOREIGN KEY (workspace_id) REFERENCES workspace(id),
  FOREIGN KEY (author_account_id) REFERENCES account(id),
  FOREIGN KEY (base_version_id) REFERENCES knowledge_version(id),
  CHECK (revision>0 AND (base_version_id IS NULL)=(base_release IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='编辑工作草稿，送审前与不可变知识版本独立';

CREATE TABLE draft_illustration (
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '草稿所在空间',
  author_account_id BIGINT UNSIGNED NOT NULL COMMENT '图与草稿共用作者边界',
  draft_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '所关联的编辑工作草稿',
  id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '插图精确标识，内容不可覆盖',
  asset_sha BINARY(32) NOT NULL COMMENT '归一化图片及声明内容指纹，用于幂等确认',
  caption VARCHAR(200) NOT NULL COMMENT '图名称',
  alt_text VARCHAR(400) NOT NULL COMMENT '替代文本或业务标注',
  reuse_code VARCHAR(16) NOT NULL COMMENT '原创或已获许可',
  source_url VARCHAR(512) NULL COMMENT '获授权图片的公开来源地址',
  permission_note VARCHAR(400) NOT NULL COMMENT '作者或取得许可的依据及使用范围',
  image_bytes MEDIUMBLOB NOT NULL COMMENT '去除元数据后的 PNG 内容',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '首次上传时间，使用 UTC',
  PRIMARY KEY (workspace_id,author_account_id,draft_id,id),
  FOREIGN KEY (workspace_id,author_account_id,draft_id) REFERENCES knowledge_draft(workspace_id,author_account_id,id),
  CHECK (reuse_code IN ('ORIGINAL','LICENSED')),
  CHECK (reuse_code <> 'LICENSED' OR source_url IS NOT NULL)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='草稿图像及许可记录，沿草稿授权读取';
