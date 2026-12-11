ALTER TABLE assistant_personal_memory
    ADD COLUMN source_session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '本人确认候选后的原会话，手动创建或删除后为空',
    ADD COLUMN source_turn_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '本人确认候选后的原始用户回合，手动创建或删除后为空',
    ADD COLUMN valid_until DATETIME(6) NULL COMMENT '本人选定的有效期截止时间，UTC，空值表示长期有效',
    ADD COLUMN topic_key VARBINARY(255) NULL COMMENT '用于识别候选冲突的规范化主题，删除时清空',
    ADD COLUMN forgotten_digest BINARY(32) NULL COMMENT '本人隔离的规范化原文摘要，删除后阻止重复提取',
    ADD KEY ix_personal_memory_topic (workspace_id,account_id,category,topic_key,id),
    ADD KEY ix_personal_memory_forgotten (workspace_id,account_id,forgotten_digest);

CREATE TABLE assistant_memory_preferences (
    workspace_id BIGINT NOT NULL COMMENT '权威确认的个人记忆空间主键',
    account_id BIGINT NOT NULL COMMENT '权威确认的个人记忆所有人主键',
    enabled BOOLEAN NOT NULL COMMENT '本人是否启用自动提取及跨会话本地匹配，缺省关闭',
    revision BIGINT NOT NULL COMMENT '开关修订，用于并发更新和撤回已使用的自动记忆回执',
    PRIMARY KEY (workspace_id, account_id),
    CONSTRAINT ck_memory_preferences CHECK (workspace_id > 0 AND account_id > 0 AND revision >= 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='按当前账号和空间隔离的个人自动记忆开关';

CREATE TABLE assistant_memory_candidate (
    workspace_id BIGINT NOT NULL COMMENT '权威确认的个人记忆空间主键',
    account_id BIGINT NOT NULL COMMENT '权威确认的个人记忆所有人主键',
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '待审候选 UUID，也作为新确认记忆的稳定标识',
    source_session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '本人原始会话，仅待审阶段保留',
    source_turn_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '已提交的原始用户回合，仅待审阶段保留',
    category VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '由明确陈述类型得到的稳定分类码，仅待审阶段保留',
    body VARCHAR(1000) NULL COMMENT '待本人审阅的用户原话片段，确认、拒绝或过期后清空',
    topic_key VARBINARY(255) NULL COMMENT '候选的规范化主题，用于提示已确认决策冲突',
    normalized_digest BINARY(32) NOT NULL COMMENT '按本人空间隔离的规范化正文摘要，用于合并或禁止重复提取',
    state VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '候选状态码，PENDING 待审，ACCEPTED 已处理，REJECTED 已拒绝，EXPIRED 已失效',
    expires_at DATETIME(6) NOT NULL COMMENT '候选审核截止时间，UTC',
    confirmed_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '成功确认时的目标记忆 UUID，用于有界的相同确认重放',
    confirmed_revision BIGINT NULL COMMENT '成功确认时的目标记忆修订，用于确认重放',
    decision_digest BINARY(32) NULL COMMENT '成功确认命令的摘要，用于区分异参重放，记忆删除后清空',
    PRIMARY KEY (workspace_id, account_id, id),
    UNIQUE KEY uk_memory_candidate_digest (workspace_id, account_id, normalized_digest),
    KEY ix_memory_candidate_state (workspace_id, account_id, state, expires_at, id),
    KEY ix_memory_candidate_session (workspace_id, account_id, source_session_id),
    KEY ix_memory_candidate_confirmed (workspace_id, account_id, confirmed_id),
    CONSTRAINT ck_memory_candidate_owner CHECK (workspace_id > 0 AND account_id > 0),
    CONSTRAINT ck_memory_candidate_state CHECK (state IN ('PENDING','ACCEPTED','REJECTED','EXPIRED')),
    CONSTRAINT ck_memory_candidate_body CHECK (
        (state = 'PENDING' AND body IS NOT NULL AND category IS NOT NULL AND source_session_id IS NOT NULL AND source_turn_id IS NOT NULL)
        OR (state <> 'PENDING' AND body IS NULL AND category IS NULL AND source_session_id IS NULL AND source_turn_id IS NULL AND topic_key IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='个人记忆待确认内容、来源和防止重复提取的终态记录';
