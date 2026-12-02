CREATE TABLE external_identity_binding (
    issuer VARBINARY(512) NOT NULL COMMENT '已验签令牌的发行者 UTF-8 原始字节',
    subject VARBINARY(255) NOT NULL COMMENT '发行者分配的不可变主体编号 UTF-8 原始字节',
    account_id BIGINT UNSIGNED NOT NULL COMMENT '明确核对并批准绑定的知识权威账号',
    state VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'ACTIVE' COMMENT '绑定状态，ACTIVE 启用，DISABLED 停用',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) COMMENT '初次登记时间，按 UTC 记录',
    PRIMARY KEY (issuer, subject),
    UNIQUE KEY uq_external_identity_account (issuer, account_id),
    CONSTRAINT fk_external_identity_account FOREIGN KEY (account_id) REFERENCES account(id),
    CONSTRAINT chk_external_identity_state CHECK (state IN ('ACTIVE', 'DISABLED'))
) ENGINE=InnoDB COMMENT='已复核的外部登录主体与平台账号的绑定';
