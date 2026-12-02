CREATE TABLE reference_reconciliation (
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '调用方提供的稳定对账请求标识',
    release_no INT UNSIGNED NOT NULL COMMENT '来源参考目录的精确发行号',
    source_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '来源精确目录的字节摘要',
    expected_modules INT UNSIGNED NOT NULL COMMENT '该来源目录应收录的模块数',
    indexed_modules INT UNSIGNED NULL COMMENT '搜索别名中读取到的总文档数',
    matched_modules INT UNSIGNED NULL COMMENT '满足精确发行及源摘要的文档数',
    completed_at DATETIME(6) NULL COMMENT '真实搜索证据入库时间，未完成时为空',
    PRIMARY KEY (request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='固定参考目录的搜索对账业务请求及最终回执';

CREATE TABLE reference_outbox (
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '对账请求与首个事件的一对一标识',
    event_type VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '带版本的参考目录对账事件编码',
    lease_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '本次投递领取凭证，防止过期执行者写回',
    available_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '下次可领取时间，存放重试或租约截止时间',
    attempt_count INT UNSIGNED NOT NULL DEFAULT 0 COMMENT '实际领取的次数，用于排查和对账',
    published_at DATETIME(6) NULL COMMENT '消息服务确认后保存的发布时间',
    PRIMARY KEY (request_id),
    KEY ix_reference_outbox_pending (published_at, available_at, request_id),
    CONSTRAINT fk_reference_outbox_request FOREIGN KEY (request_id) REFERENCES reference_reconciliation (request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='与业务请求同事务登记的可恢复投递队列';

CREATE TABLE reference_inbox (
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '已处理事件的稳定标识',
    event_type VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '处理时核对的准确事件编码及版本',
    received_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '业务回执与处理记录的提交时间',
    PRIMARY KEY (request_id),
    CONSTRAINT fk_reference_inbox_request FOREIGN KEY (request_id) REFERENCES reference_reconciliation (request_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='消费幂等记录，与对账回执同事务提交';
