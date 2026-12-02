CREATE TABLE reference_inbox_failure (
    failure_key CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '消息物理位置指纹，同一次重拉复用',
    topic VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '产生该消息的参考对账主题',
    queue_id INT UNSIGNED NOT NULL COMMENT '消息所属队列编号',
    queue_offset BIGINT UNSIGNED NOT NULL COMMENT '队列内的原始消息位点',
    body_sha256 CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '消息内容摘要，用于定位和排查',
    failure_code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '无法作为对账请求处理的确定性原因',
    failed_at DATETIME(6) NOT NULL COMMENT '死信在 MySQL 中首次落库的 UTC 时间',
    PRIMARY KEY (failure_key),
    KEY ix_reference_inbox_failure_time (failed_at, failure_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='对账消费死信，保留摘要和队列位置用于隔离与排查';
