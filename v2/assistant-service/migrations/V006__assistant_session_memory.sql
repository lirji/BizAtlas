-- 新记忆只引用启用后由当前世代接纳的 V2 回合，不复制原始问题或派生摘要。
CREATE TABLE assistant_session_memory (
    session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '私有会话 UUID，所有权由会话表确定',
    enabled BOOLEAN NOT NULL COMMENT '会话所有人是否启用短期记忆，未配置与停用分别处理',
    generation BIGINT NOT NULL COMMENT '启停或清空后递增，约束在途生成、记忆来源和历史披露',
    eligible_since DATETIME(6) NOT NULL COMMENT '当前世代开始时间，UTC，仅用于审计，回合归属由世代确定',
    PRIMARY KEY (session_id),
    CONSTRAINT fk_assistant_memory_session FOREIGN KEY (session_id) REFERENCES assistant_session(id),
    CONSTRAINT ck_assistant_memory_enabled CHECK (enabled IN (0,1)),
    CONSTRAINT ck_assistant_memory_generation CHECK (generation > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='助手私有会话的短期记忆设置及清空世代';

ALTER TABLE assistant_turn
    ADD COLUMN memory_generation BIGINT NULL COMMENT '已提交回合可供重用的短期记忆世代，旧回合或未启用时为空',
    ADD CONSTRAINT ck_turn_memory_generation CHECK (memory_generation IS NULL OR (answer_format='V2' AND memory_generation > 0)),
    ADD KEY ix_assistant_memory_turns (session_id,memory_generation,created_at,id);
