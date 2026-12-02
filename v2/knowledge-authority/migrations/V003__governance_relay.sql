ALTER TABLE governance_outbox
    ADD COLUMN attempt_count SMALLINT UNSIGNED NOT NULL DEFAULT 0 COMMENT '投递领取次数，包含主动失败及执行器退出后的再领取',
    ADD COLUMN available_at DATETIME(6) NOT NULL DEFAULT (UTC_TIMESTAMP(6)) COMMENT '下次允许领取的 UTC 时间',
    ADD COLUMN lease_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '当前投递器的持久化租约令牌',
    ADD KEY ix_governance_relay (published_at, available_at, event_id);
