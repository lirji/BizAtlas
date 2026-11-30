-- 交换端点允许 191 字符稳定标识加 @ 和最多 10 位无符号版本号。
ALTER TABLE relation_version
  MODIFY source_endpoint VARCHAR(202) COLLATE utf8mb4_bin NOT NULL COMMENT '交换原始源引用，保留 local 或精确版本形式',
  MODIFY target_endpoint VARCHAR(202) COLLATE utf8mb4_bin NOT NULL COMMENT '交换原始目标引用，保留 local 或精确版本形式';
ALTER TABLE audit_event
  MODIFY target_ref VARCHAR(394) COLLATE utf8mb4_bin NOT NULL COMMENT '业务目标，包含空间限定时最长 394 字符',
  MODIFY result_ref VARCHAR(394) NULL COMMENT '可重新授权查询的结果引用';
