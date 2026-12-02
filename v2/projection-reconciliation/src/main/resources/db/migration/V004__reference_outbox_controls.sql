ALTER TABLE reference_outbox
    ADD COLUMN control_state VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'ACTIVE'
      COMMENT '初次发送前的人工控制状态 ACTIVE、PAUSED 或 CANCELLED',
    ADD CONSTRAINT ck_reference_outbox_control CHECK (control_state IN ('ACTIVE','PAUSED','CANCELLED')),
    DROP INDEX ix_reference_outbox_pending,
    ADD INDEX ix_reference_outbox_pending (control_state,published_at,failed_at,available_at,request_id);

CREATE TABLE reference_outbox_control (
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '被人工控制的对账请求标识',
    command_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '人工命令的可重放 UUID',
    action_code VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '操作 PAUSE、RESUME 或 CANCEL',
    prior_state VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '操作前控制状态',
    resulting_state VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '操作后控制状态',
    reason VARCHAR(200) NOT NULL COMMENT '操作原因或工单编号',
    controlled_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '人工控制提交时间，UTC',
    PRIMARY KEY (request_id,command_id),
    FOREIGN KEY (request_id) REFERENCES reference_outbox(request_id),
    CHECK (action_code IN ('PAUSE','RESUME','CANCEL')),
    CHECK (prior_state IN ('ACTIVE','PAUSED') AND resulting_state IN ('ACTIVE','PAUSED','CANCELLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='可重放的首投递前暂停、恢复及取消审计';
