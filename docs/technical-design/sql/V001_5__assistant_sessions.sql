CREATE TABLE assistant_session (
  id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '助手会话标识',
  workspace_id BIGINT UNSIGNED NOT NULL COMMENT '检索和会话所属空间',
  account_id BIGINT UNSIGNED NOT NULL COMMENT '会话所有人',
  label VARCHAR(120) NOT NULL COMMENT '用户设置的会话标题',
  archived_at DATETIME(6) NULL COMMENT '归档时间，空值为活动会话',
  updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '最近写入时间，使用 UTC',
  PRIMARY KEY (id),
  KEY ix_assistant_owner (workspace_id,account_id,archived_at,updated_at,id),
  FOREIGN KEY (workspace_id) REFERENCES workspace(id),
  FOREIGN KEY (account_id) REFERENCES account(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='私有业务问答会话与标题';

CREATE TABLE assistant_turn (
  session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '问答所属会话',
  id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '生成请求标识，保证成功结果唯一',
  question TEXT NOT NULL COMMENT '用户输入的业务问题',
  answer JSON NOT NULL COMMENT '经校验的回答及精确引用',
  elapsed_ms INT UNSIGNED NOT NULL COMMENT '从开始检索到完成生成的耗时',
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '成功提交时间，使用 UTC',
  PRIMARY KEY (session_id,id),
  KEY ix_assistant_turns (session_id,created_at,id),
  FOREIGN KEY (session_id) REFERENCES assistant_session(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='成功问答及历史引用，用当前权限重新投影';
