ALTER TABLE release_manifest ADD COLUMN withdrawn_at DATETIME(6) NULL
    COMMENT '整批探索发行撤回时间，非空时禁止披露该清单';

CREATE TABLE exploration_batch_outbox (
    event_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '事件 UUID 及 Broker 去重键',
    batch_id BIGINT UNSIGNED NOT NULL COMMENT '冻结的批次审核记录',
    event_type VARCHAR(48) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '版本化预装、发行或撤回事件',
    policy_epoch BIGINT UNSIGNED NOT NULL COMMENT '产生事件时的权威策略修订',
    prepared_event_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '发行或撤回对应的预装事件',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '与业务事务共同提交的时间',
    available_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '下一次领取时间或当前租约到期时间',
    lease_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '当前发送者的有期领取令牌',
    attempts INT UNSIGNED NOT NULL DEFAULT 0 COMMENT '本轮领取次数，耗尽后等待有审计的重排',
    requeued_at DATETIME(6) NULL COMMENT '最近一次有审计的重排时间',
    published_at DATETIME(6) NULL COMMENT '记录 Broker 确认的时间',
    broker_message_id VARCHAR(128) CHARACTER SET ascii NULL COMMENT 'Broker 确认的消息标识',
    PRIMARY KEY (event_id),
    UNIQUE KEY uk_batch_event_epoch (batch_id,event_type,policy_epoch),
    KEY ix_batch_outbox_ready (published_at,available_at,event_id),
    CONSTRAINT fk_batch_outbox_review FOREIGN KEY (batch_id) REFERENCES exploration_batch_review(id),
    CONSTRAINT fk_batch_outbox_preparation FOREIGN KEY (prepared_event_id) REFERENCES exploration_batch_outbox(event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='探索批次的治理事件出箱和 Broker 确认';

CREATE TABLE exploration_batch_stage (
    batch_id BIGINT UNSIGNED NOT NULL COMMENT '冻结的批次审核记录',
    workspace_id BIGINT UNSIGNED NOT NULL COMMENT '发行所属参考空间',
    candidate_sequence INT UNSIGNED NOT NULL COMMENT '为该批次保留的发行编号，撤回后不复用',
    event_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '最新且输入等价的预装事件',
    PRIMARY KEY (batch_id),
    UNIQUE KEY uk_batch_stage_sequence (workspace_id,candidate_sequence),
    CONSTRAINT fk_batch_stage_review FOREIGN KEY (batch_id) REFERENCES exploration_batch_review(id),
    CONSTRAINT fk_batch_stage_workspace FOREIGN KEY (workspace_id) REFERENCES workspace(id),
    CONSTRAINT fk_batch_stage_event FOREIGN KEY (event_id) REFERENCES exploration_batch_outbox(event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='探索批次的活动预装输入和精确候选编号保留';

CREATE TABLE exploration_batch_projection_input (
    event_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '生成这份投影输入的预装事件',
    component VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'search、graph、catalog 或 media',
    row_count INT UNSIGNED NOT NULL COMMENT '精确投影输入的顶层条目数',
    input_sha BINARY(32) NOT NULL COMMENT '投影输入原始 UTF-8 JSON 字节的 SHA-256',
    payload LONGBLOB NOT NULL COMMENT '冻结且内部服务可读的精确投影输入',
    PRIMARY KEY (event_id,component),
    CONSTRAINT fk_batch_input_event FOREIGN KEY (event_id) REFERENCES exploration_batch_outbox(event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='同一份探索候选在权威事务内生成的投影输入';

CREATE TABLE exploration_batch_projection_receipt (
    event_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '实际处理的事件 UUID，区分预装、发行和撤回',
    component VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '经身份绑定的投影组件',
    source_client VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '已验证的服务客户端身份',
    row_count INT UNSIGNED NOT NULL COMMENT '组件核对的顶层条目数',
    input_sha BINARY(32) NOT NULL COMMENT '实际处理的冻结输入摘要',
    confirmed_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '权威收到真实组件确认的时间',
    PRIMARY KEY (event_id,component),
    CONSTRAINT fk_batch_receipt_event FOREIGN KEY (event_id) REFERENCES exploration_batch_outbox(event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='隔离预装确认、实际发行消费及撤回消费分别按事件结算';
