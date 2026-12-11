ALTER TABLE exploration_batch_review
    ADD COLUMN review_mode VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL
        COMMENT '实际决定模式：ENTERPRISE 独立复核，PERSONAL 本人确认；空值表示待复核或历史独立决定',
    ADD COLUMN personal_confirmer_id BIGINT UNSIGNED NULL
        COMMENT '在个人建设部署中显式确认的本人账号，独立复核账号字段保持空',
    ADD COLUMN personal_quality_sha BINARY(32) NULL
        COMMENT '个人确认复核时核对的候选清单 SHA-256',
    ADD COLUMN personal_quality_report TEXT NULL
        COMMENT '本人提交并确认的 AI 辅助质量检查记录，不构成独立复核',
    ADD UNIQUE KEY uk_batch_personal_review (workspace_id, personal_confirmer_id, review_key),
    ADD CONSTRAINT fk_batch_personal_confirmer FOREIGN KEY (personal_confirmer_id) REFERENCES account(id),
    DROP CHECK ck_batch_review_status,
    ADD CONSTRAINT ck_batch_review_mode CHECK (
        (
            status = 'SUBMITTED' AND reviewer_id IS NULL AND review_key IS NULL
            AND review_reason IS NULL AND reviewed_at IS NULL AND review_mode IS NULL
            AND personal_confirmer_id IS NULL AND personal_quality_sha IS NULL AND personal_quality_report IS NULL
        )
        OR (
            status IN ('APPROVED','REJECTED') AND review_key IS NOT NULL AND review_reason IS NOT NULL
            AND reviewed_at IS NOT NULL AND (
                (
                    (review_mode IS NULL OR review_mode = 'ENTERPRISE') AND reviewer_id IS NOT NULL
                    AND personal_confirmer_id IS NULL AND personal_quality_sha IS NULL AND personal_quality_report IS NULL
                )
                OR (
                    review_mode IS NOT NULL AND review_mode = 'PERSONAL' AND reviewer_id IS NULL
                    AND personal_confirmer_id IS NOT NULL AND personal_quality_sha IS NOT NULL
                    AND personal_quality_sha = payload_sha AND personal_quality_report IS NOT NULL
                    AND CHAR_LENGTH(personal_quality_report) BETWEEN 1 AND 4000
                )
            )
        )
    ),
    COMMENT='参考空间探索批次的冻结送审与具名审核记录，区分独立复核和个人确认';
