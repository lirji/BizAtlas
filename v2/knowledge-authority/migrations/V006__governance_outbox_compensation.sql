ALTER TABLE governance_outbox
    ADD COLUMN last_failure_code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL
        COMMENT '最近投递失败的稳定原因编码，无失败或已重新排队为空',
    ADD COLUMN auto_requeued_at DATETIME(6) NULL
        COMMENT '同一事件唯一一次自动重新排队的 UTC 时间',
    ADD COLUMN manual_required_at DATETIME(6) NULL
        COMMENT '最近一次待人工处置标记的 UTC 时间，人工补投接管后清空',
    ADD CONSTRAINT chk_governance_relay_failure CHECK (
        last_failure_code IS NULL OR last_failure_code IN ('DELIVERY_UNCONFIRMED','EVENT_INVALID','LEASE_EXPIRED')
    );
