CREATE TABLE assistant_personal_memory (
    workspace_id BIGINT NOT NULL COMMENT '权威确认的个人记忆空间主键',
    account_id BIGINT NOT NULL COMMENT '权威确认的个人记忆所有人主键',
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '所有人范围内可重试的记忆 UUID',
    category VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '显式确认的分类稳定码，删除后为空',
    body VARCHAR(1000) NULL COMMENT '所有人显式确认的可见内容，删除时清空',
    revision BIGINT NOT NULL COMMENT '当前修订，从一开始，修改和删除时递增',
    updated_at DATETIME(6) NOT NULL COMMENT '当前修订提交时间，UTC',
    deleted_at DATETIME(6) NULL COMMENT '删除时间，UTC，非空表示阻止旧请求复活的无正文墓碑',
    PRIMARY KEY (workspace_id,account_id,id),
    KEY ix_personal_memory_list (workspace_id,account_id,deleted_at,updated_at,id),
    CONSTRAINT ck_personal_memory_owner CHECK (workspace_id > 0 AND account_id > 0),
    CONSTRAINT ck_personal_memory_revision CHECK (revision > 0),
    CONSTRAINT ck_personal_memory_content CHECK (
        (deleted_at IS NULL AND category IS NOT NULL AND category IN ('BUSINESS','PREFERENCE','FACT','DECISION','TASK')
            AND body IS NOT NULL AND CHAR_LENGTH(body) > 0)
        OR (deleted_at IS NOT NULL AND category IS NULL AND body IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='显式确认的私有记忆及用于幂等删除的无正文墓碑';
