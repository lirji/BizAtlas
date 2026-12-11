CREATE TABLE assistant_reference_task (
    workspace_id BIGINT NOT NULL COMMENT '权威确认的参考空间主键',
    account_id BIGINT NOT NULL COMMENT '权威确认的本人账号主键',
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '本人范围内幂等创建的任务 UUID',
    release_sequence BIGINT NOT NULL COMMENT '创建时锁定的参考发行序号',
    policy_epoch BIGINT NOT NULL COMMENT '创建时通过核验的权威策略版本，用于审计',
    source_ref VARCHAR(203) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '源知识精确引用',
    target_ref VARCHAR(203) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '可选目标知识精确引用，给定时计划追加有向关系验证',
    revision BIGINT NOT NULL COMMENT '任务围栏修订，领取或控制及回执提交时递增',
    status VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '持久任务状态稳定码',
    next_step INT NOT NULL COMMENT '第一项未成功提交的计划步骤，从 0 开始',
    attempts INT NOT NULL COMMENT '当前步骤已领取次数，完成后重置',
    failure_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '最近一次工具失败的公开稳定码',
    lease_until DATETIME(6) NULL COMMENT '当前领取的数据库 UTC 截止时间，超过后旧执行者不得写回',
    expires_at DATETIME(6) NOT NULL COMMENT '任务可执行期限，数据库 UTC，超期后只可查看状态',
    PRIMARY KEY (workspace_id, account_id, id),
    CONSTRAINT ck_assistant_task_owner CHECK (workspace_id > 0 AND account_id > 0),
    CONSTRAINT ck_assistant_task_scope CHECK (release_sequence > 0 AND policy_epoch > 0),
    CONSTRAINT ck_assistant_task_checkpoint CHECK (revision > 0 AND attempts BETWEEN 0 AND 3
        AND next_step BETWEEN 0 AND IF(target_ref IS NULL, 1, 3)),
    CONSTRAINT ck_assistant_task_status CHECK (status IN ('READY','RUNNING','PAUSED','COMPLETED','CANCELLED','FAILED')),
    CONSTRAINT ck_assistant_task_lease CHECK ((status = 'RUNNING') = (lease_until IS NOT NULL)),
    CONSTRAINT ck_assistant_task_failure CHECK ((status = 'FAILED') = (failure_code IS NOT NULL))
) ENGINE=InnoDB COMMENT='助手本人参考任务计划、逐步检查点及可恢复执行围栏';

CREATE TABLE assistant_reference_task_receipt (
    workspace_id BIGINT NOT NULL COMMENT '任务所属参考空间主键',
    account_id BIGINT NOT NULL COMMENT '任务所属本人账号主键',
    task_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT '任务 UUID',
    step_index INT NOT NULL COMMENT '已经成功提交的计划步骤序号，从 0 开始',
    result_count INT NOT NULL COMMENT '核验成功的知识数或有向边数，不保存工具正文',
    policy_epoch BIGINT NOT NULL COMMENT '工具完成时经过复核的权威策略版本',
    path_fingerprint CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL COMMENT '有向路径 SHA-256，策略变化时只比对新授权下的路径',
    recorded_at DATETIME(6) NOT NULL COMMENT '回执提交的数据库 UTC 时间',
    PRIMARY KEY (workspace_id, account_id, task_id, step_index),
    CONSTRAINT fk_assistant_task_receipt FOREIGN KEY (workspace_id, account_id, task_id)
        REFERENCES assistant_reference_task (workspace_id, account_id, id),
    CONSTRAINT ck_assistant_task_receipt CHECK (step_index BETWEEN 0 AND 2 AND result_count BETWEEN 1 AND 3
        AND policy_epoch > 0 AND ((step_index = 2) = (path_fingerprint IS NOT NULL)))
) ENGINE=InnoDB COMMENT='参考任务已提交的无正文只读工具回执';
