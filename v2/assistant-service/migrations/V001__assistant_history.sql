-- 独立助手库保留 V1 会话及生成回执标识。账号与空间由外部知识权威实时解析。
CREATE TABLE assistant_session (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '沿用原答问会话 UUID',
    workspace_id BIGINT UNSIGNED NOT NULL COMMENT '权威库的稳定工作空间内部主键',
    account_id BIGINT UNSIGNED NOT NULL COMMENT '权威已绑定的会话所有账号内部主键',
    label VARCHAR(120) NOT NULL COMMENT '会话标题，由所有人设置',
    archived_at DATETIME(6) NULL COMMENT '归档时间，空值表示活动会话',
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '最近更新时间，UTC',
    PRIMARY KEY (id),
    KEY ix_assistant_owner (workspace_id,account_id,archived_at,updated_at,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='独立助手服务管理的私有会话及归属';

CREATE TABLE assistant_turn (
    session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '本条问答所在的会话 UUID',
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '沿用原生成请求 UUID 并用于会话内幂等',
    question TEXT NOT NULL COMMENT '原始用户问题',
    answer JSON NOT NULL COMMENT '原回答与精确引用，披露前检查当前授权',
    answer_format VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'V1' COMMENT '持久化回答格式，现有迁移值为 V1',
    elapsed_ms INT UNSIGNED NOT NULL COMMENT '原问题从检索到完成回执的毫秒数',
    created_at DATETIME(6) NOT NULL COMMENT '原回执提交时间，UTC',
    PRIMARY KEY (session_id,id),
    KEY ix_assistant_turns (session_id,created_at,id),
    FOREIGN KEY (session_id) REFERENCES assistant_session(id),
    CHECK (answer_format='V1')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='回放的私有问答、来源与披露检查输入';
