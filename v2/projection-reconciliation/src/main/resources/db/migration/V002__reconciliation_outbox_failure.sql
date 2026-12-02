ALTER TABLE reference_outbox
    MODIFY COLUMN attempt_count INT UNSIGNED NOT NULL DEFAULT 0 COMMENT '当前投递轮次已领取次数',
    ADD COLUMN total_attempts INT UNSIGNED NOT NULL DEFAULT 0 COMMENT '各轮次累计领取次数',
    ADD COLUMN replay_generation INT UNSIGNED NOT NULL DEFAULT 0 COMMENT '每次人工补投递递增的轮次',
    ADD COLUMN failed_at DATETIME(6) NULL COMMENT '本轮耗尽投递尝试的时间',
    ADD COLUMN last_failure_code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '本轮最近一次失败编码',
    DROP INDEX ix_reference_outbox_pending,
    ADD INDEX ix_reference_outbox_pending (published_at, failed_at, available_at, request_id);

UPDATE reference_outbox SET total_attempts=attempt_count WHERE attempt_count>0;

CREATE TABLE reference_outbox_replay (
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '补投递的原对账请求和消息稳定标识',
    command_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '每次人工操作的幂等标识',
    replay_generation INT UNSIGNED NOT NULL COMMENT '本次操作生成的新轮次',
    previous_failure_code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '原轮次耗尽时的失败编码',
    reason VARCHAR(200) NOT NULL COMMENT '人工确认补投递的原因或工单编号',
    replayed_at DATETIME(6) NOT NULL COMMENT '补投递决定与退出失败状态的提交时间',
    PRIMARY KEY (request_id, command_id),
    CONSTRAINT fk_reference_replay_outbox FOREIGN KEY (request_id) REFERENCES reference_outbox (request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='参考对账投递耗尽后的补投递操作审计';
