CREATE TABLE exploration_batch_review (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '批次审核标识',
    workspace_id BIGINT UNSIGNED NOT NULL COMMENT '所属参考空间',
    base_sequence INT UNSIGNED NOT NULL COMMENT '预览并送审时固定的探索发行',
    candidate_sequence INT UNSIGNED NOT NULL COMMENT '候选目标探索发行',
    payload_sha BINARY(32) NOT NULL COMMENT '冻结输入原始 UTF-8 字节的 SHA-256',
    payload MEDIUMBLOB NOT NULL COMMENT '通过预览校验的原始候选批次字节',
    author_id BIGINT UNSIGNED NOT NULL COMMENT '送审账号',
    author_person_key VARCHAR(191) NOT NULL COMMENT '送审实际人员标识，独立复核时对照',
    submit_key CHAR(36) CHARACTER SET ascii NOT NULL COMMENT '送审请求幂等键',
    status VARCHAR(16) CHARACTER SET ascii NOT NULL COMMENT 'SUBMITTED 待复核、APPROVED 已通过复核、REJECTED 已退回',
    reviewer_id BIGINT UNSIGNED NULL COMMENT '独立复核账号',
    review_key CHAR(36) CHARACTER SET ascii NULL COMMENT '复核请求幂等键',
    review_reason VARCHAR(500) NULL COMMENT '具名复核意见',
    submitted_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT 'UTC 送审时刻',
    reviewed_at DATETIME(6) NULL COMMENT 'UTC 复核完成时刻',
    PRIMARY KEY (id),
    UNIQUE KEY uk_batch_submit (workspace_id, author_id, submit_key),
    UNIQUE KEY uk_batch_review (workspace_id, reviewer_id, review_key),
    CONSTRAINT fk_batch_review_workspace FOREIGN KEY (workspace_id) REFERENCES workspace(id),
    CONSTRAINT fk_batch_review_author FOREIGN KEY (author_id) REFERENCES account(id),
    CONSTRAINT fk_batch_review_reviewer FOREIGN KEY (reviewer_id) REFERENCES account(id),
    CONSTRAINT ck_batch_review_sequences CHECK (candidate_sequence > base_sequence),
    CONSTRAINT ck_batch_review_status CHECK (
        (status = 'SUBMITTED' AND reviewer_id IS NULL AND review_key IS NULL AND review_reason IS NULL AND reviewed_at IS NULL)
        OR (status IN ('APPROVED','REJECTED') AND reviewer_id IS NOT NULL AND review_key IS NOT NULL
            AND review_reason IS NOT NULL AND reviewed_at IS NOT NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='参考空间探索批次的冻结送审与独立复核记录';
