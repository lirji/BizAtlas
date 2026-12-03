CREATE TABLE governance_outbox_recovery (
    command_id CHAR(36) COLLATE utf8mb4_bin NOT NULL COMMENT '人工补投命令的规范 UUID，重试复用原回执',
    event_id CHAR(36) COLLATE utf8mb4_bin NOT NULL COMMENT '原出箱事件 UUID',
    reason VARCHAR(200) NOT NULL COMMENT '人工确认补投的依据',
    previous_attempts INT UNSIGNED NULL COMMENT '恢复前已耗尽的尝试数',
    requeued_at DATETIME(6) NULL COMMENT '原事件重新可领取的 UTC 时间',
    PRIMARY KEY (command_id),
    KEY ix_outbox_recovery_event (event_id, requeued_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='隔离治理出箱的耗尽补投审计';
