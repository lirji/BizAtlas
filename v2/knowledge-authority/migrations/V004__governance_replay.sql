CREATE TABLE governance_replay (
    command_id CHAR(36) COLLATE utf8mb4_bin NOT NULL COMMENT '运维回放命令的规范 UUID，同键重试复用原结果',
    event_id CHAR(36) COLLATE utf8mb4_bin NOT NULL COMMENT '已发布的权威治理事件 UUID',
    target_topic VARCHAR(96) COLLATE utf8mb4_bin NOT NULL COMMENT '获准接收原事件的隔离主题',
    reason VARCHAR(200) NOT NULL COMMENT '说明回放依据的可打印运维文本',
    requested_at DATETIME(6) NOT NULL COMMENT '首次登记命令的 UTC 时刻',
    lease_token CHAR(36) COLLATE utf8mb4_bin NULL COMMENT '当前回放执行者令牌',
    lease_until DATETIME(6) NULL COMMENT '当前执行者的 UTC 租约到期时间',
    confirmed_at DATETIME(6) NULL COMMENT 'Broker 成功接收后持久化的 UTC 时刻',
    broker_message_id VARCHAR(128) COLLATE utf8mb4_bin NULL COMMENT 'Broker 已确认的物理消息标识',
    PRIMARY KEY (command_id),
    KEY ix_governance_replay_event (event_id, requested_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='治理事件人工回放审计，保留原出箱及 Broker 确认';
