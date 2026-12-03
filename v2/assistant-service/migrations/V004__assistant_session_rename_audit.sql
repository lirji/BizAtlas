CREATE TABLE assistant_session_rename_event (
    session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '改名的私有会话标识',
    command_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '作者提交的幂等命令标识',
    request_sha BINARY(32) NOT NULL COMMENT '原标题及目标标题的规范请求指纹，避免重复保存私有标题',
    workspace_id BIGINT UNSIGNED NOT NULL COMMENT '权威工作空间内部主键',
    actor_id BIGINT UNSIGNED NOT NULL COMMENT '权威绑定的会话作者内部主键',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '改名提交时间，UTC',
    PRIMARY KEY (session_id,command_id),
    CONSTRAINT fk_assistant_rename_session FOREIGN KEY (session_id) REFERENCES assistant_session(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='会话重复改名的幂等回执与事务审计';
