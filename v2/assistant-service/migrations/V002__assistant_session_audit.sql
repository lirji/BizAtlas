CREATE TABLE assistant_session_event (
    session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '被创建或归档的私有会话标识',
    action_code VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '审计动作的稳定编码 CREATED 或 ARCHIVED',
    workspace_id BIGINT UNSIGNED NOT NULL COMMENT '权威空间内部主键',
    actor_id BIGINT UNSIGNED NOT NULL COMMENT '权威绑定的操作者账号内部主键',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '审计动作提交时间，UTC',
    PRIMARY KEY (session_id,action_code),
    FOREIGN KEY (session_id) REFERENCES assistant_session(id),
    CHECK (action_code IN ('CREATED','ARCHIVED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='会话生命周期与所有人写入审计';
