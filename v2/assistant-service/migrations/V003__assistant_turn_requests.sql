-- V001 在已执行的回放库由 MySQL 为唯一检查分配此名称。
ALTER TABLE assistant_turn DROP CHECK assistant_turn_chk_1,
  ADD CONSTRAINT ck_assistant_turn_format CHECK (answer_format IN ('V1','V2'));

CREATE TABLE assistant_turn_request (
    session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '生成所属的私有会话 UUID',
    turn_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '调用者提供的稳定回合请求 UUID',
    input_sha BINARY(32) NOT NULL COMMENT '已规范化问题和精确发行的命令指纹',
    state VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '执行状态 RUNNING、SAVED 或 FAILED',
    lease_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '运行中尝试的执行权，过期后可恢复',
    lease_until DATETIME(6) NULL COMMENT '执行权到期时间，UTC',
    PRIMARY KEY (session_id,turn_id),
    FOREIGN KEY (session_id) REFERENCES assistant_session(id),
    CHECK ((state='RUNNING' AND lease_token IS NOT NULL AND lease_until IS NOT NULL)
      OR (state IN ('SAVED','FAILED') AND lease_token IS NULL AND lease_until IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='私有回合生成请求的幂等记录及有界执行权';
