CREATE TABLE assistant_team_memory_share (
    team_id BIGINT NOT NULL COMMENT '知识权威确认的目标团队空间主键',
    share_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '显式分享命令的 UUID，撤回后保留以拒绝旧命令',
    source_space_id BIGINT NOT NULL COMMENT '助手个人记忆所在空间主键',
    source_account_id BIGINT NOT NULL COMMENT '确认并分享原记忆的权威账号主键',
    source_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '个人记忆 UUID',
    source_revision BIGINT NOT NULL COMMENT '获准分享的个人记忆精确修订',
    shared_at DATETIME(6) NOT NULL COMMENT '显式分享事务的提交时间，UTC',
    revoked_at DATETIME(6) NULL COMMENT '当前分享撤回时间，UTC',
    active_marker TINYINT GENERATED ALWAYS AS (IF(revoked_at IS NULL, 1, NULL)) STORED COMMENT '仅有效分享参与去重，旧分享的撤回记录可共存',
    PRIMARY KEY (team_id, share_id),
    UNIQUE KEY uq_team_memory_source (team_id, source_space_id, source_account_id, source_id, source_revision, active_marker),
    CONSTRAINT fk_team_memory_source FOREIGN KEY (source_space_id, source_account_id, source_id)
        REFERENCES assistant_personal_memory (workspace_id, account_id, id),
    CONSTRAINT ck_team_memory_scope CHECK (team_id > 0 AND source_revision > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='团队记忆精确分享记录，正文始终在个人权威记录保存';
